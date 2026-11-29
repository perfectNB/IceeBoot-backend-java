package com.iceeboot.framework.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.entity.system.UserDO;
import com.iceeboot.framework.enums.agent.MemoryScope;
import com.iceeboot.framework.mapper.system.SysUserMapper;
import com.iceeboot.framework.query.agent.MemoryUserQuery;
import com.iceeboot.framework.service.agent.memory.*;
import com.iceeboot.framework.service.system.IAuthCacheService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import com.iceeboot.framework.model.agent.memory.MemoryData.FieldType;
import com.iceeboot.framework.vo.agent.MemoryView;
import java.util.*;

class MemoryUserProfileServiceTest {
    SysUserMapper users = mock(SysUserMapper.class);
    IAuthCacheService auth = mock(IAuthCacheService.class);
    MemoryProfileService profiles = mock(MemoryProfileService.class);
    MemoryChangeService changes = mock(MemoryChangeService.class);
    MemoryUserProfileService service = new MemoryUserProfileService(users, auth, profiles, changes);

    @BeforeEach
    void setup() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "memory-users-test"), UserDO.class);
        when(users.selectCount(any())).thenReturn(1L);
    }

    @Test void ordinaryPersonalPermissionsDoNotGrantCrossUserReadOrWrite() {
        when(auth.hasUserPermissions(eq(7L), anyList(), eq(true))).thenReturn(false);
        assertThatThrownBy(() -> service.profile(7, 8)).isInstanceOf(IceeBootException.class).hasMessage(ResponseMessage.Agent.PERMISSION_DENIED);
        assertThatThrownBy(() -> service.edit(7, 8, "city", "上海", 0)).isInstanceOf(IceeBootException.class);
        verifyNoInteractions(profiles, changes);
        verify(users, never()).selectCount(any());
    }

    @Test void everyManagementActionChecksItsOwnPermissionAndKeepsOwnerSeparateFromActor() {
        when(auth.hasUserPermissions(eq(1L), anyList(), eq(true))).thenReturn(true);
        service.profile(1, 7);
        service.edit(1, 7, "city", "上海", 2);
        service.forget(1, 7, "city", 2);
        service.pending(1, 7);
        service.review(1, 7, 88, true);
        verify(profiles).view(MemoryScope.USER, 0, "7");
        verify(profiles).editUser("7", "1", "city", "上海", 2);
        verify(profiles).editUser("7", "1", "city", null, 2);
        verify(changes).pending(MemoryScope.USER, 0, "7");
        verify(changes).reviewUser("7", "1", 88, true);
        for (String action : List.of("read", "edit", "forget", "review-read", "review"))
            verify(auth).hasUserPermissions(1L, List.of("ai:memory:user-" + action + ":api"), true);
    }

    @Test void agentLookupChecksItsOwnPermissionAndOnlyReturnsSavedFieldsForThatOwner() {
        when(auth.hasUserPermissions(1L, List.of("ai:memory:user-agent-read:api"), true)).thenReturn(true);
        assertThatThrownBy(() -> service.agentProfile(7, 12, 8)).hasMessage(ResponseMessage.Agent.PERMISSION_DENIED);
        assertThatThrownBy(() -> service.agentProfile(1, 12, 8)).hasMessage(ResponseMessage.Agent.MEMORY_USER_NOT_FOUND);
        verifyNoInteractions(profiles);
        when(users.exists(any())).thenReturn(true);
        var text = FieldType.TEXT;
        when(profiles.view(MemoryScope.AGENT_USER, 12, "8")).thenReturn(new MemoryView.Profile(
                4, Map.of("name", "Test", "old", "hidden", "removed", "hidden"), Map.of("name", text, "old", text), Set.of("old")));
        assertThat(service.agentProfile(1, 12, 8).values()).containsExactly(Map.entry("name", "Test"));
    }

    @Test void agentMembershipIsFilteredInSqlBeforeCountingOrDecrypting() throws Exception {
        var ds = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE t_user(id BIGINT PRIMARY KEY, username VARCHAR, nickname VARCHAR, status VARCHAR, del_flag INT)");
        jdbc.execute("CREATE TABLE t_agent_definition(id BIGINT PRIMARY KEY, del_flag INT)");
        jdbc.execute("CREATE TABLE t_agent_memory_profile(agent_id BIGINT, user_id VARCHAR, scope VARCHAR, status VARCHAR)");
        jdbc.update("INSERT INTO t_user VALUES(11,'first','member','active',0),(22,'second','member','active',0),(33,'third','other','active',0)");
        jdbc.update("INSERT INTO t_agent_definition VALUES(3,0),(4,0),(5,1)");
        jdbc.update("INSERT INTO t_agent_memory_profile VALUES(3,'11','AGENT_USER','ACTIVE'),(3,'22','AGENT_USER','ACTIVE'),"
                + "(4,'33','AGENT_USER','ACTIVE'),(5,'11','AGENT_USER','ACTIVE'),(3,'33','AGENT_USER','DISABLED')");
        jdbc.execute("CREATE UNIQUE INDEX uk_memory_profile ON t_agent_memory_profile(scope,agent_id,user_id)");
        jdbc.update("INSERT INTO t_user SELECT X, CONCAT('account',X), 'bulk', 'active', 0 FROM SYSTEM_RANGE(101,20101)");
        jdbc.update("INSERT INTO t_agent_memory_profile SELECT 8, CAST(X AS VARCHAR), 'AGENT_USER', 'ACTIVE' FROM SYSTEM_RANGE(101,20101)");
        jdbc.update("INSERT INTO t_agent_definition VALUES(8,0)");
        var cfg = new MybatisConfiguration();
        var pagination = new MybatisPlusInterceptor();
        pagination.addInnerInterceptor(new PaginationInnerInterceptor(
                DbType.H2));
        cfg.addInterceptor(pagination);
        cfg.addMapper(SysUserMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(cfg);
        var mapper = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject())).getMapper(SysUserMapper.class);
        var lookup = new MemoryUserProfileService(mapper, auth, profiles, changes);
        when(auth.hasUserPermissions(eq(1L), anyList(), eq(true))).thenReturn(true);
        var query = new MemoryUserQuery();
        query.setPageNum(2);
        query.setPageSize(1);
        query.setKeyword("member");
        var page = lookup.agentUsers(1, 3, query);
        assertThat(page.getTotal()).isEqualTo(2);
        assertThat(page.getRecords()).extracting(row -> row.userId()).containsExactly("22");
        assertThat(lookup.agentUsers(1, 5, query).getTotal()).isZero();
        assertThatThrownBy(() -> lookup.agentProfile(1, 3, 33)).hasMessage(ResponseMessage.Agent.MEMORY_USER_NOT_FOUND);
        assertThatThrownBy(() -> lookup.agentProfile(1, 4, 11)).hasMessage(ResponseMessage.Agent.MEMORY_USER_NOT_FOUND);
        query.setKeyword("");
        query.setPageNum(1001);
        query.setPageSize(20);
        var lastPage = lookup.agentUsers(1, 8, query);
        assertThat(lastPage.getTotal()).isEqualTo(20001);
        assertThat(lastPage.getRecords()).extracting(MemoryView.User::userId).containsExactly("20101");
        query.setPageNum(1);
        query.setUserId(20101L);
        assertThat(lookup.agentUsers(1, 8, query).getRecords()).extracting(MemoryView.User::userId).containsExactly("20101");
        assertThat(lookup.agentUsers(1, 3, query).getRecords()).isEmpty();
        verifyNoInteractions(profiles);
    }

    @Test void deletedOrMissingUserCannotBeReadOrChanged() {
        when(auth.hasUserPermissions(eq(1L), anyList(), eq(true))).thenReturn(true);
        when(users.selectCount(any())).thenReturn(0L);
        assertThatThrownBy(() -> service.profile(1, 7)).hasMessage(ResponseMessage.Agent.MEMORY_USER_NOT_FOUND);
        assertThatThrownBy(() -> service.forget(1, 7, "city", 0)).hasMessage(ResponseMessage.Agent.MEMORY_USER_NOT_FOUND);
        verifyNoInteractions(profiles);
    }

    @Test void usersListIsPaginatedAndReturnsOnlyIdentitySummary() throws Exception {
        when(auth.hasUserPermissions(eq(1L), anyList(), eq(true))).thenReturn(true);
        UserDO user = new UserDO(); user.setId(9007199254740993L); user.setUsername("seven"); user.setNickname("测试用户"); user.setStatus("active");
        user.setPassword("not-for-response"); user.setEmail("private@example.invalid");
        var result = new Page<UserDO>(2, 20, 21); result.setRecords(List.of(user));
        when(users.selectPage(any(), any())).thenReturn(result);
        var query = new MemoryUserQuery(); query.setPageNum(2); query.setPageSize(20); query.setKeyword("测试");
        var response = service.users(1, query);
        assertThat(response.getTotal()).isEqualTo(21);
        assertThat(response.getRecords()).singleElement().satisfies(row -> assertThat(row.userId()).isEqualTo("9007199254740993"));
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(response);
        assertThat(json).doesNotContain("not-for-response", "private@example.invalid", "password", "email");
        query.setPageSize(101);
        assertThatThrownBy(() -> service.users(1, query)).hasMessage(ResponseMessage.Agent.REQUEST_INVALID);
    }
}
