package com.iflytek.astron.console.hub.service.personalagent;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.astron.console.commons.config.JwtClaimsFilter;
import com.iflytek.astron.console.commons.entity.bot.ChatBotBase;
import com.iflytek.astron.console.commons.event.BotDeletedEvent;
import com.iflytek.astron.console.commons.exception.BusinessException;
import com.iflytek.astron.console.hub.config.GlobalExceptionHandler;
import com.iflytek.astron.console.hub.controller.personalagent.PersonalAgentController;
import com.iflytek.astron.console.hub.dto.personalagent.CreatePersonalAgentEvolutionProposalRequest;
import com.iflytek.astron.console.hub.dto.personalagent.SavePersonalAgentProfileRequest;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentProfile;
import com.iflytek.astron.console.hub.listener.PersonalAgentBotDeletedListener;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentDecisionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentEvolutionProposalMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentOutcomeMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentPolicyVersionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentProfileMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentWorkItemMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.annotation.MapperScan;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(PersonalAgentBoundaryIntegrationTest.Config.class)
@EnabledIfSystemProperty(named = "personal.agent.test.jdbcUrl", matches = ".+")
class PersonalAgentBoundaryIntegrationTest {
    private static final int BOT_ID = 7;

    @Autowired private PersonalAgentController controller;
    @Autowired private PersonalAgentAuthorizationService authorization;
    @Autowired private PersonalAgentService personalAgentService;
    @Autowired private PersonalAgentEvolutionService evolutionService;
    @Autowired private PersonalAgentProfileMapper profileMapper;
    @Autowired private PersonalAgentWorkItemMapper workItemMapper;
    @Autowired private PersonalAgentDecisionMapper decisionMapper;
    @Autowired private PersonalAgentOutcomeMapper outcomeMapper;
    @Autowired private PersonalAgentPolicyVersionMapper policyMapper;
    @Autowired private PersonalAgentEvolutionProposalMapper proposalMapper;
    @Autowired private DeleteEventProbe deleteEventProbe;

    private MockMvc mvc;

    @BeforeAll
    static void migrate() throws Exception {
        URI migration = PersonalAgentBoundaryIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.65.1__add_personal_agent.sql")
                .toURI();
        Path directory = Files.createTempDirectory("personal-agent-migration-");
        Files.copy(Path.of(migration), directory.resolve("V1.65.1__add_personal_agent.sql"));
        Flyway.configure()
                .dataSource(jdbcUrl(), username(), password())
                .locations("filesystem:" + directory.toAbsolutePath())
                .cleanDisabled(true)
                .load()
                .migrate();
    }

    @BeforeEach
    void setUp() {
        outcomeMapper.delete(null);
        decisionMapper.delete(null);
        workItemMapper.delete(null);
        proposalMapper.delete(null);
        policyMapper.delete(null);
        profileMapper.delete(null);
        ChatBotBase enabled = new ChatBotBase();
        enabled.setId(BOT_ID);
        enabled.setUid("u1");
        enabled.setBuiltinTools("[\"personal_agent\"]");
        when(authorization.requireEnabledBot(anyString(), anyInt())).thenReturn(enabled);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilter((request, response, chain) -> {
                    HttpServletRequest httpRequest = (HttpServletRequest) request;
                    request.setAttribute(JwtClaimsFilter.USER_ID_ATTRIBUTE, httpRequest.getHeader("X-Test-Uid"));
                    chain.doFilter(request, response);
                })
                .build();
    }

