package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.service.agent.IAgentSandboxPoolService;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentDiagnostics;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentSandboxInstanceVO;
import io.agentscope.extensions.sandbox.e2b.E2bSandboxState;
import okhttp3.OkHttpClient;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/** 多节点共享登记，所有权切换使用数据库条件更新，云端请求不占用数据库事务。
 * @author CodeIcee
 */
@Service
public class SessionSandboxPool implements IAgentSandboxPoolService {
    private static final int MAX_IDLE = 32;
    private final JdbcTemplate database;
    private final AgentSecrets secrets;
    private final AgentJsonCodec codec;
    private final SandboxPlatform platform;
    private final Clock clock;
    private final Map<String, Lease> renewable = new ConcurrentHashMap<>();

    /** 以服务端配置构造管理客户端，令牌不落库。 */
    @Autowired
    public SessionSandboxPool(JdbcTemplate database, AgentSecrets secrets, AgentJsonCodec codec,
                              AgentProperties properties) {
        this(database, secrets, codec, new SandboxPlatform(properties.getE2b(), new OkHttpClient()), Clock.systemUTC());
    }

    /** 支持在内存平台上验证租约和超时。 */
    SessionSandboxPool(JdbcTemplate database, AgentSecrets secrets, AgentJsonCodec codec,
                       SandboxPlatform platform, Clock clock) {
        this.database = database;
        this.secrets = secrets;
        this.codec = codec;
        this.platform = platform;
        this.clock = clock;
    }

    /** 环境使用发布快照中的加密值，配置变更后不得继承旧工作区。
     * @author CodeIcee
     */
    record Key(String user, String session, long agent, String release, String template, Map<String, String> environment) {}

    /** 只保存重连所需的最少信息，不保存 API Key、用户令牌或 envd 凭据。
     * @author CodeIcee
     */
    private record Connection(String scope, String sandboxId, String projectionHash) {}

    /** 每次认领均分配新持有人，释放后不能再次续期。
     * @author CodeIcee
     */
    static final class Lease {
        final String id;
        final String owner = UUID.randomUUID().toString();
        final long createdAt;
        final long limit;
        final int timeout;
        final String sandboxId;
        String projectionHash;
        volatile long expires;

        /** 续期上限从实例首次创建开始计算，跨节点重连不重置。 */
        Lease(String id, String sandboxId, long createdAt, long expires, int timeout, int maxLifetime) {
            this.id = id;
            this.sandboxId = sandboxId;
            this.createdAt = createdAt;
            this.expires = expires;
            this.timeout = timeout;
            this.limit = createdAt + Math.max(timeout, maxLifetime) * 1000L;
        }

        /** 临近云端过期且仍有续期空间时才发送请求。 */
        boolean due(long now) {
            long margin = Math.min(60000L, timeout * 1000L / 3);
            return expires > now && expires < limit && now >= expires - margin;
        }
    }

    /** 按发布版本、身份、平台和实际模板隔离。 */
    private String scope(Key key) {
        return DigestUtils.sha256Hex(platform.fingerprint() + codec.json(key));
    }

    /** 只认领仍在空闲窗口内的实例。先通过条件更新获得所有权，再交给 SDK 重连。 */
    Lease claim(Key key, E2bSandboxState state, int timeout, int maxLifetime) {
        long now = clock.millis();
        String scope = scope(key);
        var leases = database.query("""
                SELECT id, created_at, expires_at, connection_ciphertext FROM t_agent_sandbox_instance
                WHERE scope_hash=? AND status='IDLE' AND idle_until>? AND expires_at>?
                ORDER BY idle_until DESC LIMIT 1
                """, (row, index) -> {
            Connection connection = readConnection(row.getString("connection_ciphertext"), scope);
            var candidate = new Lease(row.getString("id"), connection.sandboxId(), row.getLong("created_at"),
                    row.getLong("expires_at"), timeout, maxLifetime);
            candidate.projectionHash = connection.projectionHash();
            return candidate;
        }, scope, now, now);
        if (leases.isEmpty()) return null;
        var lease = leases.getFirst();
        int updated = database.update("""
                UPDATE t_agent_sandbox_instance SET status='ACTIVE',owner_id=?,idle_until=0,reuse_count=reuse_count+1
                WHERE id=? AND status='IDLE' AND idle_until>? AND expires_at>?
                """, lease.owner, lease.id, clock.millis(), clock.millis());
        if (updated != 1) return null;
        state.setSandboxId(lease.sandboxId);
        state.setSandboxOwned(true);
        state.setWorkspaceRootReady(true);
        state.setWorkspaceProjectionHash(lease.projectionHash);
        return lease;
    }

