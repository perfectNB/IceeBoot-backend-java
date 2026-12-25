package com.iceeboot.framework.model.agent;

/** 仅记录公开 GitHub 导入来源，子目录与预览包内路径用于唯一定位技能。
 * @author CodeIcee
 */
public record AgentSkillOrigin(String url, String ref, String path, String sourcePath) {}
