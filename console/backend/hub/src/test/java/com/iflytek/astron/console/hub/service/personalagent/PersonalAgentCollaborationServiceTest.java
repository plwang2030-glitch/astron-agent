package com.iflytek.astron.console.hub.service.personalagent;

import com.iflytek.astron.console.commons.exception.BusinessException;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentCandidate;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDecision;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDeliberation;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentModelScore;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentVerification;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentCandidateMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentDecisionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentDeliberationMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentModelScoreMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentVerificationMapper;
import com.iflytek.astron.console.hub.service.chat.springai.ChatToolContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonalAgentCollaborationServiceTest {
    @Mock
    private PersonalAgentAuthorizationService authorization;
    @Mock
    private PersonalAgentDeliberationMapper deliberationMapper;
    @Mock
    private PersonalAgentCandidateMapper candidateMapper;
    @Mock
    private PersonalAgentVerificationMapper verificationMapper;
    @Mock
    private PersonalAgentModelScoreMapper modelScoreMapper;
    @Mock
    private PersonalAgentDecisionMapper decisionMapper;

    @Test
    void serverRaisesFinancialTaskToHighRisk() {
        when(deliberationMapper.insert(any(PersonalAgentDeliberation.class))).thenReturn(1);

        PersonalAgentDeliberation run = service().start(
                "u1", 7, "帮我决定是否进行一笔高风险投资交易", "DECISION", "FINANCE", "LOW", null, null);

        assertEquals("HIGH", run.getRiskLevel());
        assertEquals(2, run.getRequiredCandidates());
        assertEquals(2, run.getRequiredVerifications());
    }

    @Test
    void candidateImportAcceptsOnlyActualRuntimeOriginResults() {
        PersonalAgentDeliberation run = run("MEDIUM", 2, 1);
        run.setStartedAtMs(System.currentTimeMillis());
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        when(candidateMapper.insert(any(PersonalAgentCandidate.class))).thenReturn(1);
        when(candidateMapper.selectCount(any())).thenReturn(1L);
        when(verificationMapper.selectList(any())).thenReturn(List.of());
        List<ChatToolContext.BoardNote> board = List.of(
                new ChatToolContext.BoardNote("untrusted", "pretend candidate", true),
                new ChatToolContext.BoardNote(
                        "stale expert", "old answer", true, 8, "old-model", 900L,
                        11L, "SOLVER", null, 1L),
                new ChatToolContext.BoardNote(
                        "Qwen expert", "real answer", true, 9, "qwen-max", 1200L,
                        11L, "SOLVER", null, System.currentTimeMillis()),
                new ChatToolContext.BoardNote("researcher", "intermediate note", false));

        List<PersonalAgentCandidate> imported = service().importCandidates("u1", 7, 11L, board);

        assertEquals(1, imported.size());
        assertEquals(9, imported.getFirst().getSourceBotId());
        assertEquals("qwen-max", imported.getFirst().getModelKey());
    }

    @Test
    void mediumRiskGateRequiresIndependentCandidatesEvidenceAndCritique() {
        PersonalAgentDeliberation run = run("MEDIUM", 2, 1);
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        PersonalAgentCandidate first = candidate(1L, "Qwen");
        PersonalAgentCandidate second = candidate(2L, "DeepSeek");
        when(candidateMapper.selectList(any())).thenReturn(List.of(first, second));
        when(verificationMapper.selectList(any())).thenReturn(List.of(
                check("SOURCE", "VERIFIED"),
                check("CRITIQUE", "UNKNOWN")));
        when(deliberationMapper.update(any(), any())).thenReturn(1);

        Map<String, Object> gate = service().gate("u1", 7, 11L);

        assertEquals("PASSED", gate.get("status"));
        assertEquals(2, gate.get("candidateCount"));
        assertEquals(1, gate.get("verifiedClaimCount"));
    }

    @Test
    void gateBlocksConsensusWithUnresolvedConflict() {
        PersonalAgentDeliberation run = run("MEDIUM", 2, 1);
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        when(candidateMapper.selectList(any())).thenReturn(List.of(
                candidate(1L, "Qwen"), candidate(2L, "DeepSeek")));
        when(verificationMapper.selectList(any())).thenReturn(List.of(
                check("SOURCE", "VERIFIED"),
                check("CRITIQUE", "CONFLICT")));
        when(deliberationMapper.update(any(), any())).thenReturn(1);

        Map<String, Object> gate = service().gate("u1", 7, 11L);

        assertEquals("BLOCKED", gate.get("status"));
        assertTrue(gate.get("reason").toString().contains("unresolved_conflicts"));
    }

    @Test
    void userOutcomeCalibratesOnlyTheSelectedRealCandidateModel() {
        PersonalAgentDeliberation run = run("MEDIUM", 2, 1);
        run.setStatus("COMPLETED");
        run.setDecisionId(50L);
        run.setSelectedCandidateId(1L);
        run.setDomain("ARCHITECTURE");
        PersonalAgentCandidate selected = candidate(1L, "Qwen");
        selected.setSourceBotId(9);
        selected.setModelKey("qwen-max");
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        when(candidateMapper.selectOne(any())).thenReturn(selected);
        when(modelScoreMapper.upsertOutcome(
                eq("u1"), eq(7), eq(9), eq("Qwen"), eq("qwen-max"), eq("ARCHITECTURE"),
                eq(new BigDecimal("0.8000")), eq("POSITIVE"), eq(1), eq(0)))
                .thenReturn(1);

        service().recordOutcome("u1", 7, 50L, "POSITIVE", 4);

        verify(modelScoreMapper).upsertOutcome(
                "u1", 7, 9, "Qwen", "qwen-max", "ARCHITECTURE",
                new BigDecimal("0.8000"), "POSITIVE", 1, 0);
    }

    @Test
    void criticCandidateCannotBeSelectedOrRewardedAsFinalSolver() {
        PersonalAgentDeliberation run = run("MEDIUM", 2, 1);
        run.setStatus("GATED");
        run.setGateStatus("PASSED");
        PersonalAgentDecision decision = new PersonalAgentDecision();
        decision.setId(50L);
        decision.setRiskLevel("MEDIUM");
        PersonalAgentCandidate critic = candidate(2L, "Critic");
        critic.setSourceRole("CRITIC");
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        when(decisionMapper.selectOne(any())).thenReturn(decision);
        when(candidateMapper.selectOne(any())).thenReturn(critic);

        assertThrows(BusinessException.class, () -> service().linkDecision("u1", 7, 11L, 50L, 2L));

        verify(deliberationMapper, never()).update(
                any(PersonalAgentDeliberation.class), any());
    }

    @Test
    void decisionRiskCannotExceedDeliberationRisk() {
        PersonalAgentDeliberation run = run("MEDIUM", 2, 1);
        run.setStatus("GATED");
        run.setGateStatus("PASSED");
        PersonalAgentDecision decision = new PersonalAgentDecision();
        decision.setId(50L);
        decision.setRiskLevel("HIGH");
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        when(decisionMapper.selectOne(any())).thenReturn(decision);

        assertThrows(BusinessException.class, () -> service().linkDecision("u1", 7, 11L, 50L, 1L));

        verify(candidateMapper, never()).update(any(), any());
    }

    @Test
    void highRiskDecisionCannotFinalizeBeforeOwnerApproval() {
        PersonalAgentDeliberation run = run("HIGH", 2, 2);
        run.setStatus("GATED");
        run.setGateStatus("HUMAN_REQUIRED");
        when(deliberationMapper.selectOne(any())).thenReturn(run);

        assertThrows(BusinessException.class, () -> service().linkDecision("u1", 7, 11L, 50L, 1L));

        verify(decisionMapper, never()).selectOne(any());
    }

    @Test
    void ownerApprovalRecordsIdentityCommentAndTime() {
        PersonalAgentDeliberation run = run("HIGH", 2, 2);
        run.setStatus("GATED");
        run.setGateStatus("HUMAN_REQUIRED");
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        when(deliberationMapper.update(any(), any())).thenReturn(1);

        PersonalAgentDeliberation approved = service().approveHighRisk(
                "u1", 7, 11L, "Reviewed rollback and blast radius");

        assertEquals("u1", approved.getApprovedByUid());
        assertEquals("Reviewed rollback and blast radius", approved.getApprovalComment());
        assertTrue(approved.getApprovedAt() != null);
    }

    @Test
    void modelCannotMarkEvidenceVerifiedWithoutSuccessfulRuntimeToolTrace() {
        when(deliberationMapper.selectOne(any())).thenReturn(run("MEDIUM", 2, 1));

        assertThrows(BusinessException.class, () -> service().addVerification(
                "u1", 7, 11L, null, null, "unsupported claim", "SOURCE", "VERIFIED",
                "model says so", "invented", null, null));

        verify(verificationMapper, never()).insert(any(PersonalAgentVerification.class));
    }

    @Test
    void unrelatedSuccessfulTraceCannotVerifyArbitraryClaim() {
        when(deliberationMapper.selectOne(any())).thenReturn(run("MEDIUM", 2, 1));

        assertThrows(BusinessException.class, () -> service().addVerification(
                "u1", 7, 11L, null, null, "revenue increased", "SOURCE", "VERIFIED",
                "weather is sunny", "web_search#trace-1", "exact trace output", "trace-1"));

        verify(verificationMapper, never()).insert(any(PersonalAgentVerification.class));
    }

    @Test
    void genericRiskAnalysisCannotMasqueradeAsTargetedCritique() {
        PersonalAgentDeliberation run = run("MEDIUM", 2, 1);
        PersonalAgentCandidate critic = candidate(2L, "Generic analyst");
        critic.setSourceRole("CRITIC");
        critic.setSourceTask("Review general market risks");
        PersonalAgentCandidate target = candidate(1L, "Qwen");
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        when(candidateMapper.selectOne(any())).thenReturn(critic, target);

        assertThrows(BusinessException.class, () -> service().addVerification(
                "u1", 7, 11L, 2L, 1L, "generic risk", "CRITIQUE", "UNKNOWN",
                null, null, null, null));

        verify(verificationMapper, never()).insert(any(PersonalAgentVerification.class));
    }

    @Test
    void critiqueTextComesFromActualCandidateNotCoordinatorInput() {
        PersonalAgentDeliberation run = run("MEDIUM", 2, 1);
        PersonalAgentCandidate critic = candidate(2L, "DeepSeek critic");
        critic.setSourceRole("CRITIC");
        critic.setSourceTask("Critique candidate #1 Qwen");
        critic.setContent("The preferred answer ignores rollback risk");
        PersonalAgentCandidate target = candidate(1L, "Qwen");
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        when(candidateMapper.selectOne(any())).thenReturn(critic, target);
        when(verificationMapper.insert(any(PersonalAgentVerification.class))).thenReturn(1);
        when(candidateMapper.selectCount(any())).thenReturn(2L);
        when(verificationMapper.selectList(any())).thenReturn(List.of());

        service().addVerification(
                "u1", 7, 11L, 2L, 1L, "fabricated coordinator critique", "CRITIQUE", "UNKNOWN",
                null, null, "fabricated details", null);

        ArgumentCaptor<PersonalAgentVerification> saved =
                ArgumentCaptor.forClass(PersonalAgentVerification.class);
        verify(verificationMapper).insert(saved.capture());
        assertEquals("The preferred answer ignores rollback risk", saved.getValue().getDetails());
        assertTrue(saved.getValue().getClaim().contains("DeepSeek critic"));
        assertEquals(1L, saved.getValue().getTargetCandidateId());
    }

    @Test
    void routingShrinksSparseScoresBeforeRankingExperts() {
        PersonalAgentModelScore lucky = new PersonalAgentModelScore();
        lucky.setSourceName("Lucky");
        lucky.setModelKey("model-a");
        lucky.setAttempts(1);
        lucky.setCumulativeScore(BigDecimal.ONE);
        lucky.setAverageScore(BigDecimal.ONE);
        PersonalAgentModelScore experienced = new PersonalAgentModelScore();
        experienced.setSourceName("Experienced");
        experienced.setModelKey("model-b");
        experienced.setAttempts(10);
        experienced.setCumulativeScore(new BigDecimal("7.0"));
        experienced.setAverageScore(new BigDecimal("0.7000"));
        when(modelScoreMapper.selectList(any())).thenReturn(List.of(lucky, experienced));

        List<Map<String, Object>> recommendations = service().recommendations("u1", 7, "architecture");

        assertEquals("Experienced", recommendations.getFirst().get("sourceName"));
    }

    @Test
    void intermediateBoardNotesCanNeverBecomeCandidates() {
        PersonalAgentDeliberation run = run("LOW", 1, 0);
        when(deliberationMapper.selectOne(any())).thenReturn(run);
        when(candidateMapper.selectCount(any())).thenReturn(0L);
        when(verificationMapper.selectList(any())).thenReturn(List.of());

        service().importCandidates("u1", 7, 11L, List.of(
                new ChatToolContext.BoardNote("agent", "note", false, 9, "qwen", 1L),
                new ChatToolContext.BoardNote(
                        "other run", "real but unrelated", true, 10, "kimi", 1L,
                        12L, "SOLVER", null, System.currentTimeMillis())));

        verify(candidateMapper, never()).insert(any(PersonalAgentCandidate.class));
    }

    private PersonalAgentCollaborationService service() {
        return new PersonalAgentCollaborationService(
                authorization, deliberationMapper, candidateMapper, verificationMapper, modelScoreMapper, decisionMapper);
    }

    private PersonalAgentDeliberation run(String risk, int candidates, int verifications) {
        PersonalAgentDeliberation run = new PersonalAgentDeliberation();
        run.setId(11L);
        run.setUid("u1");
        run.setBotId(7);
        run.setStatus("OPEN");
        run.setRiskLevel(risk);
        run.setRequiredCandidates(candidates);
        run.setRequiredVerifications(verifications);
        return run;
    }

    private PersonalAgentCandidate candidate(Long id, String source) {
        PersonalAgentCandidate candidate = new PersonalAgentCandidate();
        candidate.setId(id);
        candidate.setSourceBotId(id.intValue());
        candidate.setSourceName(source);
        candidate.setModelKey(source.toLowerCase(Locale.ROOT));
        candidate.setSourceRole("SOLVER");
        return candidate;
    }

    private PersonalAgentVerification check(String type, String verdict) {
        PersonalAgentVerification check = new PersonalAgentVerification();
        check.setCheckType(type);
        check.setVerdict(verdict);
        return check;
    }
}
