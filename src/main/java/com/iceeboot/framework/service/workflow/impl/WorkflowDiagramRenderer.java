package com.iceeboot.framework.service.workflow.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.constant.SystemConstants;
import com.iceeboot.common.exception.IceeBootException;
import org.activiti.bpmn.model.BpmnModel;
import org.activiti.bpmn.model.FlowElement;
import org.activiti.bpmn.model.FlowNode;
import org.activiti.engine.history.HistoricActivityInstance;
import org.activiti.image.impl.DefaultProcessDiagramGenerator;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/** 流程定义与实例共用绘制和编码逻辑，访问控制仍由工作流服务负责。 */
final class WorkflowDiagramRenderer {
    private WorkflowDiagramRenderer() {}

    static Map<String, Object> render(BpmnModel model, List<String> activities, List<HistoricActivityInstance> history) {
        if (model == null) throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_NOT_EXIST);
        try (var stream = new DefaultProcessDiagramGenerator().generateDiagram(model, activities,
                highlightedFlows(model, history), "Arial", "Arial", "Arial", false, null)) {
            if (stream == null) throw new IceeBootException(ResponseMessage.WorkflowMessage.PROCESS_DEFINITION_DIAGRAM_NOT_EXIST);
            return png(stream);
        } catch (IOException e) {
            throw new IceeBootException(ResponseMessage.WorkflowMessage.GET_DEFINITION_DIAGRAM_FAILED, e);
        }
    }

    static Map<String, Object> png(InputStream input) throws IOException {
        return Map.of(SystemConstants.WorkflowResponseKey.CONTENT_TYPE, SystemConstants.WorkflowValue.CONTENT_TYPE_PNG,
                SystemConstants.WorkflowResponseKey.DATA, Base64.getEncoder().encodeToString(input.readAllBytes()));
    }

    /** 同时开始的后继节点属于同一组。倒序维护后继集合，避免为每个并行节点重复扫描整组。 */
    static List<String> highlightedFlows(BpmnModel model, List<HistoricActivityInstance> history) {
        var flows = new ArrayDeque<String>();
        var next = new HashSet<String>();
        for (int i = history.size() - 2; i >= 0; i--) {
            var successor = history.get(i + 1);
            if (i + 2 == history.size() || successor.getStartTime() == null
                    || !successor.getStartTime().equals(history.get(i + 2).getStartTime())) next.clear();
            next.add(successor.getActivityId());
            var node = getFlowNode(model, history.get(i).getActivityId());
            if (node == null || node.getOutgoingFlows() == null) continue;
            for (var edge : node.getOutgoingFlows().reversed()) {
                if (next.contains(edge.getTargetRef())) flows.addFirst(edge.getId());
            }
        }
        return List.copyOf(flows);
    }

    private static FlowNode getFlowNode(BpmnModel model, String activityId) {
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
