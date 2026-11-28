package com.iceeboot.framework.service.task;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.controller.task.TaskController;
import com.iceeboot.framework.dto.update.task.TaskUpdateDTO;
import com.iceeboot.framework.vo.task.TaskVO;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import com.iceeboot.framework.mapper.task.TaskMapper;
import com.iceeboot.framework.service.task.impl.TaskServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.quartz.JobBuilder;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.StdSchedulerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

class TaskDeletionTransactionTest {
    private Scheduler scheduler;
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;
    private TaskServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        String key = UUID.randomUUID().toString();
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + key + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE t_task (id BIGINT PRIMARY KEY, name VARCHAR(40), del_flag INT DEFAULT 0,
                description VARCHAR(255), class_name VARCHAR(255), status VARCHAR(20), cron_expression VARCHAR(80),
                create_by VARCHAR(80), update_by VARCHAR(80), create_time TIMESTAMP, update_time TIMESTAMP)
                """);
        jdbc.update("INSERT INTO t_task (id,name) VALUES (1,'first-job'), (2,'second-job')");
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        var configuration = new MybatisConfiguration();
        configuration.addMapper(TaskMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(configuration);
        factory.setDataSource(source);
        var mapper = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject())).getMapper(TaskMapper.class);

        var properties = new Properties();
        properties.setProperty("org.quartz.scheduler.instanceName", "delete-" + key);
        properties.setProperty("org.quartz.threadPool.threadCount", "1");
        scheduler = spy(new StdSchedulerFactory(properties).getScheduler());
        for (String name : List.of("first-job", "second-job")) {
            scheduler.scheduleJob(JobBuilder.newJob(TaskServiceSchedulerTest.CountingJob.class).withIdentity(name).build(),
                    TriggerBuilder.newTrigger().withIdentity(name).build());
        }
        scheduler.pauseTrigger(new TriggerKey("first-job"));
        service = new TaskServiceImpl(scheduler);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @AfterEach
    void tearDown() throws SchedulerException {
        if (scheduler != null) {
            scheduler.shutdown();
        }
    }

    @Test
    void failureDeletingSecondJobRestoresBothDatabaseRowsAndThePausedTrigger() throws Exception {
        doThrow(new SchedulerException("scheduler unavailable")).when(scheduler).deleteJob(new JobKey("second-job"));
        assertThatThrownBy(() -> transaction.execute(status -> service.deleteTasks(List.of(2L, 1L))))
                .isInstanceOf(IceeBootException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM t_task WHERE del_flag=0", Integer.class)).isEqualTo(2);
        assertThat(scheduler.checkExists(new JobKey("first-job"))).isTrue();
        assertThat(scheduler.getTriggerState(new TriggerKey("first-job"))).isEqualTo(Trigger.TriggerState.PAUSED);
        assertThat(scheduler.checkExists(new JobKey("second-job"))).isTrue();
    }

    @Test
    void partialHttpUpdateRetainsAuditAndSchedulingFields() throws Exception {
        jdbc.update("UPDATE t_task SET create_by=?, class_name=?, cron_expression=?, status=? WHERE id=1",
                "original-author", TaskServiceSchedulerTest.CountingJob.class.getName(), "0 0 3 * * ?", "active");
        var json = Jackson2ObjectMapperBuilder.json().build();
        var change = json.readValue("""
                {"description":"new description","id":2,"delFlag":1,"createBy":"ignored"}
                """, TaskUpdateDTO.class);
        TaskVO response = transaction.execute(status -> new TaskController(service).updateTask(1L, change).getResult());
        assertThat(response).isNotNull();
        assertThat(response.getId()).isEqualTo(1L);
        assertThat(response.getName()).isEqualTo("first-job");
        assertThat(response.getDescription()).isEqualTo("new description");
        assertThat(response.getCreateBy()).isEqualTo("original-author");
        assertThat(response.getDelFlag()).isZero();
        assertThat(response.getCronExpression()).isEqualTo("0 0 3 * * ?");
    }

    @Test
    void successfulCommitAndLaterRollbackUseTheSameDeletePath() throws Exception {
        transaction.executeWithoutResult(status -> {
            service.deleteTask(1L);
            status.setRollbackOnly();
        });
        assertThat(scheduler.checkExists(new JobKey("first-job"))).isTrue();
        Boolean deleted = transaction.execute(status -> service.deleteTasks(List.of(1L, 1L, 2L)));
        assertThat(deleted).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM t_task WHERE del_flag=0", Integer.class)).isZero();
        assertThat(scheduler.checkExists(new JobKey("first-job"))).isFalse();
        assertThat(scheduler.checkExists(new JobKey("second-job"))).isFalse();
    }
}