    /** 在云端启动成功后登记，重连失败被 SDK 替换的实例不再复用。 */
    Lease started(Key key, Lease previous, E2bSandboxState state, long createdAt, int timeout, int maxLifetime) {
        if (previous != null && !previous.sandboxId.equals(state.getSandboxId())) {
            forget(previous);
            previous = null;
        }
        long startupMillis = Math.max(0, clock.millis() - createdAt);
        Lease lease = previous;
        if (lease == null) {
            lease = new Lease(UUID.randomUUID().toString(), state.getSandboxId(), createdAt,
                    createdAt + timeout * 1000L, timeout, maxLifetime);
            String scope = scope(key);
            Connection connection = new Connection(scope, lease.sandboxId, state.getWorkspaceProjectionHash());
            database.update("""
                    INSERT INTO t_agent_sandbox_instance(id,platform_hash,scope_hash,agent_id,user_id,session_id,
                        template_id,connection_ciphertext,owner_id,status,created_at,expires_at,last_start_millis)
                    VALUES(?,?,?,?,?,?,?,?,?,'ACTIVE',?,?,?)
                    """, lease.id, platform.fingerprint(), scope, key.agent(), key.user(), key.session(), key.template(),
                    secrets.encrypt(codec.json(connection)), lease.owner, lease.createdAt, lease.expires, startupMillis);
        } else {
            database.update("""
                    UPDATE t_agent_sandbox_instance SET last_start_millis=? WHERE id=? AND owner_id=? AND status='ACTIVE'
                    """, startupMillis, lease.id, lease.owner);
        }
        if (maxLifetime > timeout) renewable.put(lease.id, lease);
        return lease;
    }

    /** 不跨越租约上限，允许启用续期的短租沙箱在下一轮按需延寿。 */
    boolean offer(Lease lease, int idleSeconds, int reserveSeconds) {
        synchronized (lease) {
            renewable.remove(lease.id, lease);
            long now = clock.millis();
            long reserve = reserveSeconds * 1000L;
            if (lease.limit > lease.expires) reserve = Math.min(reserve, 10000L);
            long until = Math.min(lease.expires - reserve, now + idleSeconds * 1000L);
            if (until <= now) return false;
            Integer count = database.queryForObject("""
                    SELECT COUNT(*) FROM t_agent_sandbox_instance WHERE platform_hash=? AND status='IDLE'
                    """, Integer.class, platform.fingerprint());
            if (count != null && count >= MAX_IDLE) return false;
            return database.update("""
                    UPDATE t_agent_sandbox_instance SET status='IDLE',owner_id='',idle_until=?
                    WHERE id=? AND owner_id=? AND status='ACTIVE'
                    """, until, lease.id, lease.owner) == 1;
        }
    }

    /** 回收失败或被取消的执行永远不重新入池。 */
    void forget(Lease lease) {
        synchronized (lease) {
            renewable.remove(lease.id, lease);
            database.update("DELETE FROM t_agent_sandbox_instance WHERE id=? AND owner_id=?", lease.id, lease.owner);
        }
    }

    /** 云端续期与本机归还互斥，已交还的实例不再续期。 */
    private void renew(Lease lease) {
        synchronized (lease) {
            long now = clock.millis();
            if (renewable.get(lease.id) != lease || !lease.due(now)) return;
            int seconds = (int) Math.min(lease.timeout, (lease.limit - now) / 1000L);
            if (now + seconds * 1000L <= lease.expires) return;
            try {
                platform.renew(lease.sandboxId, seconds);
                long expires = now + seconds * 1000L;
                int updated = database.update("""
                        UPDATE t_agent_sandbox_instance SET expires_at=? WHERE id=? AND owner_id=? AND status='ACTIVE'
                        """, expires, lease.id, lease.owner);
                if (updated == 1) lease.expires = expires;
                else renewable.remove(lease.id, lease);
            } catch (Exception error) {
                AgentDiagnostics.failure(lease.id, "SANDBOX_RENEW", "", error);
            }
        }
    }

