package com.iceeboot.framework.service.workflow.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.constant.SystemConstants;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.workflow.ProcessDeployDTO;
import com.iceeboot.framework.dto.create.workflow.ProcessStartDTO;
import com.iceeboot.framework.dto.update.workflow.ProcessInstanceDeleteDTO;
import com.iceeboot.framework.dto.update.workflow.TaskCompleteDTO;
import com.iceeboot.framework.query.workflow.ProcessDefinitionQuery;
import com.iceeboot.framework.vo.workflow.WorkflowViews.*;
import com.iceeboot.framework.service.workflow.IWorkflowService;
import com.iceeboot.framework.service.workflow.WorkflowDiagramService;
import static com.iceeboot.framework.service.workflow.ApprovalEngine.TENANT;
import static com.iceeboot.framework.service.workflow.ApprovalEngine.rejectManagedTenant;
import com.iceeboot.framework.service.system.ISysUserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.activiti.engine.HistoryService;
import org.activiti.engine.RepositoryService;
import org.activiti.engine.RuntimeService;
import org.activiti.engine.TaskService;
import org.activiti.engine.history.HistoricProcessInstance;
import org.activiti.engine.impl.identity.Authentication;
import com.iceeboot.framework.vo.workflow.ProcessInstanceVO;
import com.iceeboot.common.utils.TokenUtils;
import org.springframework.transaction.annotation.Transactional;
import org.activiti.engine.repository.Deployment;
import org.activiti.engine.repository.ProcessDefinition;
import org.activiti.engine.runtime.ProcessInstance;
import org.activiti.engine.task.Task;
import org.activiti.engine.task.Comment;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Comparator;

