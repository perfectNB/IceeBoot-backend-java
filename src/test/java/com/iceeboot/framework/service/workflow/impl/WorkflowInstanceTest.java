package com.iceeboot.framework.service.workflow.impl;

import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.framework.dto.create.workflow.ProcessStartDTO;
import com.iceeboot.framework.entity.system.UserDO;
import com.iceeboot.framework.service.system.ISysUserService;
import org.activiti.engine.*;
import org.activiti.engine.history.*;
import org.activiti.engine.runtime.ProcessInstanceQuery;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkflowInstanceTest {
    @Test
    void archivedInstanceHasDetailsAndAnUnknownIdIsRejected() {
        RuntimeService runtime = mock(RuntimeService.class);
        HistoryService history = mock(HistoryService.class);
        ProcessInstanceQuery live = mock(ProcessInstanceQuery.class, RETURNS_SELF);
        HistoricProcessInstanceQuery archived = mock(HistoricProcessInstanceQuery.class, RETURNS_SELF);
        when(runtime.createProcessInstanceQuery()).thenReturn(live);
        when(history.createHistoricProcessInstanceQuery()).thenReturn(archived);
        var service = new WorkflowServiceImpl(runtime, null, history, null, null, null);
        assertThatThrownBy(() -> service.isProcessEnded("unknown")).hasMessageContaining("流程实例");
        HistoricProcessInstance finished = mock(HistoricProcessInstance.class);
        when(finished.getId()).thenReturn("done");
        when(finished.getEndTime()).thenReturn(new java.util.Date());
        when(archived.singleResult()).thenReturn(finished);
        assertThat(service.getInstanceDetail("done").ended()).isTrue();
        assertThat(service.getInstanceDetail("done").id()).isEqualTo("done");
    }

    @Test
    void candidateClaimsReleasesAndCompletesAnActualProcess() {
        var engine = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                .setJdbcUrl("jdbc:h2:mem:workflow_lifecycle;MODE=LEGACY;NON_KEYWORDS=VALUE")
                .setDatabaseSchemaUpdate("true")
                .setAsyncExecutorActivate(false)
                .buildProcessEngine();
        try (var identity = mockStatic(TokenUtils.class)) {
            String xml = """
                    <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                      xmlns:activiti="http://activiti.org/bpmn"
                      xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"
                      xmlns:dc="http://www.omg.org/spec/DD/20100524/DC" targetNamespace="test">
                      <process id="approval" isExecutable="true">
                        <startEvent id="start"/><sequenceFlow id="s1" sourceRef="start" targetRef="review"/>
                        <userTask id="review" name="Review" activiti:candidateUsers="alice"/>
                        <sequenceFlow id="s2" sourceRef="review" targetRef="end"/><endEvent id="end"/>
                      </process>
                      <bpmndi:BPMNDiagram id="diagram">
                        <bpmndi:BPMNPlane id="plane" bpmnElement="approval">
                          <bpmndi:BPMNShape id="review_shape" bpmnElement="review">
                            <dc:Bounds x="80" y="40" width="100" height="60"/>
                          </bpmndi:BPMNShape>
                        </bpmndi:BPMNPlane>
                      </bpmndi:BPMNDiagram>
                    </definitions>
                    """;
            engine.getRepositoryService().createDeployment().addString("approval.bpmn20.xml", xml).deploy();
            var users = mock(ISysUserService.class);
            var alice = new UserDO();
            alice.setId(7L);
            alice.setUsername("alice");
            when(users.getById(7L)).thenReturn(alice);
            identity.when(TokenUtils::getCurrentUserId).thenReturn(7L);
            identity.when(TokenUtils::getCurrentUserIdAsString).thenReturn("7");
            var service = new WorkflowServiceImpl(engine.getRuntimeService(), engine.getTaskService(),
                    engine.getHistoryService(), engine.getRepositoryService(), users,
                    new com.iceeboot.framework.service.workflow.WorkflowDiagramService(engine.getRepositoryService(),
                            engine.getRuntimeService(), engine.getHistoryService()));
            var start = new ProcessStartDTO();
            start.setProcessDefinitionKey("approval");
            String id = service.startProcess(start).getId();
            var json = new com.fasterxml.jackson.databind.ObjectMapper();
            var liveRow = json.valueToTree(service.getProcessInstances("approval", null, false).getFirst());
            assertThat(liveRow.get("key").asText()).isEqualTo("approval");
            assertThat(liveRow.has("endTime")).isFalse();
            assertThat(service.getDefinitions(null).getFirst().key()).isEqualTo("approval");
            var definition = service.getDefinitions(null).getFirst().id();
            var node = json.valueToTree(service.getDefinitionNodes(definition).getFirst());
            assertThat(node.get("id").asText()).isEqualTo("review");
            assertThat(node.get("width").asDouble()).isEqualTo(100.0);
            assertThat(node.has("status")).isFalse();
            assertThat(service.getProcessInstanceNodes(id).getFirst().status()).isEqualTo("active");
            assertThatThrownBy(() -> service.getUserTasks("someone_else")).hasMessageContaining("自己的待办");
            assertThatThrownBy(() -> service.getCandidateTasks("someone_else")).hasMessageContaining("自己的待办");
            String task = service.getMyTasks().get(0).getId();
            assertThatThrownBy(() -> service.completeTask(task, null)).isInstanceOf(RuntimeException.class);
            service.claimTask(task, null);
            service.unclaimTask(task);
            service.claimTask(task, null);
            service.completeTask(task, null);
            assertThat(service.getMyTasks()).isEmpty();
            assertThat(service.getInstanceDetail(id).startUserId()).isEqualTo("7");
            assertThat(service.isProcessEnded(id)).isTrue();
            var finishedRow = json.valueToTree(service.getProcessInstances("approval", null, true).getFirst());
            assertThat(finishedRow.hasNonNull("endTime")).isTrue();
            var event = json.valueToTree(service.getProcessInstanceHistory(id).getFirst());
            assertThat(event.get("assignee").asText()).isEqualTo("7");
            assertThat(event.get("assigneeId").asLong()).isEqualTo(7L);
            assertThat(event.has("comments")).isFalse();
        } finally {
            engine.close();
        }
    }
}