    /** 共享池回收与本机活动实例续期并行，避免逐个等待网络超时。 */
    void reap() {
        long now = clock.millis();
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Lease lease : renewable.values()) {
                if (lease.expires <= now) renewable.remove(lease.id, lease);
                else if (lease.due(now)) tasks.execute(() -> renew(lease));
            }
            database.update("DELETE FROM t_agent_sandbox_instance WHERE expires_at<=?", now);
            var expired = database.queryForList("""
                    SELECT id FROM t_agent_sandbox_instance
                    WHERE platform_hash=? AND status='IDLE' AND idle_until<=? ORDER BY idle_until LIMIT 32
                    """, String.class, platform.fingerprint(), now);
            for (String id : expired) {
                tasks.execute(() -> {
                    try {
                        release(id, now);
                    } catch (RuntimeException error) {
                        AgentDiagnostics.failure(id, "SANDBOX_RELEASE", "", error);
                    }
                });
            }
        }
    }

    /** 只读管理字段，云端真实实例编号及凭据不进入响应。 */
    @Override
    public List<AgentSandboxInstanceVO> instances() {
        return database.query("""
                SELECT id,agent_id,user_id,session_id,template_id,created_at,expires_at,idle_until,reuse_count,status,last_start_millis
                FROM t_agent_sandbox_instance WHERE platform_hash=? AND status IN ('ACTIVE','IDLE') AND expires_at>?
                ORDER BY created_at DESC LIMIT 500
                """, (row, index) -> new AgentSandboxInstanceVO(row.getString("id"), row.getLong("agent_id"),
                row.getString("user_id"), row.getString("session_id"), row.getString("template_id"),
                row.getLong("created_at"), row.getLong("expires_at"), row.getLong("idle_until"),
                row.getInt("reuse_count"), row.getString("status"), row.getLong("last_start_millis")),
                platform.fingerprint(), clock.millis());
    }

    /** 管理员只能释放此平台未被领取的空闲实例。 */
    @Override
    public void releaseIdle(String id) {
        if (!release(id, Long.MAX_VALUE)) throw new IceeBootException(409, ResponseMessage.Agent.SANDBOX_NOT_IDLE);
    }

    /** 自动回收额外校验截止时间，避免删除查询后刚被再次归还的实例。 */
    private boolean release(String id, long deadline) {
        int claimed = database.update("""
                UPDATE t_agent_sandbox_instance SET status='RELEASING'
                WHERE id=? AND platform_hash=? AND status='IDLE' AND idle_until<=?
                """, id, platform.fingerprint(), deadline);
        if (claimed == 0) return false;
        try {
            var connection = database.queryForObject("""
                    SELECT scope_hash,connection_ciphertext FROM t_agent_sandbox_instance WHERE id=? AND status='RELEASING'
                    """, (row, index) -> readConnection(row.getString("connection_ciphertext"), row.getString("scope_hash")), id);
            if (connection != null) platform.destroy(connection.sandboxId());
        } catch (Exception error) {
            database.update("""
                    UPDATE t_agent_sandbox_instance SET status='IDLE',idle_until=? WHERE id=? AND status='RELEASING'
                    """, clock.millis(), id);
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_RELEASE_FAILED, error);
        }
        database.update("DELETE FROM t_agent_sandbox_instance WHERE id=? AND status='RELEASING'", id);
        return true;
    }

    /** 密文与登记范围必须匹配。 */
    private Connection readConnection(String ciphertext, String scope) {
        var connection = codec.read(secrets.decrypt(ciphertext), Connection.class);
        if (!scope.equals(connection.scope())) throw new IceeBootException(ResponseMessage.Agent.CONFIG_CORRUPTED);
        return connection;
    }
}