/**
 * 工作流服务实现类
 * 
 * @author CodeIcee
 * @date 2025-08-12
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkflowServiceImpl implements IWorkflowService {

    private final RuntimeService runtimeService;
    private final TaskService taskService;
    private final HistoryService historyService;
    private final RepositoryService repositoryService;
    private final ISysUserService userService;
    private final WorkflowDiagramService diagrams;

    @Override
    public ProcessInstance startProcess(String processDefinitionKey, Map<String, Object> variables) {
        try {
            ProcessInstance processInstance = runtimeService.startProcessInstanceByKey(processDefinitionKey, variables);
            log.info("启动流程实例成功，流程定义Key: {}, 流程实例ID: {}", processDefinitionKey, processInstance.getId());
            return processInstance;
        } catch (Exception e) {
            log.error("启动流程实例失败，流程定义Key: {}", processDefinitionKey, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.START_PROCESS_FAILED, e);
        }
    }

    @Override
    public ProcessInstance startProcess(String processDefinitionKey, String businessKey, Map<String, Object> variables) {
        try {
            ProcessInstance processInstance = runtimeService.startProcessInstanceByKey(processDefinitionKey, businessKey, variables);
            log.info("启动流程实例成功，流程定义Key: {}, 业务Key: {}, 流程实例ID: {}", 
                    processDefinitionKey, businessKey, processInstance.getId());
            return processInstance;
        } catch (Exception e) {
            log.error("启动流程实例失败，流程定义Key: {}, 业务Key: {}", processDefinitionKey, businessKey, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.START_PROCESS_FAILED, e);
        }
    }

    @Override
    @Transactional
    public ProcessInstance startProcess(ProcessStartDTO dto) {
        if (dto == null || dto.getProcessDefinitionKey() == null || dto.getProcessDefinitionKey().isBlank()) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_KEY_EMPTY);
        }
        String previous = Authentication.getAuthenticatedUserId();
        Authentication.setAuthenticatedUserId(TokenUtils.getCurrentUserIdAsString());
        try {
            ProcessInstance processInstance;
            if (dto.getBusinessKey() != null && !dto.getBusinessKey().isBlank()) {
                processInstance = startProcess(dto.getProcessDefinitionKey(), dto.getBusinessKey(), dto.getVariables());
            } else {
                processInstance = startProcess(dto.getProcessDefinitionKey(), dto.getVariables());
            }
            if (dto.getProcessInstanceName() != null && !dto.getProcessInstanceName().isBlank()) {
                runtimeService.setProcessInstanceName(processInstance.getId(), dto.getProcessInstanceName());
            }
            return processInstance;
        } finally {
            Authentication.setAuthenticatedUserId(previous);
        }
    }

    @Override
    @Transactional
    public void completeTask(String taskId, Map<String, Object> variables) {
        completeTask(taskId, variables, null);
    }

    @Override
    @Transactional
    public void completeTask(TaskCompleteDTO dto) {
        if (dto == null || dto.getTaskId() == null || dto.getTaskId().isBlank()) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.TASK_ID_EMPTY);
        }
        completeTask(dto.getTaskId(), dto.getVariables(), dto.getComment());
    }

    @Override
    public List<Task> getUserTasks(String assignee) {
        Long actor = requireActor();
        String username = actorName(actor);
        requireOwnTaskList(assignee, actor, username);
        try {
            Set<String> assigneeCandidates = new HashSet<>();
            assigneeCandidates.add(actor.toString());
            assigneeCandidates.add(username);
            List<String> roleCodes = userService.getUserRoles(actor);
            Map<String, Task> matches = new HashMap<>();
            for (String candidate : assigneeCandidates) {
                addTasks(matches, taskService.createTaskQuery().taskAssignee(candidate).list());
            }
            if (roleCodes != null && !roleCodes.isEmpty()) {
                addTasks(matches, taskService.createTaskQuery().taskCandidateGroupIn(roleCodes).list());
            }
            List<Task> tasks = matches.values().stream().sorted(Comparator.comparing(Task::getCreateTime).reversed()).toList();
            log.debug("查询用户任务成功，用户: {}, 任务数量: {}", assignee, tasks.size());
            return tasks;
        } catch (Exception e) {
            log.error("查询用户任务失败，用户: {}", assignee, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.QUERY_USER_TASKS_FAILED, e);
        }
    }

    @Override
    public List<Task> getCandidateTasks(String candidateUser) {
        Long actor = requireActor();
        requireOwnTaskList(candidateUser, actor, actorName(actor));
        try {
            List<Task> tasks = taskService.createTaskQuery()
                    .taskCandidateUser(candidateUser)
                    .orderByTaskCreateTime()
                    .desc()
                    .list();
            log.debug("查询候选任务成功，候选用户: {}, 任务数量: {}", candidateUser, tasks.size());
            return tasks;
        } catch (Exception e) {
            log.error("查询候选任务失败，候选用户: {}", candidateUser, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.QUERY_CANDIDATE_TASKS_FAILED, e);
        }
    }

    @Override
    @Transactional
    public void claimTask(String taskId, String userId) {
        if (taskId == null || taskId.isBlank()) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.TASK_ID_EMPTY);
        }
        Long actor = requireActor();
        String username = actorName(actor);
        if (userId != null && !userId.equals(actor.toString()) && !userId.equals(username)) {
            throw new IceeBootException("只能为当前用户认领任务");
        }
        try {
            Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
            if (task == null || TENANT.equals(task.getTenantId())) {
                throw new IceeBootException(ResponseMessage.WorkflowMessage.TASK_NOT_EXIST_PREFIX + taskId);
            }
            if (task.getAssignee() != null) {
                requireAssignee(task);
                return;
            }
            List<String> roles = userService.getUserRoles(actor);
            boolean eligible = taskService.getIdentityLinksForTask(taskId).stream().anyMatch(link ->
                    "candidate".equals(link.getType()) && (actor.toString().equals(link.getUserId())
                    || (username != null && username.equals(link.getUserId()))
                    || (link.getGroupId() != null && roles != null && roles.contains(link.getGroupId()))));
            if (!eligible) throw new IceeBootException("当前用户不是任务候选人");
            taskService.claim(taskId, actor.toString());
            log.info("认领任务成功，任务ID: {}, 认领人: {}", taskId, actor);
        } catch (Exception e) {
            log.error("认领任务失败，任务ID: {}, 认领人: {}", taskId, userId, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.TASK_CLAIM_FAILED, e);
        }
    }

    @Override
    @Transactional
    public void unclaimTask(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.TASK_ID_EMPTY);
        }
        try {
            Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
            if (task == null || TENANT.equals(task.getTenantId())) {
                throw new IceeBootException(ResponseMessage.WorkflowMessage.TASK_NOT_EXIST_PREFIX + taskId);
            }
            requireAssignee(task);
            taskService.unclaim(taskId);
            log.info("取消认领任务成功，任务ID: {}", taskId);
        } catch (Exception e) {
            log.error("取消认领任务失败，任务ID: {}", taskId, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.TASK_UNCLAIM_FAILED, e);
        }
    }

    @Override
    public List<Task> getMyTasks() {
        Long userId = com.iceeboot.common.utils.TokenUtils.getCurrentUserId();
        if (userId == null) {
            throw new IceeBootException(ResponseMessage.Common.UNAUTHORIZED);
        }
        var user = userService.getById(userId);
        if (user == null) {
            throw new IceeBootException(ResponseMessage.Auth.USER_NOT_EXIST);
        }
        String userIdString = String.valueOf(userId);
        String username = user.getUsername();
        List<String> roleCodes = userService.getUserRoles(userId);
        Map<String, Task> taskMap = new HashMap<>();
        addTasks(taskMap, taskService.createTaskQuery().taskAssignee(userIdString).list());
        if (username != null && !username.isBlank()) {
            addTasks(taskMap, taskService.createTaskQuery().taskAssignee(username).list());
        }
        addTasks(taskMap, taskService.createTaskQuery().taskCandidateUser(userIdString).list());
        if (username != null && !username.isBlank()) {
            addTasks(taskMap, taskService.createTaskQuery().taskCandidateUser(username).list());
        }
        if (roleCodes != null && !roleCodes.isEmpty()) {
            addTasks(taskMap, taskService.createTaskQuery().taskCandidateGroupIn(roleCodes).list());
        }
        return taskMap.values().stream()
                .sorted(Comparator.comparing(Task::getCreateTime).reversed())
                .toList();
    }

    @Override
    public List<Definition> getDefinitions(ProcessDefinitionQuery query) {
        boolean latestOnly = query == null || query.getLatestOnly() == null || Boolean.TRUE.equals(query.getLatestOnly());
        List<ProcessDefinition> definitions = latestOnly
                ? repositoryService.createProcessDefinitionQuery().latestVersion().orderByProcessDefinitionKey().asc().list()
                : repositoryService.createProcessDefinitionQuery().orderByProcessDefinitionKey().asc().list();
        List<Definition> result = new ArrayList<>();
        for (ProcessDefinition definition : definitions) {
            if (TENANT.equals(definition.getTenantId())) continue;
            result.add(Definition.from(definition));
        }
        return result;
    }

    @Override
    public DeploymentResult deployProcess(ProcessDeployDTO dto) {
        if (dto == null || dto.getFile() == null || dto.getFile().isEmpty()) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_FILE_EMPTY);
        }
        try {
            rejectManagedTenant(dto.getTenantId());
            String fileName = dto.getFile().getOriginalFilename();
            if (fileName == null || fileName.isBlank()) {
                fileName = SystemConstants.WorkflowValue.DEFAULT_BPMN_FILE_NAME;
            }
            String deployName = dto.getName();
            if (deployName == null || deployName.isBlank()) {
                deployName = fileName;
            }
            Deployment deployment = repositoryService.createDeployment()
                    .name(deployName)
                    .category(dto.getCategory())
                    .tenantId(dto.getTenantId())
                    .addInputStream(fileName, dto.getFile().getInputStream())
                    .deploy();
            return DeploymentResult.from(deployment);
        } catch (Exception e) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.DEPLOY_PROCESS_FAILED, e);
        }
    }

    @Override
    public DeploymentResult updateProcessDefinition(String definitionId, ProcessDeployDTO dto) {
        if (definitionId == null || definitionId.isBlank()) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_ID_EMPTY);
        }
        if (dto == null || dto.getFile() == null || dto.getFile().isEmpty()) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_FILE_EMPTY);
        }
        ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
                .processDefinitionId(definitionId)
                .singleResult();
        if (definition == null || TENANT.equals(definition.getTenantId())) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_NOT_EXIST);
        }
        try {
            String fileName = dto.getFile().getOriginalFilename();
            if (fileName == null || fileName.isBlank()) {
                fileName = SystemConstants.WorkflowValue.DEFAULT_BPMN_FILE_NAME;
            }
            String deployName = dto.getName();
            if (deployName == null || deployName.isBlank()) {
                deployName = definition.getName();
            }
            rejectManagedTenant(dto.getTenantId());
            String category = dto.getCategory();
            String tenantId = dto.getTenantId();
            Deployment deployment = repositoryService.createDeployment()
                    .name(deployName)
                    .category(category != null ? category : definition.getCategory())
                    .tenantId(tenantId != null ? tenantId : definition.getTenantId())
                    .addInputStream(fileName, dto.getFile().getInputStream())
                    .deploy();
            return DeploymentResult.from(deployment);
        } catch (Exception e) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.UPDATE_PROCESS_DEFINITION_FAILED, e);
        }
    }

    @Override
    public void deleteProcessDefinition(String definitionId, boolean cascade) {
        if (definitionId == null || definitionId.isBlank()) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_ID_EMPTY);
        }
        ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
                .processDefinitionId(definitionId)
                .singleResult();
        if (definition == null || TENANT.equals(definition.getTenantId())) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_NOT_EXIST);
        }
        try {
            repositoryService.deleteDeployment(definition.getDeploymentId(), cascade);
        } catch (Exception e) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.DELETE_PROCESS_DEFINITION_FAILED, e);
        }
    }

    @Override
    public String getDefinitionXml(String definitionId) {
        ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
                .processDefinitionId(definitionId)
                .singleResult();
        if (definition == null || TENANT.equals(definition.getTenantId())) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_NOT_EXIST);
        }
        try (InputStream inputStream = repositoryService.getResourceAsStream(definition.getDeploymentId(), definition.getResourceName())) {
            if (inputStream == null) {
                throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_RESOURCE_NOT_EXIST);
            }
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.GET_DEFINITION_XML_FAILED, e);
        }
    }

    @Override
    public Diagram getDefinitionDiagram(String definitionId) {
        return diagrams.getDefinitionDiagram(definitionId);
    }

    @Override
    public List<Node> getDefinitionNodes(String definitionId) {
        return diagrams.getDefinitionNodes(definitionId);
    }

    @Override
    public List<InstanceRow> getProcessInstances(String definitionKey, String businessKey, Boolean includeEnded) {
        try {
            List<InstanceRow> result = new ArrayList<>();
            var runtimeQuery = runtimeService.createProcessInstanceQuery();
            if (definitionKey != null && !definitionKey.isBlank()) {
                runtimeQuery.processDefinitionKey(definitionKey);
            }
            if (businessKey != null && !businessKey.isBlank()) {
                runtimeQuery.processInstanceBusinessKey(businessKey);
            }
            List<ProcessInstance> runningInstances = runtimeQuery.orderByProcessInstanceId().desc().list();
            for (ProcessInstance instance : runningInstances) {
                if (TENANT.equals(instance.getTenantId())) continue;
                result.add(new InstanceRow(instance.getId(), instance.getProcessDefinitionId(),
                        instance.getProcessDefinitionKey(), instance.getName(), instance.getBusinessKey(),
                        instance.getStartTime(), null, SystemConstants.WorkflowNodeStatus.ACTIVE));
            }
            if (includeEnded != null && includeEnded) {
                var historyQuery = historyService.createHistoricProcessInstanceQuery().finished();
                if (definitionKey != null && !definitionKey.isBlank()) {
                    historyQuery.processDefinitionKey(definitionKey);
                }
                if (businessKey != null && !businessKey.isBlank()) {
                    historyQuery.processInstanceBusinessKey(businessKey);
                }
                List<HistoricProcessInstance> finishedInstances = historyQuery.orderByProcessInstanceEndTime().desc().list();
                for (HistoricProcessInstance instance : finishedInstances) {
                    if (TENANT.equals(instance.getTenantId())) continue;
                    result.add(new InstanceRow(instance.getId(), instance.getProcessDefinitionId(),
                            instance.getProcessDefinitionKey(), instance.getName(), instance.getBusinessKey(),
                            instance.getStartTime(), instance.getEndTime(), SystemConstants.WorkflowNodeStatus.COMPLETED));
                }
            }
            return result;
        } catch (Exception e) {
            log.error("查询流程实例列表失败", e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.QUERY_PROCESS_INSTANCES_FAILED, e);
        }
    }

    @Override
    public ProcessInstanceVO getInstanceDetail(String id) {
        ProcessInstance running = getProcessInstance(id);
        if (running != null) return ProcessInstanceVO.from(running);
        HistoricProcessInstance historic = historyService.createHistoricProcessInstanceQuery().processInstanceId(id).singleResult();
        if (historic == null || TENANT.equals(historic.getTenantId())) throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_INSTANCE_NOT_EXIST);
        return ProcessInstanceVO.from(historic);
    }

    @Override
    public ProcessInstance getProcessInstance(String processInstanceId) {
        try {
            ProcessInstance processInstance = runtimeService.createProcessInstanceQuery()
                    .processInstanceId(processInstanceId)
                    .singleResult();
            log.debug("查询流程实例成功，流程实例ID: {}", processInstanceId);
            if (processInstance != null) rejectManagedTenant(processInstance.getTenantId());
            return processInstance;
        } catch (Exception e) {
            log.error("查询流程实例失败，流程实例ID: {}", processInstanceId, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.QUERY_PROCESS_INSTANCE_FAILED, e);
        }
    }

    @Override
    public List<Node> getProcessInstanceNodes(String processInstanceId) {
        return diagrams.getProcessInstanceNodes(processInstanceId);
    }

    @Override
    public Diagram getProcessInstanceDiagram(String processInstanceId) {
        return diagrams.getProcessInstanceDiagram(processInstanceId);
    }

    @Override
    public List<HistoryRow> getProcessInstanceHistory(String processInstanceId) {
        getInstanceDetail(processInstanceId);
        return historyService.createHistoricTaskInstanceQuery()
                .processInstanceId(processInstanceId)
                .orderByHistoricTaskInstanceStartTime().asc().list().stream()
                .map(task -> {
                    HistoryActor assignee = historyActor(task.getAssignee());
                    List<Comment> comments = taskService.getTaskComments(task.getId());
                    List<HistoryComment> details = comments == null || comments.isEmpty() ? null
                            : comments.stream().map(this::historyComment).toList();
                    String status = task.getEndTime() == null ? SystemConstants.WorkflowNodeStatus.ACTIVE
                            : SystemConstants.WorkflowNodeStatus.COMPLETED;
                    return new HistoryRow(task.getId(), task.getName(), task.getAssignee(), task.getStartTime(),
                            task.getEndTime(), status, assignee.id(), assignee.name(), assignee.roles(), details);
                }).toList();
    }

    private HistoryComment historyComment(Comment comment) {
        HistoryActor author = historyActor(comment.getUserId());
        return new HistoryComment(comment.getUserId(), comment.getTime(), comment.getFullMessage(),
                author.name(), author.roles());
    }

    private record HistoryActor(Long id, String name, List<String> roles) {}

    private HistoryActor historyActor(String assignee) {
        if (assignee == null || assignee.isBlank()) return new HistoryActor(null, null, null);
        Long id = parseUserId(assignee);
        var user = id == null ? userService.getUserByUsername(assignee) : userService.getById(id);
        if (user == null) return new HistoryActor(id, null, id == null ? null : userService.getUserRoles(id));
        String name = user.getNickname();
        if (name == null || name.isBlank()) name = user.getUsername();
        return new HistoryActor(user.getId(), name, userService.getUserRoles(user.getId()));
    }

    @Override
    public void deleteProcessInstance(String processInstanceId, String deleteReason) {
        try {
            getProcessInstance(processInstanceId);
            runtimeService.deleteProcessInstance(processInstanceId, deleteReason);
            log.info("删除流程实例成功，流程实例ID: {}, 删除原因: {}", processInstanceId, deleteReason);
        } catch (Exception e) {
            log.error("删除流程实例失败，流程实例ID: {}", processInstanceId, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.DELETE_PROCESS_INSTANCE_FAILED, e);
        }
    }

    @Override
    public void deleteProcessInstance(ProcessInstanceDeleteDTO dto) {
        if (dto == null || dto.getProcessInstanceId() == null || dto.getProcessInstanceId().isBlank()) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_INSTANCE_ID_EMPTY);
        }
        String deleteReason = dto.getDeleteReason();
        if (deleteReason == null || deleteReason.isBlank()) {
            deleteReason = SystemConstants.WorkflowValue.DEFAULT_DELETE_REASON;
        }
        deleteProcessInstance(dto.getProcessInstanceId(), deleteReason);
    }

    @Override
    public boolean isProcessEnded(String processInstanceId) {
        return getInstanceDetail(processInstanceId).ended();
    }

    @Override
    public void endProcess(String processInstanceId) {
        try {
            ProcessInstance processInstance = getProcessInstance(processInstanceId);
            if (processInstance != null) {
                runtimeService.deleteProcessInstance(processInstanceId, SystemConstants.WorkflowValue.DEFAULT_END_REASON);
                log.info("结束流程成功，流程实例ID: {}", processInstanceId);
            } else {
                getInstanceDetail(processInstanceId);
            }
        } catch (Exception e) {
            log.error("结束流程失败，流程实例ID: {}", processInstanceId, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.END_PROCESS_FAILED, e);
        }
    }

    private void requireOwnTaskList(String requested, Long actor, String username) {
        if (!actor.toString().equals(requested) && !username.equals(requested))
            throw new IceeBootException("只能查询自己的待办");
    }

    private Long requireActor() {
        Long actor = TokenUtils.getCurrentUserId();
        if (actor == null) throw new IceeBootException(ResponseMessage.Common.UNAUTHORIZED);
        return actor;
    }

    private String actorName(Long actor) {
        var user = userService.getById(actor);
        if (user == null) throw new IceeBootException(ResponseMessage.Auth.USER_NOT_EXIST);
        return user.getUsername();
    }

    private void requireAssignee(Task task) {
        String assigned = task.getAssignee();
        Long actor = requireActor();
        if (assigned == null || !(assigned.equals(actor.toString()) || assigned.equals(actorName(actor)))) {
            throw new IceeBootException("只有任务办理人可以执行此操作");
        }
    }

    private void completeTask(String taskId, Map<String, Object> variables, String comment) {
        try {
            Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
            if (task == null || TENANT.equals(task.getTenantId())) {
                throw new IceeBootException(ResponseMessage.WorkflowMessage.TASK_NOT_EXIST_PREFIX + taskId);
            }
            requireAssignee(task);
            if (comment != null && !comment.isBlank()) {
                String previous = Authentication.getAuthenticatedUserId();
                Authentication.setAuthenticatedUserId(requireActor().toString());
                try {
                    taskService.addComment(taskId, task.getProcessInstanceId(), comment);
                } finally {
                    Authentication.setAuthenticatedUserId(previous);
                }
            }
            taskService.complete(taskId, variables);
            log.info("完成任务成功，任务ID: {}, 任务名称: {}", taskId, task.getName());
        } catch (Exception e) {
            log.error("完成任务失败，任务ID: {}", taskId, e);
            throw new IceeBootException(ResponseMessage.WorkflowMessage.COMPLETE_TASK_FAILED, e);
        }
    }

    private void addTasks(Map<String, Task> taskMap, List<Task> tasks) {
        if (tasks == null || tasks.isEmpty()) {
            return;
        }
        for (Task task : tasks) {
            if (TENANT.equals(task.getTenantId())) continue;
            taskMap.putIfAbsent(task.getId(), task);
        }
    }

    private Long parseUserId(String value) {
        try {
            return Long.valueOf(value);
        } catch (Exception e) {
            return null;
        }
    }
}
