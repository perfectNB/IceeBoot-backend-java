package com.iceeboot.framework.service;

import com.iceeboot.config.cache.RedisConfig;
import com.iceeboot.framework.query.redis.RedisQuery;
import com.iceeboot.framework.service.database.AgentSchemaMigrationService;
import com.iceeboot.framework.service.redis.impl.RedisServiceImpl;
import com.iceeboot.framework.service.system.impl.AuthCacheServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

/** 仅由 scripts/verify-storage.sh 创建的临时数据库运行。 */
@EnabledIfEnvironmentVariable(named = "ICEE_STORAGE_TEST", matches = "isolated")
class StorageIntegrationTest {
    @Test
    void mysqlMigrationResumesAfterDdl() throws Exception {
        var source = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + System.getenv("ICEE_MYSQL_PORT")
                + "/icee_test?allowPublicKeyRetrieval=true&useSSL=false", "icee_test", System.getenv("MYSQL_PASSWORD"));
        var migrations = new AgentSchemaMigrationService(source);
        migrations.migrateSchema();
        var db = new JdbcTemplate(source);
        db.update("""
                INSERT INTO t_agent_run(id,root_run_id,agent_id,agent_code,version,user_id,status,input_text,output_text,
                    input_tokens,output_tokens,cached_tokens)
                VALUES ('first','first',1,'demo',1,'1','SUCCEEDED','','',12,7,NULL)
                """);
        db.update("DELETE FROM t_agent_schema_history WHERE version IN (53,54)");
        migrations.migrateSchema();
        db.update("DELETE FROM t_agent_schema_history WHERE version=54");
        migrations.migrateSchema();
        migrations.migrateSchema();
        db.update("INSERT INTO t_agent_definition(code,name,prompt,model_config_id,max_rounds,output_format) VALUES('demo','Demo','test',1,3,'TEXT')");
        var config = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setMapperLocations(new org.springframework.core.io.ClassPathResource("mapper/agent/AgentRunMapper.xml"),
                new org.springframework.core.io.ClassPathResource("mapper/agent/AgentDefinitionMapper.xml"));
        var session = new org.mybatis.spring.SqlSessionTemplate(factory.getObject());
        var runs = session.getMapper(com.iceeboot.framework.mapper.agent.AgentRunMapper.class);
        var agents = session.getMapper(com.iceeboot.framework.mapper.agent.AgentDefinitionMapper.class);
        var ids = agents.selectDirectoryIds("demo", false, 0, 20);
        assertThat(ids).containsExactly(1L);
        assertThat(agents.selectWithStats(ids).getFirst().getTotalCachedTokens()).isNull();
        db.update("""
                INSERT INTO t_agent_run(id,root_run_id,agent_id,agent_code,version,user_id,status,input_text,output_text)
                VALUES ('second','second',1,'demo',1,'1','RUNNING','','')
                """);
        // 模拟旧库升级后，两张表的主键具有不同排序规则。
        db.execute("ALTER TABLE t_agent_run MODIFY id VARCHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL");
        db.execute("ALTER TABLE t_agent_job MODIFY run_id VARCHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL");
        assertThat(runs.cancellationRequested("second")).isFalse();
        db.update("""
                INSERT INTO t_agent_job(run_id,user_id,agent_code,request_id,fingerprint,session_id,status)
                VALUES ('second','1','demo','req','fingerprint','session','RUNNING')
                """);
        assertThat(runs.cancellationRequested("second")).isFalse();
        db.update("UPDATE t_agent_job SET cancel_requested=1 WHERE run_id='second'");
        assertThat(runs.cancellationRequested("second")).isTrue();
        assertThat(runs.cancellationRequested("first")).isFalse();
        db.update("UPDATE t_agent_job SET cancel_requested=0, status='FAILED' WHERE run_id='second'");
        assertThat(runs.cancellationRequested("second")).isTrue();
        db.update("UPDATE t_agent_run SET cancel_requested=1 WHERE id='first'");
        assertThat(runs.cancellationRequested("first")).isTrue();
        runs.countRun("second");
        runs.addUsage("second", 5, 6, 0L, true);
        runs.countUsage("second", 5, 6, 0L);
        var totals = agents.selectWithStats(ids).getFirst();
        assertThat(totals.getCallCount()).isEqualTo(2);
        assertThat(totals.getTotalInputTokens()).isEqualTo(17);
        assertThat(totals.getTotalOutputTokens()).isEqualTo(13);
        assertThat(totals.getTotalCachedTokens()).isZero();
        assertThat(db.queryForObject("SELECT draft_revision FROM t_agent_definition WHERE code='demo'", Long.class)).isOne();
    }

    @Test
    void redisScansTypedKeysAndClearsOnlyAuthorizationNamespaces() {
        var factory = new LettuceConnectionFactory("127.0.0.1", Integer.parseInt(System.getenv("ICEE_REDIS_PORT")));
        factory.afterPropertiesSet();
        try {
            var template = new RedisConfig().redisTemplate(factory);
            var service = new RedisServiceImpl(template);
            var values = template.opsForValue();
            values.set("demo[*]", "测试");
            values.set("large", "a".repeat(20000));
            template.opsForList().rightPushAll("list[*]", java.util.Collections.nCopies(110, "sample"));
            var query = new RedisQuery();
            query.setKey("[*]");
            query.setType("string");
            var result = service.getRedisKeys(query);
            assertThat(result.getTotal()).isOne();
            assertThat(result.getRecords().getFirst().getValue()).isEqualTo("测试");
            assertThat(result.getRecords().getFirst().getTtl()).isEqualTo(-1);
            query.setPageNum(Integer.MAX_VALUE);
            assertThat(service.getRedisKeys(query).getRecords()).isEmpty();
            assertThat(service.getRedisKeyDetail("large").isTruncated()).isTrue();
            assertThat(service.getRedisKeyDetail("list[*]").isTruncated()).isTrue();
            values.set("auth:user:other:1", "keep");
            for (int i = 0; i < 520; i++) values.set("auth:user:roles:" + i, "roles");
            new AuthCacheServiceImpl(template, null, null, null, null, null, null).clearAllCache();
            assertThat(values.get("auth:user:other:1")).isEqualTo("keep");
            query.setPageNum(1);
            query.setKey("auth:user:roles:");
            assertThat(service.getRedisKeys(query).getTotal()).isZero();
        } finally {
            factory.destroy();
        }
    }
}
