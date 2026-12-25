package com.iflytek.astron.console.hub.service.personalagent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.iflytek.astron.console.commons.constant.ResponseEnum;
import com.iflytek.astron.console.commons.exception.BusinessException;
import com.iflytek.astron.console.hub.dto.personalagent.PersonalAgentCollaborationOverviewDto;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class PersonalAgentCollaborationService {
    private static final Set<String> TASK_TYPES = Set.of(
            "RESEARCH", "DECISION", "PLANNING", "CODING", "WRITING", "ANALYSIS", "GENERAL");
    private static final Set<String> RISKS = Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL");
    private static final Set<String> CHECK_TYPES = Set.of(
            "SOURCE", "CALCULATION", "TEST", "CRITIQUE", "CONSISTENCY");
    private static final Set<String> VERDICTS = Set.of("VERIFIED", "CONFLICT", "UNKNOWN");
    private static final Set<String> EVIDENCE_CHECKS = Set.of("SOURCE", "CALCULATION", "TEST");

    private final PersonalAgentAuthorizationService authorizationService;
    private final PersonalAgentDeliberationMapper deliberationMapper;
    private final PersonalAgentCandidateMapper candidateMapper;
    private final PersonalAgentVerificationMapper verificationMapper;
    private final PersonalAgentModelScoreMapper modelScoreMapper;
    private final PersonalAgentDecisionMapper decisionMapper;

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentDeliberation start(
            String uid,
            Integer botId,
            String goal,
            String taskType,
            String domain,
            String requestedRisk,
            String constraintsJson,
            String successCriteriaJson) {
        authorizationService.requireEnabledBot(uid, botId);
        if (StringUtils.isBlank(goal)) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        String normalizedTask = member(taskType, TASK_TYPES, "GENERAL");
        String risk = effectiveRisk(goal, requestedRisk);
        Requirements requirements = requirements(risk);
        LocalDateTime now = LocalDateTime.now();
        PersonalAgentDeliberation run = new PersonalAgentDeliberation();
        run.setUid(uid);
        run.setBotId(botId);
        run.setGoal(StringUtils.abbreviate(StringUtils.normalizeSpace(goal), 2000));
        run.setTaskType(normalizedTask);
        run.setDomain(normalizeDomain(domain));
        run.setRiskLevel(risk);
        run.setConstraintsJson(PersonalAgentJson.optional(constraintsJson));
        run.setSuccessCriteriaJson(PersonalAgentJson.optional(successCriteriaJson));
        run.setStatus("OPEN");
        run.setRequiredCandidates(requirements.candidates());
        run.setRequiredVerifications(requirements.verifications());
        run.setCandidateCount(0);
        run.setVerifiedClaimCount(0);
        run.setConflictCount(0);
        run.setGateStatus("PENDING");
        run.setStartedAtMs(System.currentTimeMillis());
        run.setCreateTime(now);
        run.setUpdateTime(now);
        deliberationMapper.insert(run);
        log.info("Personal collaboration started, uid={}, botId={}, runId={}, taskType={}, risk={}",
                uid, botId, run.getId(), normalizedTask, risk);
        return run;
    }

    @Transactional(rollbackFor = Exception.class)
    public List<PersonalAgentCandidate> importCandidates(
            String uid, Integer botId, Long deliberationId, List<ChatToolContext.BoardNote> boardNotes) {
        PersonalAgentDeliberation run = requireOpenRun(uid, botId, deliberationId);
        List<PersonalAgentCandidate> imported = new ArrayList<>();
        long runStartedAt = run.getStartedAtMs() == null ? 0L : run.getStartedAtMs();
        if (boardNotes != null) {
            for (ChatToolContext.BoardNote note : boardNotes) {
                // Only SubAgentToolFactory can attach runtime bot/model origin to a result note,
                // and the result must have been produced after this deliberation started.
                if (!note.result()
                        || note.botId() == null
                        || StringUtils.isBlank(note.text())
                        || !Set.of("SOLVER", "CRITIC").contains(note.sourceRole())
                        || !deliberationId.equals(note.deliberationId())
                        || note.createdAtMillis() == null
                        || note.createdAtMillis() < runStartedAt) {
                    continue;
                }
                String content = StringUtils.abbreviate(note.text(), 10_000);
                PersonalAgentCandidate candidate = new PersonalAgentCandidate();
                candidate.setDeliberationId(deliberationId);
                candidate.setUid(uid);
                candidate.setBotId(botId);
                candidate.setSourceBotId(note.botId());
                candidate.setSourceName(StringUtils.abbreviate(
                        StringUtils.defaultIfBlank(note.author(), "agent-" + note.botId()), 255));
                candidate.setModelKey(StringUtils.abbreviate(StringUtils.defaultString(note.modelKey()), 255));
                candidate.setSourceRole(note.sourceRole());
                candidate.setSourceTask(StringUtils.abbreviate(StringUtils.trimToNull(note.sourceTask()), 2000));
                candidate.setContent(content);
                candidate.setCandidateHash(hash(note.botId() + "|" + note.modelKey() + "|" + content));
                candidate.setStatus("IMPORTED");
                candidate.setLatencyMs(note.latencyMs());
                candidate.setCreateTime(LocalDateTime.now());
                try {
                    candidateMapper.insert(candidate);
                    imported.add(candidate);
                } catch (DuplicateKeyException ignored) {
                    // Re-importing the same request board is idempotent.
                }
            }
        }
        refreshCounts(run);
        return imported;
    }

    public boolean candidateCollectionComplete(String uid, Integer botId, Long deliberationId) {
        PersonalAgentDeliberation run = requireRun(uid, botId, deliberationId);
        int distinctModels = (int) candidates(uid, botId, deliberationId).stream()
                .filter(candidate -> "SOLVER".equals(candidate.getSourceRole()))
                .map(candidate -> StringUtils.defaultIfBlank(
                        candidate.getModelKey(), "bot:" + candidate.getSourceBotId()))
                .distinct()
                .count();
        return distinctModels >= run.getRequiredCandidates();
    }

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentVerification addVerification(
            String uid,
            Integer botId,
            Long deliberationId,
            Long candidateId,
            Long targetCandidateId,
            String claim,
            String checkType,
            String verdict,
            String evidence,
            String source,
            String details,
            String evidenceTraceId) {
        PersonalAgentDeliberation run = requireOpenRun(uid, botId, deliberationId);
        PersonalAgentCandidate candidate = candidateId == null
                ? null
                : requireCandidate(uid, botId, deliberationId, candidateId);
        PersonalAgentCandidate targetCandidate = targetCandidateId == null
                ? null
                : requireCandidate(uid, botId, deliberationId, targetCandidateId);
        if (StringUtils.isBlank(claim)) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        String normalizedCheckType = member(checkType, CHECK_TYPES, null);
        String normalizedVerdict = member(verdict, VERDICTS, null);
        if ("CRITIQUE".equals(normalizedCheckType)
                && (candidate == null
                        || !"CRITIC".equals(candidate.getSourceRole())
                        || targetCandidate == null
                        || !"SOLVER".equals(targetCandidate.getSourceRole())
                        || candidate.getId().equals(targetCandidate.getId())
                        || !criticTaskTargets(candidate.getSourceTask(), targetCandidate))) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        if ("VERIFIED".equals(normalizedVerdict)
                && EVIDENCE_CHECKS.contains(normalizedCheckType)
                && (StringUtils.isBlank(evidenceTraceId) || !evidenceSupportsClaim(evidence, claim))) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }
        if ("CRITIQUE".equals(normalizedCheckType) && candidate != null) {
            claim = "Critique by " + candidate.getSourceName()
                    + " targeting candidate #" + targetCandidate.getId()
                    + " (" + targetCandidate.getSourceName() + ")";
            evidence = candidate.getContent();
            source = candidate.getSourceName() + "#candidate:" + candidate.getId();
            details = candidate.getContent();
            evidenceTraceId = null;
        }
        PersonalAgentVerification check = new PersonalAgentVerification();
        check.setDeliberationId(deliberationId);
        check.setUid(uid);
        check.setBotId(botId);
        check.setCandidateId(candidateId);
        check.setTargetCandidateId(targetCandidateId);
        check.setClaim(StringUtils.abbreviate(StringUtils.normalizeSpace(claim), 2000));
        check.setCheckType(normalizedCheckType);
        check.setVerdict(normalizedVerdict);
        check.setEvidence(StringUtils.abbreviate(StringUtils.trimToNull(evidence), 10_000));
        check.setSource(StringUtils.abbreviate(StringUtils.trimToNull(source), 1000));
        check.setEvidenceTraceId(StringUtils.trimToNull(evidenceTraceId));
        check.setDetails(StringUtils.abbreviate(StringUtils.trimToNull(details), 10_000));
        check.setCreateTime(LocalDateTime.now());
        try {
            verificationMapper.insert(check);
        } catch (DuplicateKeyException error) {
            throw new BusinessException(ResponseEnum.CONFLICT);
        }
        refreshCounts(run);
        return check;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> gate(String uid, Integer botId, Long deliberationId) {
        PersonalAgentDeliberation run = requireOpenRun(uid, botId, deliberationId);
        List<PersonalAgentCandidate> candidates = candidates(uid, botId, deliberationId);
        List<PersonalAgentVerification> checks = checks(uid, botId, deliberationId);
        int distinctModels = (int) candidates.stream()
                .filter(candidate -> "SOLVER".equals(candidate.getSourceRole()))
                .map(candidate -> StringUtils.defaultIfBlank(
                        candidate.getModelKey(), "bot:" + candidate.getSourceBotId()))
                .distinct()
                .count();
        int verified = (int) checks.stream()
                .filter(check -> "VERIFIED".equals(check.getVerdict()))
                .filter(check -> EVIDENCE_CHECKS.contains(check.getCheckType()))
                .count();
        int conflicts = (int) checks.stream().filter(check -> "CONFLICT".equals(check.getVerdict())).count();
        int critiques = (int) checks.stream().filter(check -> "CRITIQUE".equals(check.getCheckType())).count();
        boolean needsCritic = riskRank(run.getRiskLevel()) >= riskRank("MEDIUM");
        List<String> gaps = new ArrayList<>();
        if (distinctModels < run.getRequiredCandidates()) {
            gaps.add("independent_models:" + distinctModels + "/" + run.getRequiredCandidates());
        }
        if (verified < run.getRequiredVerifications()) {
            gaps.add("verified_claims:" + verified + "/" + run.getRequiredVerifications());
        }
        if (needsCritic && critiques == 0) {
            gaps.add("missing_critique");
        }
        if (conflicts > 0) {
            gaps.add("unresolved_conflicts:" + conflicts);
        }
        String gateStatus;
        if (!gaps.isEmpty()) {
            gateStatus = "BLOCKED";
        } else if ("CRITICAL".equals(run.getRiskLevel()) || "HIGH".equals(run.getRiskLevel())) {
            gateStatus = "HUMAN_REQUIRED";
        } else {
            gateStatus = "PASSED";
        }
        String reason = gaps.isEmpty()
                ? ("PASSED".equals(gateStatus) ? "quality requirements satisfied" : "quality satisfied; human approval required")
                : String.join(",", gaps);
        PersonalAgentDeliberation update = new PersonalAgentDeliberation();
        update.setCandidateCount(candidates.size());
        update.setVerifiedClaimCount(verified);
        update.setConflictCount(conflicts);
        update.setGateStatus(gateStatus);
        update.setGateReason(reason);
        update.setStatus("BLOCKED".equals(gateStatus) ? "OPEN" : "GATED");
        update.setUpdateTime(LocalDateTime.now());
        int gateRows = deliberationMapper.update(update, new LambdaUpdateWrapper<PersonalAgentDeliberation>()
                .eq(PersonalAgentDeliberation::getId, deliberationId)
                .eq(PersonalAgentDeliberation::getUid, uid)
                .eq(PersonalAgentDeliberation::getBotId, botId)
                .eq(PersonalAgentDeliberation::getStatus, "OPEN"));
        if (gateRows != 1) {
            throw new BusinessException(ResponseEnum.CONFLICT);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deliberationId", deliberationId);
        result.put("riskLevel", run.getRiskLevel());
        result.put("status", gateStatus);
        result.put("reason", reason);
        result.put("candidateCount", candidates.size());
        result.put("distinctModelCount", distinctModels);
        result.put("verifiedClaimCount", verified);
        result.put("critiqueCount", critiques);
        result.put("conflictCount", conflicts);
        result.put("gaps", gaps);
        result.put("humanApprovalRequired", "HUMAN_REQUIRED".equals(gateStatus));
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentDeliberation approveHighRisk(
            String uid, Integer botId, Long deliberationId, String comment) {
        authorizationService.requireEnabledBot(uid, botId);
        if (StringUtils.isBlank(comment)) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        PersonalAgentDeliberation run = requireGatedRun(uid, botId, deliberationId);
        if (!"HUMAN_REQUIRED".equals(run.getGateStatus())
                || StringUtils.isNotBlank(run.getApprovedByUid())) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }
        LocalDateTime now = LocalDateTime.now();
        PersonalAgentDeliberation update = new PersonalAgentDeliberation();
        update.setApprovedByUid(uid);
        update.setApprovalComment(StringUtils.abbreviate(comment.trim(), 1000));
        update.setApprovedAt(now);
        update.setUpdateTime(now);
        int rows = deliberationMapper.update(update, new LambdaUpdateWrapper<PersonalAgentDeliberation>()
                .eq(PersonalAgentDeliberation::getId, deliberationId)
                .eq(PersonalAgentDeliberation::getUid, uid)
                .eq(PersonalAgentDeliberation::getBotId, botId)
                .eq(PersonalAgentDeliberation::getStatus, "GATED")
                .eq(PersonalAgentDeliberation::getGateStatus, "HUMAN_REQUIRED")
                .isNull(PersonalAgentDeliberation::getApprovedByUid));
        if (rows != 1) {
            throw new BusinessException(ResponseEnum.CONFLICT);
        }
        run.setApprovedByUid(uid);
        run.setApprovalComment(update.getApprovalComment());
        run.setApprovedAt(now);
        return run;
    }

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentDeliberation linkDecision(
            String uid,
            Integer botId,
            Long deliberationId,
            Long decisionId,
            Long selectedCandidateId) {
        PersonalAgentDeliberation run = requireGatedRun(uid, botId, deliberationId);
        if (!Set.of("PASSED", "HUMAN_REQUIRED").contains(run.getGateStatus())) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }
        if ("HUMAN_REQUIRED".equals(run.getGateStatus())
                && StringUtils.isBlank(run.getApprovedByUid())) {
            throw new BusinessException(ResponseEnum.INSUFFICIENT_PERMISSIONS);
        }
        if (selectedCandidateId == null) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        PersonalAgentDecision decision = decisionMapper.selectOne(new LambdaQueryWrapper<PersonalAgentDecision>()
                .eq(PersonalAgentDecision::getId, decisionId)
                .eq(PersonalAgentDecision::getUid, uid)
                .eq(PersonalAgentDecision::getBotId, botId)
                .last("LIMIT 1"));
        if (decision == null) {
            throw new BusinessException(ResponseEnum.DATA_NOT_EXIST);
        }
        if (riskRank(decision.getRiskLevel()) > riskRank(run.getRiskLevel())) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }
        if (selectedCandidateId != null) {
            PersonalAgentCandidate selectedCandidate = requireCandidate(
                    uid, botId, deliberationId, selectedCandidateId);
            if (!"SOLVER".equals(selectedCandidate.getSourceRole())) {
                throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
            }
            PersonalAgentCandidate selected = new PersonalAgentCandidate();
            selected.setStatus("SELECTED");
            candidateMapper.update(selected, new LambdaUpdateWrapper<PersonalAgentCandidate>()
                    .eq(PersonalAgentCandidate::getId, selectedCandidateId)
                    .eq(PersonalAgentCandidate::getUid, uid)
                    .eq(PersonalAgentCandidate::getBotId, botId)
                    .eq(PersonalAgentCandidate::getDeliberationId, deliberationId));
        }
        PersonalAgentDeliberation update = new PersonalAgentDeliberation();
        update.setDecisionId(decisionId);
        update.setSelectedCandidateId(selectedCandidateId);
        update.setStatus("COMPLETED");
        update.setUpdateTime(LocalDateTime.now());
        int rows = deliberationMapper.update(update, new LambdaUpdateWrapper<PersonalAgentDeliberation>()
                .eq(PersonalAgentDeliberation::getId, deliberationId)
                .eq(PersonalAgentDeliberation::getUid, uid)
                .eq(PersonalAgentDeliberation::getBotId, botId)
                .eq(PersonalAgentDeliberation::getStatus, "GATED")
                .eq(PersonalAgentDeliberation::getGateStatus, run.getGateStatus()));
        if (rows != 1) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }
        run.setDecisionId(decisionId);
        run.setSelectedCandidateId(selectedCandidateId);
        run.setStatus("COMPLETED");
        return run;
    }

    public PersonalAgentCollaborationOverviewDto overview(String uid, Integer botId) {
        authorizationService.requireEnabledBot(uid, botId);
        List<PersonalAgentDeliberation> runs = deliberationMapper.selectList(scopeRun(uid, botId)
                .orderByDesc(PersonalAgentDeliberation::getCreateTime)
                .last("LIMIT 50"));
        List<Long> runIds = runs.stream().map(PersonalAgentDeliberation::getId).toList();
        List<PersonalAgentCandidate> candidates = runIds.isEmpty() ? List.of()
                : candidateMapper.selectList(new LambdaQueryWrapper<PersonalAgentCandidate>()
                        .eq(PersonalAgentCandidate::getUid, uid)
                        .eq(PersonalAgentCandidate::getBotId, botId)
                        .in(PersonalAgentCandidate::getDeliberationId, runIds)
                        .orderByDesc(PersonalAgentCandidate::getCreateTime));
        List<PersonalAgentVerification> verifications = runIds.isEmpty() ? List.of()
                : verificationMapper.selectList(new LambdaQueryWrapper<PersonalAgentVerification>()
                        .eq(PersonalAgentVerification::getUid, uid)
                        .eq(PersonalAgentVerification::getBotId, botId)
                        .in(PersonalAgentVerification::getDeliberationId, runIds)
                        .orderByDesc(PersonalAgentVerification::getCreateTime));
        List<PersonalAgentModelScore> scores = modelScoreMapper.selectList(
                new LambdaQueryWrapper<PersonalAgentModelScore>()
                        .eq(PersonalAgentModelScore::getUid, uid)
                        .eq(PersonalAgentModelScore::getBotId, botId)
                        .orderByDesc(PersonalAgentModelScore::getAverageScore)
                        .orderByDesc(PersonalAgentModelScore::getAttempts));
        scores.forEach(score -> score.setCalibratedScore(calibratedScore(score)));
        scores.sort((left, right) -> {
            int byScore = right.getCalibratedScore().compareTo(left.getCalibratedScore());
            if (byScore != 0) {
                return byScore;
            }
            return Integer.compare(
                    right.getAttempts() == null ? 0 : right.getAttempts(),
                    left.getAttempts() == null ? 0 : left.getAttempts());
        });
        return PersonalAgentCollaborationOverviewDto.builder()
                .deliberations(runs)
                .candidates(candidates)
                .verifications(verifications)
                .modelScores(scores)
                .build();
    }

    public List<Map<String, Object>> recommendations(
            String uid, Integer botId, String domain) {
        authorizationService.requireEnabledBot(uid, botId);
        List<PersonalAgentModelScore> scores = modelScoreMapper.selectList(
                new LambdaQueryWrapper<PersonalAgentModelScore>()
                        .eq(PersonalAgentModelScore::getUid, uid)
                        .eq(PersonalAgentModelScore::getBotId, botId)
                        .eq(PersonalAgentModelScore::getDomain, normalizeDomain(domain))
                        .orderByDesc(PersonalAgentModelScore::getAttempts)
                        .last("LIMIT 20"));
        return scores.stream()
                .map(score -> {
                    int attempts = score.getAttempts() == null ? 0 : score.getAttempts();
                    BigDecimal calibrated = calibratedScore(score);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("sourceBotId", score.getSourceBotId());
                    item.put("sourceName", score.getSourceName());
                    item.put("modelKey", score.getModelKey());
                    item.put("attempts", attempts);
                    item.put("observedAverage", score.getAverageScore());
                    item.put("calibratedScore", calibrated);
                    return item;
                })
                .sorted((left, right) -> ((BigDecimal) right.get("calibratedScore"))
                        .compareTo((BigDecimal) left.get("calibratedScore")))
                .limit(5)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public void recordOutcome(
            String uid, Integer botId, Long decisionId, String result, Integer rating) {
        if ("UNKNOWN".equals(result)) {
            return;
        }
        PersonalAgentDeliberation run = deliberationMapper.selectOne(scopeRun(uid, botId)
                .eq(PersonalAgentDeliberation::getDecisionId, decisionId)
                .last("LIMIT 1"));
        if (run == null || run.getSelectedCandidateId() == null) {
            return;
        }
        PersonalAgentCandidate candidate = requireCandidate(
                uid, botId, run.getId(), run.getSelectedCandidateId());
        BigDecimal score = outcomeScore(result, rating);
        updateModelScore(run, candidate, result, score);
    }

    private void updateModelScore(
            PersonalAgentDeliberation run,
            PersonalAgentCandidate candidate,
            String result,
            BigDecimal score) {
        int rows = modelScoreMapper.upsertOutcome(
                run.getUid(),
                run.getBotId(),
                candidate.getSourceBotId(),
                candidate.getSourceName(),
                StringUtils.defaultString(candidate.getModelKey()),
                run.getDomain(),
                score,
                result,
                "POSITIVE".equals(result) ? 1 : 0,
                "NEGATIVE".equals(result) ? 1 : 0);
        if (rows < 1) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }
    }

    private void refreshCounts(PersonalAgentDeliberation run) {
        int candidateCount = Math.toIntExact(candidateMapper.selectCount(
                new LambdaQueryWrapper<PersonalAgentCandidate>()
                        .eq(PersonalAgentCandidate::getUid, run.getUid())
                        .eq(PersonalAgentCandidate::getBotId, run.getBotId())
                        .eq(PersonalAgentCandidate::getDeliberationId, run.getId())));
        List<PersonalAgentVerification> checks = checks(run.getUid(), run.getBotId(), run.getId());
        int verified = (int) checks.stream()
                .filter(check -> "VERIFIED".equals(check.getVerdict()))
                .filter(check -> EVIDENCE_CHECKS.contains(check.getCheckType()))
                .count();
        int conflicts = (int) checks.stream().filter(check -> "CONFLICT".equals(check.getVerdict())).count();
        PersonalAgentDeliberation update = new PersonalAgentDeliberation();
        update.setCandidateCount(candidateCount);
        update.setVerifiedClaimCount(verified);
        update.setConflictCount(conflicts);
        update.setUpdateTime(LocalDateTime.now());
        deliberationMapper.update(update,
                scopeRun(run.getUid(), run.getBotId()).eq(PersonalAgentDeliberation::getId, run.getId()));
    }

    private PersonalAgentDeliberation requireOpenRun(String uid, Integer botId, Long id) {
        return requireRunForUpdate(uid, botId, id, "OPEN");
    }

    private PersonalAgentDeliberation requireGatedRun(String uid, Integer botId, Long id) {
        return requireRunForUpdate(uid, botId, id, "GATED");
    }

    private PersonalAgentDeliberation requireRunForUpdate(
            String uid, Integer botId, Long id, String expectedStatus) {
        authorizationService.requireEnabledBot(uid, botId);
        if (id == null) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        PersonalAgentDeliberation run = deliberationMapper.selectOne(scopeRun(uid, botId)
                .eq(PersonalAgentDeliberation::getId, id)
                .last("LIMIT 1 FOR UPDATE"));
        if (run == null) {
            throw new BusinessException(ResponseEnum.DATA_NOT_EXIST);
        }
        if (!expectedStatus.equals(run.getStatus())) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }
        return run;
    }

    private PersonalAgentDeliberation requireRun(String uid, Integer botId, Long id) {
        authorizationService.requireEnabledBot(uid, botId);
        if (id == null) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        PersonalAgentDeliberation run = deliberationMapper.selectOne(scopeRun(uid, botId)
                .eq(PersonalAgentDeliberation::getId, id)
                .last("LIMIT 1"));
        if (run == null) {
            throw new BusinessException(ResponseEnum.DATA_NOT_EXIST);
        }
        return run;
    }

    private PersonalAgentCandidate requireCandidate(
            String uid, Integer botId, Long deliberationId, Long candidateId) {
        PersonalAgentCandidate candidate = candidateMapper.selectOne(
                new LambdaQueryWrapper<PersonalAgentCandidate>()
                        .eq(PersonalAgentCandidate::getId, candidateId)
                        .eq(PersonalAgentCandidate::getUid, uid)
                        .eq(PersonalAgentCandidate::getBotId, botId)
                        .eq(PersonalAgentCandidate::getDeliberationId, deliberationId)
                        .last("LIMIT 1"));
        if (candidate == null) {
            throw new BusinessException(ResponseEnum.DATA_NOT_EXIST);
        }
        return candidate;
    }

    private List<PersonalAgentCandidate> candidates(String uid, Integer botId, Long deliberationId) {
        return candidateMapper.selectList(new LambdaQueryWrapper<PersonalAgentCandidate>()
                .eq(PersonalAgentCandidate::getUid, uid)
                .eq(PersonalAgentCandidate::getBotId, botId)
                .eq(PersonalAgentCandidate::getDeliberationId, deliberationId));
    }

    private List<PersonalAgentVerification> checks(String uid, Integer botId, Long deliberationId) {
        return verificationMapper.selectList(new LambdaQueryWrapper<PersonalAgentVerification>()
                .eq(PersonalAgentVerification::getUid, uid)
                .eq(PersonalAgentVerification::getBotId, botId)
                .eq(PersonalAgentVerification::getDeliberationId, deliberationId));
    }

    private LambdaQueryWrapper<PersonalAgentDeliberation> scopeRun(String uid, Integer botId) {
        return new LambdaQueryWrapper<PersonalAgentDeliberation>()
                .eq(PersonalAgentDeliberation::getUid, uid)
                .eq(PersonalAgentDeliberation::getBotId, botId);
    }

    public String effectiveRisk(String text, String requestedRisk) {
        return maximumRisk(member(requestedRisk, RISKS, "LOW"), inferMinimumRisk(text));
    }

    public boolean requiresCollaboration(String risk) {
        return riskRank(risk) >= riskRank("MEDIUM");
    }

    private Requirements requirements(String risk) {
        return switch (risk) {
            case "MEDIUM" -> new Requirements(2, 1);
            case "HIGH" -> new Requirements(2, 2);
            case "CRITICAL" -> new Requirements(3, 3);
            default -> new Requirements(1, 0);
        };
    }

    private String inferMinimumRisk(String goal) {
        String text = goal.toLowerCase(Locale.ROOT);
        if (containsAny(text, "自杀", "急救", "危及生命", "生产删库", "drop database", "emergency")) {
            return "CRITICAL";
        }
        if (containsAny(text,
                "医疗", "诊断", "法律", "诉讼", "投资", "交易", "转账", "付款", "合同", "凭据", "密钥",
                "部署", "生产环境", "删除数据", "发送邮件", "medical", "legal", "investment", "deploy",
                "production", "credential", "payment")) {
            return "HIGH";
        }
        if (containsAny(text, "选择", "决策", "规划", "方案", "比较", "research", "decision", "plan")) {
            return "MEDIUM";
        }
        return "LOW";
    }

    private boolean criticTaskTargets(String task, PersonalAgentCandidate target) {
        String normalizedTask = StringUtils.lowerCase(StringUtils.normalizeSpace(task));
        String normalizedName = StringUtils.lowerCase(StringUtils.normalizeSpace(target.getSourceName()));
        return StringUtils.isNotBlank(normalizedTask)
                && (normalizedTask.contains("#" + target.getId())
                        || (StringUtils.isNotBlank(normalizedName) && normalizedTask.contains(normalizedName)));
    }

    private boolean evidenceSupportsClaim(String evidence, String claim) {
        String normalizedEvidence = StringUtils.lowerCase(StringUtils.normalizeSpace(evidence));
        String normalizedClaim = StringUtils.lowerCase(StringUtils.normalizeSpace(claim));
        return StringUtils.isNotBlank(normalizedClaim)
                && normalizedClaim.length() >= 4
                && StringUtils.contains(normalizedEvidence, normalizedClaim);
    }

    private boolean containsAny(String text, String... values) {
        for (String value : values) {
            if (text.contains(value)) {
                return true;
            }
        }
        return false;
    }

    private String maximumRisk(String first, String second) {
        return riskRank(first) >= riskRank(second) ? first : second;
    }

    private int riskRank(String risk) {
        if ("CRITICAL".equals(risk))
            return 4;
        if ("HIGH".equals(risk))
            return 3;
        if ("MEDIUM".equals(risk))
            return 2;
        return 1;
    }

    private String normalizeDomain(String value) {
        String normalized = StringUtils.upperCase(StringUtils.trimToEmpty(value))
                .replaceAll("[^A-Z0-9_\\-]", "_");
        return StringUtils.abbreviate(StringUtils.defaultIfBlank(normalized, "GENERAL"), 64);
    }

    private String member(String value, Set<String> allowed, String fallback) {
        String normalized = StringUtils.upperCase(StringUtils.trimToEmpty(value));
        if (StringUtils.isBlank(normalized) && fallback != null) {
            return fallback;
        }
        if (!allowed.contains(normalized)) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        return normalized;
    }

    private BigDecimal calibratedScore(PersonalAgentModelScore score) {
        int attempts = score.getAttempts() == null ? 0 : score.getAttempts();
        BigDecimal cumulative = score.getCumulativeScore() == null
                ? BigDecimal.ZERO
                : score.getCumulativeScore();
        // Four virtual observations at 0.5 prevent one lucky result from dominating routing.
        return cumulative.add(new BigDecimal("2.0"))
                .divide(BigDecimal.valueOf(attempts + 4L), 4, RoundingMode.HALF_UP);
    }

    private BigDecimal outcomeScore(String result, Integer rating) {
        if (rating != null) {
            return BigDecimal.valueOf(Math.max(1, Math.min(5, rating)))
                    .divide(BigDecimal.valueOf(5), 4, RoundingMode.HALF_UP);
        }
        return switch (result) {
            case "POSITIVE" -> BigDecimal.ONE;
            case "MIXED" -> new BigDecimal("0.5000");
            default -> BigDecimal.ZERO;
        };
    }

    private String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private record Requirements(int candidates, int verifications) {}
}