    @Test
    void authenticatedHttpUidScopesRealMapperData() throws Exception {
        String body = """
                {"botId":7,"revision":0,"preferredName":"Alice","timezone":"Asia/Shanghai"}
                """;
        mvc.perform(put("/personal-agent/profile")
                        .header("X-Test-Uid", "u1")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(1));

        mvc.perform(get("/personal-agent/overview")
                        .header("X-Test-Uid", "u1")
                        .param("botId", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profile.preferredName").value("Alice"));
        mvc.perform(get("/personal-agent/overview")
                        .header("X-Test-Uid", "u2")
                        .param("botId", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profile").doesNotExist());
    }

    @Test
    void concurrentProfileWritersCannotBothCommitSameRevision() throws Exception {
        personalAgentService.saveProfile("u1", profileRequest(0, "initial"));
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Throwable> first = saveProfileAfter(start, "first");
            Callable<Throwable> second = saveProfileAfter(start, "second");
            Future<Throwable> a = executor.submit(first);
            Future<Throwable> b = executor.submit(second);
            start.countDown();
            failures = java.util.Arrays.asList(a.get(), b.get());
        }

        assertEquals(1, failures.stream().filter(error -> error == null).count());
        assertEquals(1, failures.stream().filter(BusinessException.class::isInstance).count());
        assertEquals(2, profileMapper.selectOne(new LambdaQueryWrapper<PersonalAgentProfile>()
                .eq(PersonalAgentProfile::getUid, "u1")
                .eq(PersonalAgentProfile::getBotId, BOT_ID)).getRevision());
    }

    @Test
    void concurrentApprovalsProduceExactlyOneActiveNextVersion() throws Exception {
        CreatePersonalAgentEvolutionProposalRequest request = new CreatePersonalAgentEvolutionProposalRequest();
        request.setBotId(BOT_ID);
        request.setCandidatePolicyJson("{\"answerStyle\":\"evidence-first\"}");
        request.setRationale("observed outcomes");
        long proposalId = evolutionService.propose("u1", request, "USER").getId();
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<Throwable> approveA = approveAfter(start, proposalId, "review A");
            Callable<Throwable> approveB = approveAfter(start, proposalId, "review B");
            Future<Throwable> a = executor.submit(approveA);
            Future<Throwable> b = executor.submit(approveB);
            start.countDown();
            failures = java.util.Arrays.asList(a.get(), b.get());
        }

        assertEquals(1, failures.stream().filter(error -> error == null).count());
        assertEquals(1, failures.stream().filter(BusinessException.class::isInstance).count());
        assertEquals(1L, policyMapper.selectCount(new LambdaQueryWrapper<>()));
    }

    @Test
    void deletionListenerJoinsTransactionAndRollsBackOnFailure() {
        personalAgentService.saveProfile("u1", profileRequest(0, "keep-on-rollback"));

        assertThrows(IllegalStateException.class, () -> deleteEventProbe.publish("u1", BOT_ID, true));
        assertEquals(1L, profileMapper.selectCount(new LambdaQueryWrapper<>()));

        deleteEventProbe.publish("u1", BOT_ID, false);
        assertEquals(0L, profileMapper.selectCount(new LambdaQueryWrapper<>()));
    }

    private Callable<Throwable> saveProfileAfter(CountDownLatch start, String name) {
        return () -> {
            start.await();
            try {
                personalAgentService.saveProfile("u1", profileRequest(1, name));
                return null;
            } catch (Throwable error) {
                return error;
            }
        };
    }

    private Callable<Throwable> approveAfter(CountDownLatch start, long proposalId, String comment) {
        return () -> {
            start.await();
            try {
                evolutionService.approve("u1", BOT_ID, proposalId, comment);
                return null;
            } catch (Throwable error) {
                return error;
            }
        };
    }

    private SavePersonalAgentProfileRequest profileRequest(int revision, String name) {
        SavePersonalAgentProfileRequest request = new SavePersonalAgentProfileRequest();
        request.setBotId(BOT_ID);
        request.setRevision(revision);
        request.setPreferredName(name);
        return request;
    }

    private static String jdbcUrl() {
        return System.getProperty("personal.agent.test.jdbcUrl");
    }

    private static String username() {
        return System.getProperty("personal.agent.test.username", "root");
    }

    private static String password() {
        return System.getProperty("personal.agent.test.password", "");
    }

    @Configuration
    @EnableTransactionManagement
    @MapperScan("com.iflytek.astron.console.hub.mapper.personalagent")
    static class Config {
        @Bean
        DataSource dataSource() {
            DriverManagerDataSource dataSource = new DriverManagerDataSource();
            dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
            dataSource.setUrl(jdbcUrl());
            dataSource.setUsername(username());
            dataSource.setPassword(password());
            return dataSource;
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource dataSource) throws Exception {
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            MybatisConfiguration configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(configuration);
            return factory.getObject();
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        PersonalAgentAuthorizationService authorizationService() {
            return mock(PersonalAgentAuthorizationService.class);
        }

        @Bean
        PersonalAgentService personalAgentService(
                PersonalAgentAuthorizationService authorization,
                PersonalAgentProfileMapper profile,
                PersonalAgentWorkItemMapper work,
                PersonalAgentDecisionMapper decision,
                PersonalAgentOutcomeMapper outcome,
                PersonalAgentPolicyVersionMapper policy,
                PersonalAgentEvolutionProposalMapper proposal) {
            return new PersonalAgentService(authorization, profile, work, decision, outcome, policy, proposal);
        }

        @Bean
        PersonalAgentEvolutionService evolutionService(
                PersonalAgentAuthorizationService authorization,
                PersonalAgentEvolutionProposalMapper proposal,
                PersonalAgentPolicyVersionMapper policy) {
            return new PersonalAgentEvolutionService(authorization, proposal, policy);
        }

        @Bean
        PersonalAgentDataLifecycleService dataLifecycleService(
                PersonalAgentProfileMapper profile,
                PersonalAgentWorkItemMapper work,
                PersonalAgentDecisionMapper decision,
                PersonalAgentOutcomeMapper outcome,
                PersonalAgentPolicyVersionMapper policy,
                PersonalAgentEvolutionProposalMapper proposal) {
            return new PersonalAgentDataLifecycleService(profile, work, decision, outcome, policy, proposal);
        }

        @Bean
        PersonalAgentBotDeletedListener botDeletedListener(PersonalAgentDataLifecycleService lifecycle) {
            return new PersonalAgentBotDeletedListener(lifecycle);
        }

        @Bean
        PersonalAgentController controller(
                PersonalAgentAuthorizationService authorization,
                PersonalAgentService service,
                PersonalAgentEvolutionService evolution,
                PersonalAgentDataLifecycleService lifecycle) {
            return new PersonalAgentController(authorization, service, evolution, lifecycle);
        }

        @Bean
        DeleteEventProbe deleteEventProbe(ApplicationEventPublisher publisher) {
            return new DeleteEventProbe(publisher);
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }

    static class DeleteEventProbe {
        private final ApplicationEventPublisher publisher;

        DeleteEventProbe(ApplicationEventPublisher publisher) {
            this.publisher = publisher;
        }

        @Transactional(rollbackFor = Exception.class)
        public void publish(String uid, Integer botId, boolean fail) {
            publisher.publishEvent(new BotDeletedEvent(this, uid, botId));
            if (fail) {
                throw new IllegalStateException("rollback probe");
            }
        }
    }
}
