package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.agent.AgentKnowledgeDocumentDTO;
import com.iceeboot.framework.dto.create.agent.AgentKnowledgeSearchDTO;
import com.iceeboot.framework.dto.update.agent.AgentKnowledgeDocumentUpdateDTO;
import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.enums.agent.ToolKind;
import com.iceeboot.framework.model.agent.AgentFileContent;
import com.iceeboot.framework.service.agent.runtime.KnowledgeImportReader;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.model.agent.Capability;
import com.iceeboot.framework.model.agent.AgentKnowledgeSearch;
import com.iceeboot.framework.service.agent.IAgentKnowledgeDocumentService;
import com.iceeboot.framework.vo.agent.AgentKnowledgeDocumentVO;
import com.iceeboot.framework.vo.agent.AgentKnowledgeMatchVO;
import com.iceeboot.framework.vo.agent.AgentKnowledgeImportVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Base64;

/** 小型文档库按库隔离，正文和检索分片在同一事务内更新。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgentKnowledgeDocumentServiceImpl implements IAgentKnowledgeDocumentService {
    private final JdbcTemplate database;
    private final AgentSecrets secrets;

    /** 管理员可预览未启用的本地库。写入先锁定库记录，避免并发超量或删除时留下孤立文档。 */
    private void requireLocal(long knowledgeId, boolean lock) {
        String sql = "SELECT id FROM t_agent_knowledge WHERE id=? AND source_kind='LOCAL' AND del_flag=0";
        if (lock) sql += " FOR UPDATE";
        if (database.queryForList(sql, Long.class, knowledgeId).isEmpty()) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_LOCAL_REQUIRED);
        }
    }

    /** 每库最多一百篇，列表只读元数据及原件存在标记。 */
    @Override
    public List<AgentKnowledgeDocumentVO> list(long knowledgeId) {
        requireLocal(knowledgeId, false);
        return database.query("""
                SELECT id,name,character_count,chunk_count,updated_at, source_cipher IS NOT NULL AS has_source
                FROM t_agent_knowledge_document WHERE knowledge_id=? ORDER BY updated_at DESC,id DESC
                """, (row, index) -> new AgentKnowledgeDocumentVO(row.getLong("id"), row.getString("name"),
                row.getInt("character_count"), row.getInt("chunk_count"),
                row.getTimestamp("updated_at").toLocalDateTime(), null, row.getBoolean("has_source")), knowledgeId);
    }

    /** 同时校验文档编号和库编号，避免跨库查看。 */
    @Override
    public AgentKnowledgeDocumentVO detail(long knowledgeId, long documentId) {
        requireLocal(knowledgeId, false);
        return load(knowledgeId, documentId);
    }

    /** 单条读取原件并解密。文档不存在、已手改或跨库时均不泄露其他库的资料。 */
    @Override
    public AgentFileContent download(long knowledgeId, long documentId) {
        requireLocal(knowledgeId, false);
        return database.query("""
                SELECT name,source_cipher FROM t_agent_knowledge_document
                WHERE knowledge_id=? AND id=? AND source_cipher IS NOT NULL
                """, (row, index) -> {
            String source = secrets.decrypt(row.getString("source_cipher"));
            return new AgentFileContent(Long.toString(documentId), row.getString("name"), Base64.getDecoder().decode(source));
        }, knowledgeId, documentId).stream().findFirst().orElseThrow(() ->
                new IceeBootException(404, ResponseMessage.Agent.KNOWLEDGE_SOURCE_MISSING));
    }

    /** 保存和读取返回相同的详情结构。 */
    private AgentKnowledgeDocumentVO load(long knowledgeId, long documentId) {
        return database.query("""
                SELECT id,name,character_count,chunk_count,updated_at,content, source_cipher IS NOT NULL AS has_source
                FROM t_agent_knowledge_document WHERE knowledge_id=? AND id=?
                """, (row, index) -> new AgentKnowledgeDocumentVO(row.getLong("id"), row.getString("name"),
                row.getInt("character_count"), row.getInt("chunk_count"),
                row.getTimestamp("updated_at").toLocalDateTime(), row.getString("content"), row.getBoolean("has_source")),
                knowledgeId, documentId)
                .stream().findFirst().orElseThrow(() -> new IceeBootException(404,
                        ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_NOT_FOUND));
    }

    /** 在库锁内检查总量并登记新文档，禁止重名静默覆盖。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AgentKnowledgeDocumentVO create(long knowledgeId, AgentKnowledgeDocumentDTO request) {
        requireLocal(knowledgeId, true);
        return insert(knowledgeId, request, null);
    }

    /** 先取得库行锁，再核对精确正文。相同名称但正文不同，仍按新增冲突处理。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AgentKnowledgeImportVO importFile(long knowledgeId, String name, byte[] source) {
        var request = KnowledgeImportReader.parse(name, source);
        requireLocal(knowledgeId, true);
        String content = request.getContent();
        if (content == null || content.isBlank() || content.length() > 200000) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_INVALID);
        }
        // 数据库排序规则可能忽略大小写或重音，不能仅凭 SQL 等值判断重复。
        var existing = database.query("""
                SELECT id,name,content FROM t_agent_knowledge_document WHERE knowledge_id=? AND content=?
                """, rows -> {
            while (rows.next()) {
                if (content.equals(rows.getString("content"))) {
                    return new AgentKnowledgeImportVO(rows.getLong("id"), rows.getString("name"), true);
                }
            }
            return null;
        }, knowledgeId, content);
        if (existing != null) return existing;
        String encrypted = secrets.encrypt(Base64.getEncoder().encodeToString(source));
        var created = insert(knowledgeId, request, encrypted);
        return new AgentKnowledgeImportVO(created.id(), created.name(), false);
    }

    /** 新增与导入共用分片和容量规则，由入口方法持有事务和库锁。 */
    private AgentKnowledgeDocumentVO insert(long knowledgeId, AgentKnowledgeDocumentDTO request, String sourceCipher) {
        Integer count = database.queryForObject(
                "SELECT COUNT(*) FROM t_agent_knowledge_document WHERE knowledge_id=?", Integer.class, knowledgeId);
        if (count != null && count >= 100) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_LIMIT);
        }
        List<String> chunks = split(request);
        var key = new GeneratedKeyHolder();
        try {
            database.update(connection -> {
                var statement = connection.prepareStatement("""
                        INSERT INTO t_agent_knowledge_document(knowledge_id,name,content,character_count,chunk_count,source_cipher)
                        VALUES(?,?,?,?,?,?)
                        """, new String[]{"id"});
                statement.setLong(1, knowledgeId);
                statement.setString(2, request.getName().strip());
                statement.setString(3, request.getContent());
                statement.setInt(4, request.getContent().codePointCount(0, request.getContent().length()));
                statement.setInt(5, chunks.size());
                statement.setString(6, sourceCipher);
                return statement;
            }, key);
        } catch (DuplicateKeyException duplicate) {
            throw new IceeBootException(409, ResponseMessage.Agent.KNOWLEDGE_DUPLICATE_DOCUMENT);
        }
        Number generated = key.getKey();
        if (generated == null) throw new IceeBootException(ResponseMessage.Agent.RESOURCE_DETAIL_SAVE_FAILED);
        return saveChunks(knowledgeId, generated.longValue(), chunks);
    }

    /** 手工更新清除旧原件，失败时原件、正文和旧分片一起恢复。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public AgentKnowledgeDocumentVO update(long knowledgeId, AgentKnowledgeDocumentUpdateDTO request) {
        requireLocal(knowledgeId, true);
        List<String> chunks = split(request);
        String content = request.getContent();
        try {
            int updated = database.update("""
                    UPDATE t_agent_knowledge_document SET name=?,content=?,character_count=?,chunk_count=?,source_cipher=NULL,
                    updated_at=CURRENT_TIMESTAMP(3) WHERE knowledge_id=? AND id=?
                    """, request.getName().strip(), content, content.codePointCount(0, content.length()),
                    chunks.size(), knowledgeId, request.getId());
            if (updated != 1) throw new IceeBootException(404, ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_NOT_FOUND);
        } catch (DuplicateKeyException duplicate) {
            throw new IceeBootException(409, ResponseMessage.Agent.KNOWLEDGE_DUPLICATE_DOCUMENT);
        }
        database.update("DELETE FROM t_agent_knowledge_chunk WHERE document_id=?", request.getId());
        return saveChunks(knowledgeId, request.getId(), chunks);
    }

    /** 按 Unicode 字符分片，相邻片段保留 80 字重叠，避免关键词恰好落在边界。 */
    private List<String> split(AgentKnowledgeDocumentDTO request) {
        String name = request.getName();
        String content = request.getContent();
        if (name == null || name.isBlank() || name.length() > 160 || name.chars().anyMatch(Character::isISOControl)
                || content == null || content.isBlank() || content.length() > 200000 || content.indexOf('\0') >= 0) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_INVALID);
        }
        var chunks = new ArrayList<String>();
        int[] characters = content.codePoints().toArray();
        for (int start = 0; start < characters.length; start += 620) {
            int length = Math.min(700, characters.length - start);
            chunks.add(new String(characters, start, length));
            if (start + length == characters.length) break;
        }
        return chunks;
    }

    /** 同步写入分片，提交后检索立刻可见。 */
    private AgentKnowledgeDocumentVO saveChunks(long knowledgeId, long documentId, List<String> chunks) {
        var rows = new ArrayList<Object[]>();
        for (int index = 0; index < chunks.size(); index++) {
            rows.add(new Object[]{documentId, index + 1, chunks.get(index)});
        }
        database.batchUpdate("""
                INSERT INTO t_agent_knowledge_chunk(document_id,chunk_index,content) VALUES(?,?,?)
                """, rows);
        return load(knowledgeId, documentId);
    }

    /** 删除正文，已建立的分片由外键级联删除。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(long knowledgeId, long documentId) {
        requireLocal(knowledgeId, true);
        int deleted = database.update("DELETE FROM t_agent_knowledge_document WHERE knowledge_id=? AND id=?",
                knowledgeId, documentId);
        if (deleted != 1) throw new IceeBootException(404, ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_NOT_FOUND);
    }

    /** 从控制台试查当前库，允许在启用前校对检索结果。 */
    @Override
    public List<AgentKnowledgeMatchVO> search(long knowledgeId, AgentKnowledgeSearchDTO request) {
        requireLocal(knowledgeId, false);
        return KnowledgeDocumentSearch.search(database, knowledgeId, request.getQuery(), request.getLimit());
    }

    /** 只查询发布时已绑定且当前仍存在、启用的同一库。停用和删除对旧会话立即生效。 */
    @Override
    @Transactional(readOnly = true, timeoutString = "${iceeboot.agent.knowledge-timeout-seconds:10}")
    public List<AgentKnowledgeMatchVO> searchBound(Capability library, String query) {
        return searchBound(library, query, null);
    }

    /** 所有绑定均实时核对库状态，文档授权从调用者的版本中取出。 */
    @Override
    @Transactional(readOnly = true, timeoutString = "${iceeboot.agent.knowledge-timeout-seconds:10}")
    public List<AgentKnowledgeMatchVO> searchBound(Capability library, String query, AgentKnowledgeSearch options) {
        if (library == null || library.kind() != CapabilityKind.KNOWLEDGE || !library.enabled()
                || library.tool() == null || library.tool().kind() != ToolKind.LOCAL || library.id() == null) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_LOCAL_REQUIRED);
        }
        var ids = database.queryForList("""
                SELECT id FROM t_agent_knowledge WHERE id=? AND code=? AND source_kind='LOCAL'
                    AND enabled=TRUE AND del_flag=0
                """, Long.class, library.id(), library.code());
        if (ids.isEmpty()) throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_LOCAL_REQUIRED);
        if (options == null) return KnowledgeDocumentSearch.search(database, library.id(), query, 5);
        return KnowledgeDocumentSearch.search(database, library.id(), query, options.topK(), options.minScore(),
                options.documentIds().get(library.id()));
    }
}
