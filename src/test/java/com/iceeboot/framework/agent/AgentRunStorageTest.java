package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.mapper.agent.AgentRunMapper;
import com.iceeboot.framework.service.agent.impl.AgentRunStorageServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentRunStorageTest {
    @Test
    void cancellationCheckStopsOnStorageErrorWithoutExposingSql() {
        var runs = mock(AgentRunMapper.class);
        var error = new DataAccessResourceFailureException("SQL details");
        when(runs.cancellationRequested("run")).thenThrow(error);
        var service = new AgentRunStorageServiceImpl(runs, null, null, null);

        assertThatThrownBy(() -> service.cancellationRequested("run"))
                .isInstanceOf(IceeBootException.class)
                .hasMessage(ResponseMessage.Agent.RUN_STATE_READ_FAILED)
                .hasCause(error);
    }
}
