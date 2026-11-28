package com.iceeboot.config.log;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import com.iceeboot.framework.appender.DatabaseLogAppender;
import com.iceeboot.framework.service.log.LogService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class LogAppenderConfig {
    private final LogService logService;
    private final LogConfig logConfig;
    private DatabaseLogAppender appender;
    private Logger root;

    @EventListener(ApplicationReadyEvent.class)
    public void initLogAppender() {
        if (!logConfig.isEnabled() || appender != null) return;
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        appender = new DatabaseLogAppender(logService, logConfig);
        appender.setContext(context);
        appender.setName("DATABASE");
        appender.start();
        root.addAppender(appender);
    }

    @PreDestroy
    public void destroy() {
        if (appender != null) {
            root.detachAppender(appender);
            appender.stop();
        }
    }
}
