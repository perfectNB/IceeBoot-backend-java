package com.iceeboot.framework.appender;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.iceeboot.config.log.LogConfig;
import com.iceeboot.framework.entity.log.LogDO;
import com.iceeboot.framework.service.log.LogService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 在日志来源线程采集请求上下文，再由后台线程写库。 */
@RequiredArgsConstructor
public class DatabaseLogAppender extends AppenderBase<ILoggingEvent> {
    private static final List<String> EXCLUDED_LOGGERS = List.of(
            "org.springframework", "org.apache", "com.baomidou.mybatisplus", "org.mybatis",
            "com.zaxxer.hikari", "org.hibernate", "ch.qos.logback", "com.iceeboot.framework.appender",
            "com.iceeboot.framework.mapper", "root");

    private final LogService logService;
    private final LogConfig config;
    private final ExecutorService executor = Executors.newFixedThreadPool(5, task -> {
        Thread thread = new Thread(task, "DatabaseLogAppender-Worker");
        thread.setDaemon(true);
        return thread;
    });

    @Override
    protected void append(ILoggingEvent event) {
        if (!config.isEnabled() || !event.getLevel().isGreaterOrEqual(Level.toLevel(config.getLevel(), Level.INFO))) {
            return;
        }
        String logger = event.getLoggerName();
        if (EXCLUDED_LOGGERS.stream().anyMatch(logger::startsWith)) return;

        LogDO row = new LogDO();
        row.setLevel(event.getLevel().toString());
        row.setMessage(event.getFormattedMessage());
        row.setClassName(logger);
        row.setThread(event.getThreadName());
        row.setTimestamp(LocalDateTime.ofInstant(Instant.ofEpochMilli(event.getTimeStamp()), ZoneId.systemDefault()));
        row.setModule(getModuleName(logger));
        if (event.getThrowableProxy() != null) row.setStackTrace(event.getThrowableProxy().getMessage());
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            row.setPath(request.getRequestURI());
            if (request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod handler) {
                Operation operation = handler.getMethodAnnotation(Operation.class);
                if (operation != null) row.setSummary(operation.summary());
            }
        }
        executor.execute(() -> {
            try {
                logService.saveLog(row);
            } catch (RuntimeException failure) {
                addError("保存数据库日志失败", failure);
            }
        });
    }

    private String getModuleName(String logger) {
        String name = logger.toLowerCase(java.util.Locale.ROOT);
        if (name.contains("system")) return "系统管理";
        if (name.contains("redis")) return "Redis管理";
        if (name.contains("log")) return "日志管理";
        if (name.contains("dashboard")) return "仪表盘";
        if (name.contains("task")) return "任务管理";
        if (name.contains("workflow")) return "工作流";
        if (name.contains("ai")) return "AI模块";
        return "其他";
    }

    @Override
    public void stop() {
        super.stop();
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) executor.shutdownNow();
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
