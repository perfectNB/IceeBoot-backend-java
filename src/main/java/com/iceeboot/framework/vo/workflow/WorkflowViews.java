package com.iceeboot.framework.vo.workflow;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.activiti.engine.repository.Deployment;
import org.activiti.engine.repository.ProcessDefinition;
import java.util.Date;
import java.util.List;

/** 普通流程管理接口的响应结构。定义节点没有运行状态，运行中实例没有结束时间。 */
public final class WorkflowViews {
    private WorkflowViews() {}

    public record Definition(String id, String key, String name, int version, String category,
                             String deploymentId, String resourceName, String diagramResourceName, String tenantId) {
        public static Definition from(ProcessDefinition definition) {
            return new Definition(definition.getId(), definition.getKey(), definition.getName(), definition.getVersion(),
                    definition.getCategory(), definition.getDeploymentId(), definition.getResourceName(),
                    definition.getDiagramResourceName(), definition.getTenantId());
        }
    }

    public record DeploymentResult(String id, String name, String category, String tenantId, Date deploymentTime) {
        public static DeploymentResult from(Deployment deployment) {
            return new DeploymentResult(deployment.getId(), deployment.getName(), deployment.getCategory(),
                    deployment.getTenantId(), deployment.getDeploymentTime());
        }
    }

    public record Diagram(String contentType, String data) {}

    public record Node(String id, String name, String type, double x, double y, double width, double height,
                       @JsonInclude(JsonInclude.Include.NON_NULL) String status) {}

    public record InstanceRow(String id, String processDefinitionId, String key, String name, String businessKey,
                              Date startTime, @JsonInclude(JsonInclude.Include.NON_NULL) Date endTime, String status) {}

    public record HistoryRow(String id, String name, String assignee, Date startTime, Date endTime, String status,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Long assigneeId,
                             @JsonInclude(JsonInclude.Include.NON_NULL) String assigneeName,
                             @JsonInclude(JsonInclude.Include.NON_NULL) List<String> roleCodes,
                             @JsonInclude(JsonInclude.Include.NON_NULL) List<HistoryComment> comments) {}

    public record HistoryComment(String userId, Date time, String message,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) String userName,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) List<String> roleCodes) {}
}
