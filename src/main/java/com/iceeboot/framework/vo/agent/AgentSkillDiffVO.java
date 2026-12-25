package com.iceeboot.framework.vo.agent;

import java.util.List;

/** 比较两版正文、资源和绑定，GitHub 预览可另带待编辑的候选内容。
 * @author CodeIcee
 */
public record AgentSkillDiffVO(List<Change> changes, AgentSkillVO candidate) {
    /** null 表示文件不存在，空字符串表示空文件。
     * @author CodeIcee
     */
    public record Change(String path, String before, String after) {}
}
