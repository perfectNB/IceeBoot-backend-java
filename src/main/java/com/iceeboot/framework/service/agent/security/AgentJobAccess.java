package com.iceeboot.framework.service.agent.security;

import cn.dev33.satoken.stp.StpUtil;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.constant.SystemConstants;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.model.agent.Caller;
import com.iceeboot.framework.service.system.ISysUserService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.stereotype.Component;

/** 业务调用和排队执行使用同一编码权限，工作线程只能恢复提交时的登录会话。
 * @author CodeIcee
 */
@Component
@RequiredArgsConstructor
public class AgentJobAccess {
    private final AgentProperties properties;
    private final ISysUserService users;

    /** 从登录请求获取当前调用者，禁止外部传入身份。 */
    public Caller current(String code) {
        Long userId = TokenUtils.getCurrentUserId();
        if (userId == null || !allowed(userId, code)) {
            throw new IceeBootException(403, ResponseMessage.Agent.CALL_FORBIDDEN);
        }
        return new Caller(userId.toString(), TokenUtils.getToken());
    }

    /** 控制台只允许在用的超级管理员账号。 */
    public Caller admin() {
        Long id = TokenUtils.getCurrentUserId();
        if (id == null || !active(id) || !users.getUserRoles(id).contains("superAdmin")) {
            throw new IceeBootException(403, ResponseMessage.Agent.SUPER_ADMIN_REQUIRED);
        }
        return new Caller(id.toString(), TokenUtils.getToken());
    }

    /** 停用用户后，尚未失效的令牌也不允许继续启动任务。 */
    private boolean active(Long id) {
        var user = users.getById(id);
        return user != null && SystemConstants.Status.ACTIVE.equals(user.getStatus());
    }

    /** 只允许已显式授权的业务编码，超级管理员可使用全部已发布智能体。 */
    private boolean allowed(Long userId, String code) {
        if (!active(userId)) return false;
        if (users.getUserRoles(userId).contains("superAdmin")) return true;
        String permission = properties.getInvocationPermissions().get(code);
        if (permission == null || permission.isBlank()) return false;
        return users.getUserPermissions(userId).contains(permission);
    }

    /** 只保存不可直接用来登录的摘要，查询结果和事件不得包含它。 */
    public String fingerprint(Caller caller) {
        if (caller.accessToken() == null || caller.accessToken().isBlank()) {
            throw new IceeBootException(403, ResponseMessage.Agent.JOB_SESSION_EXPIRED);
        }
        return DigestUtils.sha256Hex(caller.accessToken());
    }

    /** 不借用其他设备的新令牌，登出或被撤权后拒绝启动。 */
    public Caller restore(String user, String code, String fingerprint) {
        Long userId = Long.valueOf(user);
        if (allowed(userId, code)) {
            for (String token : StpUtil.getTokenValueListByLoginId(userId)) {
                if (!DigestUtils.sha256Hex(token).equals(fingerprint)) continue;
                if (user.equals(String.valueOf(StpUtil.getLoginIdByToken(token)))) return new Caller(user, token);
            }
        }
        throw new IceeBootException(403, ResponseMessage.Agent.JOB_SESSION_EXPIRED);
    }
}
