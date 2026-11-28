package com.iceeboot.framework.service.workflow;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.constant.SystemConstants;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.vo.workflow.WorkflowViews.*;
import static com.iceeboot.framework.service.workflow.ApprovalEngine.TENANT;
import static com.iceeboot.framework.service.workflow.ApprovalEngine.rejectManagedTenant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.activiti.bpmn.model.BpmnModel;
import org.activiti.bpmn.model.FlowElement;
import org.activiti.bpmn.model.FlowNode;
import org.activiti.bpmn.model.GraphicInfo;
import org.activiti.bpmn.model.SequenceFlow;
import org.activiti.engine.HistoryService;
import org.activiti.engine.RepositoryService;
import org.activiti.engine.RuntimeService;
import org.activiti.engine.history.HistoricActivityInstance;
import org.activiti.engine.history.HistoricProcessInstance;
import org.activiti.engine.repository.ProcessDefinition;
import org.activiti.engine.runtime.ProcessInstance;
import org.activiti.image.ProcessDiagramGenerator;
import org.activiti.image.impl.DefaultProcessDiagramGenerator;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.function.Function;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 流程图资源、节点坐标及执行高亮，仅对普通流程开放。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class WorkflowDiagramService {
    private final RepositoryService repositoryService;
    private final RuntimeService runtimeService;
    private final HistoryService historyService;

    public Diagram getDefinitionDiagram(String definitionId) {
        ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
                .processDefinitionId(definitionId)
                .singleResult();
        if (definition == null || TENANT.equals(definition.getTenantId())) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_NOT_EXIST);
        }
        String diagramResourceName = definition.getDiagramResourceName();
        if (diagramResourceName != null) {
            try (InputStream inputStream = repositoryService.getResourceAsStream(definition.getDeploymentId(), diagramResourceName)) {
                if (inputStream != null) {
                    return buildContentResult(inputStream, SystemConstants.WorkflowValue.CONTENT_TYPE_PNG);
                }
            } catch (Exception e) {
                log.warn("读取流程定义图片失败，流程定义ID: {}", definitionId, e);
            }
        }
        return render(requireModel(definitionId), List.of(), List.of());
    }

    private BpmnModel requireModel(String definitionId) {
        BpmnModel model = repositoryService.getBpmnModel(definitionId);
        if (model == null) throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_NOT_EXIST);
        return model;
    }

    private Diagram buildContentResult(InputStream inputStream, String contentType) throws IOException {
        String base64 = Base64.getEncoder().encodeToString(inputStream.readAllBytes());
        return new Diagram(contentType, base64);
    }

    public List<Node> getDefinitionNodes(String definitionId) {
        var definition = repositoryService.createProcessDefinitionQuery().processDefinitionId(definitionId).singleResult();
        if (definition == null) throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_NOT_EXIST);
        rejectManagedTenant(definition.getTenantId());
        BpmnModel model = requireModel(definitionId);
        return nodes(model, id -> null);
    }

    private List<Node> nodes(BpmnModel model, Function<String, String> status) {
        List<Node> nodes = new ArrayList<>();
        for (org.activiti.bpmn.model.Process process : model.getProcesses()) {
            for (FlowElement element : process.getFlowElements()) {
                GraphicInfo graphicInfo = model.getGraphicInfo(element.getId());
                if (graphicInfo == null) {
                    continue;
                }
                nodes.add(new Node(element.getId(), element.getName(), element.getClass().getSimpleName(),
                        graphicInfo.getX(), graphicInfo.getY(), graphicInfo.getWidth(), graphicInfo.getHeight(),
                        status.apply(element.getId())));
            }
        }
        return nodes;
    }

    public List<Node> getProcessInstanceNodes(String processInstanceId) {
        DiagramContext context = diagramContext(processInstanceId);
        return nodes(context.model(), id -> {
            if (context.activeIds().contains(id)) return SystemConstants.WorkflowNodeStatus.ACTIVE;
            return context.completedIds().contains(id) ? SystemConstants.WorkflowNodeStatus.COMPLETED
                    : SystemConstants.WorkflowNodeStatus.PENDING;
        });
    }

    private record DiagramContext(BpmnModel model, Set<String> activeIds, Set<String> completedIds,
                                  List<HistoricActivityInstance> activities) {}

    private DiagramContext diagramContext(String processInstanceId) {
        String definitionId = null;
        ProcessInstance processInstance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
        if (processInstance != null) {
            rejectManagedTenant(processInstance.getTenantId());
            definitionId = processInstance.getProcessDefinitionId();
        } else {
            HistoricProcessInstance historicProcessInstance = historyService.createHistoricProcessInstanceQuery()
                    .processInstanceId(processInstanceId)
                    .singleResult();
            if (historicProcessInstance != null) {
                rejectManagedTenant(historicProcessInstance.getTenantId());
                definitionId = historicProcessInstance.getProcessDefinitionId();
            }
        }
        if (definitionId == null) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_INSTANCE_NOT_EXIST);
        }
        BpmnModel model = requireModel(definitionId);
        Set<String> activeIds = new HashSet<>();
        if (processInstance != null) {
            activeIds.addAll(runtimeService.getActiveActivityIds(processInstanceId));
        }
        List<HistoricActivityInstance> historicActivities = historyService.createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .orderByHistoricActivityInstanceStartTime()
                .asc()
                .list();
        Set<String> completedIds = new HashSet<>();
        for (HistoricActivityInstance historicActivity : historicActivities) {
            if (historicActivity.getEndTime() != null) {
                completedIds.add(historicActivity.getActivityId());
            }
        }
        return new DiagramContext(model, activeIds, completedIds, historicActivities);
    }

    public Diagram getProcessInstanceDiagram(String processInstanceId) {
        DiagramContext context = diagramContext(processInstanceId);
        BpmnModel model = context.model();
        List<String> highlightedActivities = new ArrayList<>(context.completedIds());
        highlightedActivities.addAll(context.activeIds());
        List<String> highlightedFlows = getHighLightedFlows(model, context.activities());
        return render(model, highlightedActivities, highlightedFlows);
    }

    private Diagram render(BpmnModel model, List<String> activities, List<String> flows) {
        ProcessDiagramGenerator generator = new DefaultProcessDiagramGenerator();
        try (InputStream stream = generator.generateDiagram(model, activities, flows, "Arial", "Arial", "Arial", false, null)) {
            if (stream == null) throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_DIAGRAM_NOT_EXIST);
            return buildContentResult(stream, SystemConstants.WorkflowValue.CONTENT_TYPE_PNG);
        } catch (IceeBootException expected) {
            throw expected;
        } catch (Exception e) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.GET_DEFINITION_DIAGRAM_FAILED, e);
        }
    }

    private List<String> getHighLightedFlows(BpmnModel model, List<HistoricActivityInstance> historicActivityInstances) {
        List<String> highFlows = new ArrayList<>();
        if (historicActivityInstances == null || historicActivityInstances.isEmpty()) {
            return highFlows;
        }
        for (int i = 0; i < historicActivityInstances.size() - 1; i++) {
            HistoricActivityInstance current = historicActivityInstances.get(i);
            FlowNode currentNode = getFlowNode(model, current.getActivityId());
            if (currentNode == null) {
                continue;
            }
            List<SequenceFlow> outgoingFlows = currentNode.getOutgoingFlows();
            if (outgoingFlows == null || outgoingFlows.isEmpty()) {
                continue;
            }
            List<HistoricActivityInstance> sameStartTimeNodes = new ArrayList<>();
            HistoricActivityInstance nextNode = historicActivityInstances.get(i + 1);
            sameStartTimeNodes.add(nextNode);
            for (int j = i + 1; j < historicActivityInstances.size() - 1; j++) {
                HistoricActivityInstance node1 = historicActivityInstances.get(j);
                HistoricActivityInstance node2 = historicActivityInstances.get(j + 1);
                if (node1.getStartTime() != null && node2.getStartTime() != null
                        && node1.getStartTime().equals(node2.getStartTime())) {
                    sameStartTimeNodes.add(node2);
                } else {
                    break;
                }
            }
            for (SequenceFlow sequenceFlow : outgoingFlows) {
                String targetRef = sequenceFlow.getTargetRef();
                for (HistoricActivityInstance candidate : sameStartTimeNodes) {
                    if (candidate.getActivityId().equals(targetRef)) {
                        highFlows.add(sequenceFlow.getId());
                        break;
                    }
                }
            }
        }
        return highFlows;
    }

    private FlowNode getFlowNode(BpmnModel model, String activityId) {
        if (model == null || activityId == null) {
            return null;
        }
        for (org.activiti.bpmn.model.Process process : model.getProcesses()) {
            FlowElement element = process.getFlowElement(activityId, true);
            if (element instanceof FlowNode flowNode) {
                return flowNode;
            }
        }
        return null;
    }
}
