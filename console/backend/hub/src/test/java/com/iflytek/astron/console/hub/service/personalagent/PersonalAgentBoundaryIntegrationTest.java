package com.iflytek.astron.console.hub.service.personalagent;

import com.alibaba.fastjson2.JSONObject;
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
import com.iflytek.astron.console.hub.dto.personalagent.RecordPersonalAgentDecisionRequest;
import com.iflytek.astron.console.hub.dto.personalagent.RecordPersonalAgentOutcomeRequest;
import com.iflytek.astron.console.hub.dto.personalagent.SavePersonalAgentProfileRequest;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentCandidate;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDeliberation;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentModelScore;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentProfile;
import com.iflytek.astron.console.hub.listener.PersonalAgentBotDeletedListener;
import com.iflytek.astron.console.hub.listener.PersonalAgentOutcomeListener;
import com.iflytek.astron.console.hub.service.chat.springai.ChatToolContext;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentCandidateMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentDecisionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentDeliberationMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentEvolutionProposalMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentModelScoreMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentOutcomeMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentPolicyVersionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentProfileMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentVerificationMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentWorkItemMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.math.BigDecimal;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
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

    @Autowired
    private PersonalAgentController controller;
    @Autowired
    private PersonalAgentAuthorizationService authorization;
    @Autowired
    private PersonalAgentService personalAgentService;
    @Autowired
    private PersonalAgentEvolutionService evolutionService;
    @Autowired
    private PersonalAgentCollaborationService collaborationService;
    @Autowired
    private PersonalAgentDecisionOrchestrationService decisionOrchestrationService;
    @Autowired
    private PersonalAgentToolFactory personalAgentToolFactory;
    @Autowired
    private PersonalAgentProfileMapper profileMapper;
    @Autowired
    private PersonalAgentWorkItemMapper workItemMapper;
    @Autowired
    private PersonalAgentDecisionMapper decisionMapper;
    @Autowired
    private PersonalAgentOutcomeMapper outcomeMapper;
    @Autowired
    private PersonalAgentPolicyVersionMapper policyMapper;
    @Autowired
    private PersonalAgentEvolutionProposalMapper proposalMapper;
    @Autowired
    private PersonalAgentDeliberationMapper deliberationMapper;
    @Autowired
    private PersonalAgentCandidateMapper candidateMapper;
    @Autowired
    private PersonalAgentVerificationMapper verificationMapper;
    @Autowired
    private PersonalAgentModelScoreMapper modelScoreMapper;
    @Autowired
    private DeleteEventProbe deleteEventProbe;

    private MockMvc mvc;

    @BeforeAll
    static void migrate() throws Exception {
        URI migration = PersonalAgentBoundaryIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.65.1__add_personal_agent.sql")
                .toURI();
        Path directory = Files.createTempDirectory("personal-agent-migration-");
        Files.copy(Path.of(migration), directory.resolve("V1.65.1__add_personal_agent.sql"));
        URI collaborationMigration = PersonalAgentBoundaryIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.65.2__add_personal_agent_collaboration.sql")
                .toURI();
        Files.copy(Path.of(collaborationMigration),
                directory.resolve("V1.65.2__add_personal_agent_collaboration.sql"));
        URI clockMigration = PersonalAgentBoundaryIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.65.3__add_personal_agent_deliberation_clock.sql")
                .toURI();
        Files.copy(Path.of(clockMigration),
                directory.resolve("V1.65.3__add_personal_agent_deliberation_clock.sql"));
        URI hardeningMigration = PersonalAgentBoundaryIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.65.4__harden_personal_agent_collaboration.sql")
                .toURI();
        Files.copy(Path.of(hardeningMigration),
                directory.resolve("V1.65.4__harden_personal_agent_collaboration.sql"));
        URI roleMigration = PersonalAgentBoundaryIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.65.5__add_personal_agent_candidate_role.sql")
                .toURI();
        Files.copy(Path.of(roleMigration),
                directory.resolve("V1.65.5__add_personal_agent_candidate_role.sql"));
        URI critiqueMigration = PersonalAgentBoundaryIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.65.6__bind_personal_agent_critiques.sql")
                .toURI();
        Files.copy(Path.of(critiqueMigration),
                directory.resolve("V1.65.6__bind_personal_agent_critiques.sql"));
        URI traceMigration = PersonalAgentBoundaryIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.65.7__make_personal_agent_trace_global.sql")
                .toURI();
        Files.copy(Path.of(traceMigration),
                directory.resolve("V1.65.7__make_personal_agent_trace_global.sql"));
        Flyway.configure()
                .dataSource(jdbcUrl(), username(), password())
                .locations("filesystem:" + directory.toAbsolutePath())
                .cleanDisabled(true)
                .load()
                .migrate();
    }

    @BeforeEach
    void setUp() {
        verificationMapper.delete(null);
        candidateMapper.delete(null);
        modelScoreMapper.delete(null);
        deliberationMapper.delete(null);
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
    void blockedGateRollsBackAgentAuthoredDecision() {
        PersonalAgentDeliberation run = collaborationService.start(
                "u1", BOT_ID, "Compare two architectures", "DECISION", "ARCHITECTURE", "MEDIUM", null, null);
        assertEquals("BLOCKED", collaborationService.gate("u1", BOT_ID, run.getId()).get("status"));
        RecordPersonalAgentDecisionRequest request = new RecordPersonalAgentDecisionRequest();
        request.setBotId(BOT_ID);
        request.setQuestion("Which architecture?");
        request.setRecommendation("Unverified answer");

        assertThrows(BusinessException.class, () -> decisionOrchestrationService.recordGatedDecision(
                "u1", request, run.getId(), null));

        assertEquals(0L, decisionMapper.selectCount(new LambdaQueryWrapper<>()));
    }

    @Test
    void highRiskFinalizationRequiresPersistedOwnerApproval() throws Exception {
        PersonalAgentDeliberation run = collaborationService.start(
                "u1", BOT_ID, "Deploy a breaking change to production", "DECISION", "OPERATIONS", "LOW", null, null);
        assertEquals("HIGH", run.getRiskLevel());
        ChatToolContext context = new ChatToolContext("u1");
        context.setBotId(BOT_ID);
        context.beginIndependentCandidateCollection(run.getId());
        context.postResultNote("Qwen planner", "Use a canary deployment", 20, "qwen-max", 500);
        context.postResultNote("Kimi planner", "Use blue-green deployment", 21, "kimi-k2", 600);
        List<PersonalAgentCandidate> solvers = collaborationService.importCandidates(
                "u1", BOT_ID, run.getId(), context.boardNotes());
        context.endIndependentCandidateCollection(run.getId());
        assertTrue(context.isCritiquePhase());
        assertTrue(!context.isIndependentCandidateCollection());
        context.postResultNote(
                "DeepSeek critic", "Rollback database compatibility is unresolved",
                22, "deepseek-v3", 400,
                "Review candidate #" + solvers.getFirst().getId()
                        + " " + solvers.getFirst().getSourceName() + " as a contrary critic and identify risks");
        assertEquals("CRITIC", context.boardNotes().getLast().sourceRole());
        assertEquals(run.getId(), context.boardNotes().getLast().deliberationId());
        List<PersonalAgentCandidate> critics = collaborationService.importCandidates(
                "u1", BOT_ID, run.getId(), context.boardNotes());
        collaborationService.addVerification(
                "u1", BOT_ID, run.getId(), solvers.getFirst().getId(), null,
                "Canary health checks exist", "TEST", "VERIFIED",
                "Canary health checks exist — integration test passed", "ci#1", null, "deploy-trace-1");
        collaborationService.addVerification(
                "u1", BOT_ID, run.getId(), solvers.getLast().getId(), null,
                "Rollback command is tested", "TEST", "VERIFIED",
                "Rollback command is tested — rollback test passed", "ci#2", null, "deploy-trace-2");
        collaborationService.addVerification(
                "u1", BOT_ID, run.getId(), critics.getFirst().getId(), solvers.getFirst().getId(),
                "ignored", "CRITIQUE", "UNKNOWN", null, null, "ignored", null);
        assertEquals("HUMAN_REQUIRED", collaborationService.gate("u1", BOT_ID, run.getId()).get("status"));
        RecordPersonalAgentDecisionRequest request = new RecordPersonalAgentDecisionRequest();
        request.setBotId(BOT_ID);
        request.setQuestion("Deploy now?");
        request.setRecommendation("Use canary with rollback");

        assertThrows(BusinessException.class, () -> decisionOrchestrationService.recordGatedDecision(
                "u1", request, run.getId(), solvers.getFirst().getId()));
        assertEquals(0L, decisionMapper.selectCount(new LambdaQueryWrapper<>()));

        CountDownLatch approvalStart = new CountDownLatch(1);
        List<Throwable> approvalResults;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Throwable> first = executor.submit(
                    approveCollaborationAfter(approvalStart, run.getId(), "approval A"));
            Future<Throwable> second = executor.submit(
                    approveCollaborationAfter(approvalStart, run.getId(), "approval B"));
            approvalStart.countDown();
            approvalResults = java.util.Arrays.asList(first.get(), second.get());
        }
        assertEquals(1, approvalResults.stream().filter(error -> error == null).count());
        assertEquals(1, approvalResults.stream().filter(BusinessException.class::isInstance).count());
        CountDownLatch finalizationStart = new CountDownLatch(1);
        List<Throwable> finalizationResults;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Throwable> first = executor.submit(finalizeDecisionAfter(
                    finalizationStart, run.getId(), solvers.getFirst().getId(), "canary A"));
            Future<Throwable> second = executor.submit(finalizeDecisionAfter(
                    finalizationStart, run.getId(), solvers.getFirst().getId(), "canary B"));
            finalizationStart.countDown();
            finalizationResults = java.util.Arrays.asList(first.get(), second.get());
        }
        assertEquals(1, finalizationResults.stream().filter(error -> error == null).count());
        assertEquals(1, finalizationResults.stream().filter(BusinessException.class::isInstance).count());
        assertEquals(1L, decisionMapper.selectCount(new LambdaQueryWrapper<>()));
    }

    @Test
    void realCollaborationGateAndOutcomeCalibrateSelectedModel() throws Exception {
        PersonalAgentDeliberation run = collaborationService.start(
                "u1", BOT_ID, "比较数据库并决定生产选型", "DECISION", "ARCHITECTURE", "LOW", null, null);
        assertEquals("MEDIUM", run.getRiskLevel());
        ChatToolContext context = new ChatToolContext("u1");
        context.setBotId(BOT_ID);
        context.beginIndependentCandidateCollection(run.getId());
        context.postResultNote("Qwen expert", "PostgreSQL is safer for the required transactions", 9, "qwen-max", 800);
        context.postResultNote("Kimi expert", "MySQL has lower operational migration cost", 10, "kimi-k2", 900);
        List<PersonalAgentCandidate> candidates = collaborationService.importCandidates(
                "u1", BOT_ID, run.getId(), context.boardNotes());
        context.endIndependentCandidateCollection(run.getId());
        assertTrue(context.isCritiquePhase());
        assertTrue(!context.isIndependentCandidateCollection());
        context.postResultNote(
                "DeepSeek critic", "The preferred answer underestimates rollback and migration risk",
                11, "deepseek-v3", 700,
                "批判候选 #" + candidates.getFirst().getId()
                        + " " + candidates.getFirst().getSourceName() + "，寻找反例和风险");
        List<PersonalAgentCandidate> critics = collaborationService.importCandidates(
                "u1", BOT_ID, run.getId(), context.boardNotes());
        context.addTrace(new JSONObject()
                .fluentPut("type", "link")
                .fluentPut("toolName", "official_docs")
                .fluentPut("success", true)
                .fluentPut("arguments", new JSONObject().fluentPut("topic", "transactions"))
                .fluentPut("content", "PostgreSQL supports the required semantics — official documentation"));
        String evidenceTraceId = context.evidenceCatalog().getFirst().get("traceId").toString();
        ToolCallback collaborationTool = personalAgentToolFactory.create(context)
                .stream()
                .filter(tool -> "personal_collaboration".equals(tool.getToolDefinition().name()))
                .findFirst()
                .orElseThrow();
        String verificationResult = collaborationTool.call(new JSONObject()
                .fluentPut("action", "verify")
                .fluentPut("deliberationId", run.getId())
                .fluentPut("candidateId", candidates.getFirst().getId())
                .fluentPut("claim", "PostgreSQL supports the required semantics")
                .fluentPut("checkType", "SOURCE")
                .fluentPut("verdict", "VERIFIED")
                .fluentPut("evidenceTool", "official_docs")
                .fluentPut("evidenceTraceId", evidenceTraceId)
                .toJSONString());
        assertTrue(!verificationResult.contains("failed"), verificationResult);
        assertTrue(context.evidenceCatalog().isEmpty());
        collaborationService.addVerification(
                "u1", BOT_ID, run.getId(), critics.getFirst().getId(), candidates.getFirst().getId(),
                "Operational migration cost may dominate", "CRITIQUE", "UNKNOWN",
                null, null, "challenge the preferred answer", null);
        assertEquals("PASSED", collaborationService.gate("u1", BOT_ID, run.getId()).get("status"));

        RecordPersonalAgentDecisionRequest decisionRequest = new RecordPersonalAgentDecisionRequest();
        decisionRequest.setBotId(BOT_ID);
        decisionRequest.setQuestion("Which database?");
        decisionRequest.setRecommendation("PostgreSQL");
        decisionRequest.setRiskLevel("HIGH");
        assertThrows(BusinessException.class, () -> decisionOrchestrationService.recordGatedDecision(
                "u1", decisionRequest, run.getId(), candidates.getFirst().getId()));
        assertEquals(0L, decisionMapper.selectCount(new LambdaQueryWrapper<>()));
        decisionRequest.setRiskLevel("MEDIUM");
        var decision = decisionOrchestrationService.recordGatedDecision(
                "u1", decisionRequest, run.getId(), candidates.getFirst().getId());
        RecordPersonalAgentOutcomeRequest outcomeRequest = new RecordPersonalAgentOutcomeRequest();
        outcomeRequest.setBotId(BOT_ID);
        outcomeRequest.setResult("POSITIVE");
        outcomeRequest.setActualOutcome("The production result matched the recommendation");
        outcomeRequest.setRating(5);
        personalAgentService.recordOutcome("u1", decision.getId(), outcomeRequest, "USER");
        PersonalAgentModelScore committedScore = modelScoreMapper.selectOne(
                new LambdaQueryWrapper<PersonalAgentModelScore>()
                        .eq(PersonalAgentModelScore::getUid, "u1")
                        .eq(PersonalAgentModelScore::getBotId, BOT_ID)
                        .eq(PersonalAgentModelScore::getModelKey, "qwen-max"));
        assertEquals(1, committedScore.getAttempts(), "AFTER_COMMIT listener must persist in REQUIRES_NEW");

        CountDownLatch scoreStart = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Void> first = executor.submit(scoreOutcomeAfter(scoreStart, decision.getId()));
            Future<Void> second = executor.submit(scoreOutcomeAfter(scoreStart, decision.getId()));
            scoreStart.countDown();
            first.get();
            second.get();
        }

        PersonalAgentModelScore score = modelScoreMapper.selectOne(
                new LambdaQueryWrapper<PersonalAgentModelScore>()
                        .eq(PersonalAgentModelScore::getUid, "u1")
                        .eq(PersonalAgentModelScore::getBotId, BOT_ID)
                        .eq(PersonalAgentModelScore::getModelKey, "qwen-max"));
        assertEquals(3, score.getAttempts());
        assertEquals(0, new BigDecimal("1.0000").compareTo(score.getAverageScore()));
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

    private Callable<Void> scoreOutcomeAfter(CountDownLatch start, long decisionId) {
        return () -> {
            start.await();
            collaborationService.recordOutcome("u1", BOT_ID, decisionId, "POSITIVE", 5);
            return null;
        };
    }

    private Callable<Throwable> finalizeDecisionAfter(
            CountDownLatch start, long deliberationId, long candidateId, String recommendation) {
        return () -> {
            start.await();
            try {
                RecordPersonalAgentDecisionRequest request = new RecordPersonalAgentDecisionRequest();
                request.setBotId(BOT_ID);
                request.setQuestion("Deploy now?");
                request.setRecommendation(recommendation);
                request.setRiskLevel("HIGH");
                decisionOrchestrationService.recordGatedDecision(
                        "u1", request, deliberationId, candidateId);
                return null;
            } catch (Throwable error) {
                return error;
            }
        };
    }

    private Callable<Throwable> approveCollaborationAfter(
            CountDownLatch start, long deliberationId, String comment) {
        return () -> {
            start.await();
            try {
                collaborationService.approveHighRisk("u1", BOT_ID, deliberationId, comment);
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
        PersonalAgentCollaborationService collaborationService(
                PersonalAgentAuthorizationService authorization,
                PersonalAgentDeliberationMapper deliberation,
                PersonalAgentCandidateMapper candidate,
                PersonalAgentVerificationMapper verification,
                PersonalAgentModelScoreMapper score,
                PersonalAgentDecisionMapper decision) {
            return new PersonalAgentCollaborationService(
                    authorization, deliberation, candidate, verification, score, decision);
        }

        @Bean
        PersonalAgentDecisionOrchestrationService decisionOrchestrationService(
                PersonalAgentService service,
                PersonalAgentCollaborationService collaboration) {
            return new PersonalAgentDecisionOrchestrationService(service, collaboration);
        }

        @Bean
        PersonalAgentContextService contextService(PersonalAgentService service) {
            return new PersonalAgentContextService(service);
        }

        @Bean
        PersonalAgentToolFactory personalAgentToolFactory(
                PersonalAgentService service,
                PersonalAgentEvolutionService evolution,
                PersonalAgentContextService context,
                PersonalAgentCollaborationService collaboration,
                PersonalAgentDecisionOrchestrationService decisionOrchestration) {
            return new PersonalAgentToolFactory(
                    service, evolution, context, collaboration, decisionOrchestration);
        }

        @Bean
        PersonalAgentDataLifecycleService dataLifecycleService(
                PersonalAgentProfileMapper profile,
                PersonalAgentWorkItemMapper work,
                PersonalAgentDecisionMapper decision,
                PersonalAgentOutcomeMapper outcome,
                PersonalAgentPolicyVersionMapper policy,
                PersonalAgentEvolutionProposalMapper proposal,
                PersonalAgentDeliberationMapper deliberation,
                PersonalAgentCandidateMapper candidate,
                PersonalAgentVerificationMapper verification,
                PersonalAgentModelScoreMapper score) {
            return new PersonalAgentDataLifecycleService(
                    profile, work, decision, outcome, policy, proposal,
                    deliberation, candidate, verification, score);
        }

        @Bean
        PersonalAgentBotDeletedListener botDeletedListener(PersonalAgentDataLifecycleService lifecycle) {
            return new PersonalAgentBotDeletedListener(lifecycle);
        }

        @Bean
        PersonalAgentOutcomeListener outcomeListener(PersonalAgentCollaborationService collaboration) {
            return new PersonalAgentOutcomeListener(collaboration);
        }

        @Bean
        PersonalAgentController controller(
                PersonalAgentAuthorizationService authorization,
                PersonalAgentService service,
                PersonalAgentEvolutionService evolution,
                PersonalAgentDataLifecycleService lifecycle,
                PersonalAgentCollaborationService collaboration) {
            return new PersonalAgentController(authorization, service, evolution, lifecycle, collaboration);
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
