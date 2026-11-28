package com.iceeboot.framework.appender;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import com.iceeboot.config.log.LogConfig;
import com.iceeboot.framework.entity.log.LogDO;
import com.iceeboot.framework.service.log.LogService;
import io.swagger.v3.oas.annotations.Operation;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DatabaseLogAppenderTest {
    @Operation(summary = "查询任务")
    public void handler() {}

    @Test
    void capturesRequestPathSummaryAndThreadBeforeDispatch() throws Exception {
        var service = mock(LogService.class);
        var appender = new DatabaseLogAppender(service, new LogConfig());
        var context = new LoggerContext();
        appender.setContext(context);
        var request = new MockHttpServletRequest("GET", "/v1/tasks");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE,
                new HandlerMethod(this, getClass().getMethod("handler")));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            appender.start();
            appender.doAppend(new LoggingEvent(getClass().getName(), context.getLogger("example.service"),
                    Level.INFO, "loaded", null, null));
        } finally {
            RequestContextHolder.resetRequestAttributes();
            appender.stop();
        }
        var row = ArgumentCaptor.forClass(LogDO.class);
        verify(service).saveLog(row.capture());
        assertThat(row.getValue().getPath()).isEqualTo("/v1/tasks");
        assertThat(row.getValue().getSummary()).isEqualTo("查询任务");
        assertThat(row.getValue().getThread()).isEqualTo(Thread.currentThread().getName());
    }
}
