package com.iceeboot.framework.vo.agent;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDateTime;
import java.util.List;

/** 技能历史和最新正式版本引用，不返回智能体配置或认证信息。
 * @author CodeIcee
 */
public record AgentSkillHistoryVO(List<Version> versions, List<Reference> references, String githubUrl,
                                  String githubRef, String sourcePath) {
    /** 旧技能没有归档时以当前内容展示第一版。
     * @author CodeIcee
     */
    public record Version(int version, @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime createdAt) {}

    /** 只有直接引用才能单项发布，父智能体的子版本需另行发布。
     * @author CodeIcee
     */
    public record Reference(long agentId, String code, String name, boolean draft, boolean direct, boolean indirect,
                            String activeReleaseId, int activeVersion, Integer skillVersion, boolean latest) {}
}
