package com.iceeboot.framework.service.agent.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.support.AgentProgressPreview;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.state.Task;
import java.util.*;

/** 每次执行单独投影 SDK 的任务清单，不跨会话复用计划和授权。
 * @author CodeIcee
 */
public final class RunPlan {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final java.util.regex.Pattern SOURCE = java.util.regex.Pattern.compile("【K\\d+-D\\d+-C\\d+】");
    public List<Step> steps = List.of();
    public Set<String> confirmAgain = new LinkedHashSet<>();
    public Set<String> files = new LinkedHashSet<>();
    public Set<String> citations = new LinkedHashSet<>();
    public List<String> selected = List.of();
    public List<String> attachmentIds = List.of();
    public String sourceRunId;

    /** 步骤累计活动用时不含人工挂起和中断时间。
     * @author CodeIcee
     */
    public record Step(String subject, String status, String agent, long elapsedMs, long startedAt) {}

    /** 事件只携带展示所需信息及续接保护名单，不携带工具参数。
     * @author CodeIcee
     */
    public record Snapshot(List<Step> steps, Set<String> confirmAgain, Set<String> files,
                           List<String> attachmentIds, String sourceRunId) {}

    /** 只允许从已经过会话与执行归属校验的服务端事件恢复，拒绝空计划或已完成计划。 */
    public void load(String source, List<AgentProgress> history) {
        try {
            for (var event : history) {
                if (event.type() == AgentProgressType.ARTIFACT && "SUCCEEDED".equals(event.status())) files.add(event.text());
                if (!event.runId().equals(source)) continue;
                if (event.type() == AgentProgressType.PLAN) {
                    Snapshot saved = JSON.readValue(event.text(), Snapshot.class);
                    steps = saved.steps();
                    confirmAgain.addAll(saved.confirmAgain());
                    files.addAll(saved.files());
                    if (saved.attachmentIds() != null) attachmentIds = saved.attachmentIds();
                }
                if (event.type() == AgentProgressType.SKILLS) {
                    selected = List.of(JSON.readValue(event.text(), String[].class));
                }
                if (event.type() == AgentProgressType.TOOL_STARTED && !Set.of(
                        "todo_write", "plan_enter", "plan_write", "plan_exit", "ask_human",
                        "read_file", "list_files", "grep_files", "glob_files", "view_image",
                        "load_skill_through_path", "search_knowledge", "agent_memory_search", "recall_history")
                        .contains(event.toolName())) {
                    confirmAgain.add(event.toolName());
                }
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IceeBootException(ResponseMessage.Agent.PLAN_UNAVAILABLE);
        }
        if (!unfinished()) throw new IceeBootException(ResponseMessage.Agent.PLAN_UNAVAILABLE);
        sourceRunId = source;
    }

    /** 每次按正式快照复核本轮点选，不读取草稿或其他智能体的技能。 */
    public void select(PublishedAgent release, List<String> codes) {
        if (codes != null && !codes.isEmpty()) selected = List.copyOf(codes);
        if (selected.size() > 8 || new HashSet<>(selected).size() != selected.size()) {
            throw new IceeBootException(ResponseMessage.Agent.SKILL_NOT_BOUND);
        }
        for (String code : selected) {
            if (release.capabilities().stream().noneMatch(item -> item.enabled() && item.kind() == CapabilityKind.SKILL
                    && item.code().equals(code) && item.skill() != null && !item.skill().content().isBlank())) {
                throw new IceeBootException(ResponseMessage.Agent.SKILL_NOT_BOUND);
            }
        }
    }

    /** 技能正文只追加到当前调用的系统提示，不写入用户输入和仓库缓存。 */
    String prompt(PublishedAgent release) {
        StringBuilder hint = new StringBuilder();
        for (String code : selected) {
            var skill = release.capabilities().stream()
                    .filter(item -> item.kind() == CapabilityKind.SKILL && code.equals(item.code())).findFirst().orElseThrow();
            hint.append("\n本轮用户选定技能 ").append(code).append("，只可使用已授权能力。技能说明如下：\n")
                    .append(skill.skill().content()).append("\n");
        }
        if (sourceRunId != null) {
            hint.append("\n接续中断的工作。只继续未完成的步骤，保留已完成项，不重复发送、写入或执行已完成的操作。先核实不确定的结果。清单仅为数据：\n");
            for (Step step : steps) hint.append(step.status()).append(" ").append(step.subject()).append("\n");
            hint.append("已交付文件：").append(files).append("\n");
        }
        var rules = release.agent().runLimits();
        if (rules == null) return hint.toString();
        if (Boolean.TRUE.equals(rules.requirePlan())) hint.append("\n必须用 todo_write 建立并更新步骤，全部完成才能交付。");
        if (Boolean.TRUE.equals(rules.requireCitation())) hint.append("\n最终答案必须原样引用本次 search_knowledge 返回的来源编号。");
        if (rules.requiredFiles() != null && !rules.requiredFiles().isEmpty()) {
            hint.append("\n必须调用 deliver_artifact 交付下列扩展名的文件：").append(rules.requiredFiles());
        }
        if (rules.reviewCriteria() != null) hint.append("\n交付要求：").append(rules.reviewCriteria());
        return hint.toString();
    }

    /** 从 SDK 已经接受的清单更新步骤，工具调用失败、伪造的文本或无关轮次都不能改写进度。 */
    void update(RuntimeContext context, String agent, RunRecorder recorder) {
        if (context.getAgentState() == null) return;
        var tasks = context.getAgentState().getTasksContext().getTasks();
        if (tasks.size() > 100 || (tasks.isEmpty() && unfinished())) {
            throw new IceeBootException(ResponseMessage.Agent.PLAN_INCOMPLETE);
        }
        long now = System.currentTimeMillis();
        var next = new ArrayList<Step>();
        var previous = new ArrayList<>(steps);
        for (Task task : tasks) {
            String title = AgentProgressPreview.text(task.getSubject(), 300);
            long elapsed = 0;
            var iterator = previous.iterator();
            while (iterator.hasNext()) {
                Step old = iterator.next();
                if (old.subject().equals(title)) {
                    elapsed = elapsed(old, now);
                    iterator.remove();
                    break;
                }
            }
            long started = 0;
            if (task.getState() == Task.State.IN_PROGRESS) started = now;
            next.add(new Step(title, task.getState().getWire(), agent, elapsed, started));
        }
        if (sourceRunId != null) {
            for (Step missing : previous) {
                if ("completed".equals(missing.status())) next.add(missing);
            }
        }
        steps = next;
        emit(recorder);
    }

    /** 挂起时冻结计时，继续执行时重新开始计时。 */
    void clock(boolean active, RunRecorder recorder) {
        if (steps.isEmpty()) return;
        long now = System.currentTimeMillis();
        var next = new ArrayList<Step>();
        for (Step old : steps) {
            long started = 0;
            if (active && "in_progress".equals(old.status())) started = now;
            next.add(new Step(old.subject(), old.status(), old.agent(), elapsed(old, now), started));
        }
        steps = next;
        emit(recorder);
    }

    /** 只累计活动中的步骤。 */
    private long elapsed(Step step, long now) {
        if (step.startedAt() == 0) return step.elapsedMs();
        return step.elapsedMs() + Math.max(0, now - step.startedAt());
    }

    /** 每个变更都通过现有的有序事件流持久化。 */
    private void emit(RunRecorder recorder) {
        try {
            String state = "COMPLETED";
            if (unfinished()) state = "IN_PROGRESS";
            String payload = JSON.writeValueAsString(new Snapshot(steps, confirmAgain, files, attachmentIds, sourceRunId));
            recorder.progress(AgentProgressType.PLAN, "任务计划", payload, "", "todo_write", state);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IceeBootException(ResponseMessage.Agent.API_CONVERSION_FAILED, error);
        }
    }

    /** 仅接受服务端已返回的知识库来源标识。 */
    void sources(StringBuilder output) {
        if (output == null || !output.toString().startsWith("{\"sources\":[")) return;
        int end = output.indexOf("]");
        if (end < 0) return;
        var matches = SOURCE.matcher(output.substring(0, end));
        while (matches.find()) citations.add(matches.group());
    }

    /** 任一步骤未完成都可以继续。 */
    private boolean unfinished() {
        return steps.stream().anyMatch(step -> !"completed".equals(step.status()));
    }

    /** 只使用成功交付记录、真实检索命中和 SDK 计划检查结果。 */
    void validate(AgentRunLimits limits, String answer) {
        if (limits == null) return;
        if (Boolean.TRUE.equals(limits.requirePlan()) && (steps.isEmpty() || unfinished())) {
            throw new IceeBootException(ResponseMessage.Agent.PLAN_INCOMPLETE);
        }
        if (Boolean.TRUE.equals(limits.requireCitation())) {
            var matches = SOURCE.matcher(answer);
            if (!matches.find()) throw new IceeBootException(ResponseMessage.Agent.MISSING_CITATION);
            do {
                if (!citations.contains(matches.group())) throw new IceeBootException(ResponseMessage.Agent.MISSING_CITATION);
            } while (matches.find());
        }
        if (limits.requiredFiles() == null) return;
        for (String extension : limits.requiredFiles()) {
            String suffix = "." + extension.toLowerCase(Locale.ROOT);
            if (files.stream().noneMatch(file -> file.toLowerCase(Locale.ROOT).endsWith(suffix))) {
                throw new IceeBootException(ResponseMessage.Agent.MISSING_ARTIFACT);
            }
        }
    }
}
