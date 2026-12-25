package com.iflytek.astron.console.hub.service.personalagent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.iflytek.astron.console.commons.constant.ResponseEnum;
import com.iflytek.astron.console.commons.exception.BusinessException;
import com.iflytek.astron.console.hub.dto.personalagent.PersonalAgentOverviewDto;
import com.iflytek.astron.console.hub.dto.personalagent.RecordPersonalAgentDecisionRequest;
import com.iflytek.astron.console.hub.dto.personalagent.RecordPersonalAgentOutcomeRequest;
import com.iflytek.astron.console.hub.dto.personalagent.SavePersonalAgentProfileRequest;
import com.iflytek.astron.console.hub.dto.personalagent.SavePersonalAgentWorkItemRequest;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDecision;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentEvolutionProposal;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentOutcome;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentPolicyVersion;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentProfile;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentWorkItem;
import com.iflytek.astron.console.hub.event.PersonalAgentOutcomeRecordedEvent;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentDecisionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentEvolutionProposalMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentOutcomeMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentPolicyVersionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentProfileMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentWorkItemMapper;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class PersonalAgentService {
    private static final Set<String> ITEM_TYPES = Set.of("GOAL", "TASK");
    private static final Set<String> ITEM_STATUSES = Set.of("ACTIVE", "PAUSED", "COMPLETED", "CANCELLED");
    private static final Set<String> DECISION_STATUSES = Set.of("OPEN", "CHOSEN", "CLOSED");
    private static final Set<String> RISKS = Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL");
    private static final Set<String> OUTCOMES = Set.of("POSITIVE", "MIXED", "NEGATIVE", "UNKNOWN");
    private static final Set<String> SOURCES = Set.of("USER", "AGENT", "IMPORT", "SYSTEM");

    private final PersonalAgentAuthorizationService authorizationService;
    private final PersonalAgentProfileMapper profileMapper;
    private final PersonalAgentWorkItemMapper workItemMapper;
    private final PersonalAgentDecisionMapper decisionMapper;
    private final PersonalAgentOutcomeMapper outcomeMapper;
    private final PersonalAgentPolicyVersionMapper policyMapper;
    private final PersonalAgentEvolutionProposalMapper proposalMapper;
    private ApplicationEventPublisher eventPublisher;

    @Autowired(required = false)
    public void setEventPublisher(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    public PersonalAgentOverviewDto overview(String uid, Integer botId) {
        authorizationService.requireEnabledBot(uid, botId);
        return PersonalAgentOverviewDto.builder()
                .profile(findProfile(uid, botId))
                .workItems(workItemMapper.selectList(scopeWork(uid, botId)
                        .orderByAsc(PersonalAgentWorkItem::getStatus)
                        .orderByAsc(PersonalAgentWorkItem::getPriority)
                        .orderByDesc(PersonalAgentWorkItem::getUpdateTime)
                        .last("LIMIT 200")))
                .decisions(decisionMapper.selectList(scopeDecision(uid, botId)
                        .orderByDesc(PersonalAgentDecision::getCreateTime)
                        .last("LIMIT 100")))
                .outcomes(outcomeMapper.selectList(new LambdaQueryWrapper<PersonalAgentOutcome>()
                        .eq(PersonalAgentOutcome::getUid, uid)
                        .eq(PersonalAgentOutcome::getBotId, botId)
                        .orderByDesc(PersonalAgentOutcome::getEvaluatedAt)
                        .last("LIMIT 100")))
                .activePolicy(activePolicy(uid, botId))
                .proposals(proposalMapper.selectList(new LambdaQueryWrapper<PersonalAgentEvolutionProposal>()
                        .eq(PersonalAgentEvolutionProposal::getUid, uid)
                        .eq(PersonalAgentEvolutionProposal::getBotId, botId)
                        .orderByDesc(PersonalAgentEvolutionProposal::getCreateTime)
                        .last("LIMIT 100")))
                .build();
    }

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentProfile saveProfile(String uid, SavePersonalAgentProfileRequest request) {
        authorizationService.requireEnabledBot(uid, request.getBotId());
        LocalDateTime now = LocalDateTime.now();
        PersonalAgentProfile profile = findProfile(uid, request.getBotId());
        boolean insert = profile == null;
        int currentRevision = insert || profile.getRevision() == null ? 0 : profile.getRevision();
        Integer expectedRevision = request.getRevision();
        if ((insert && expectedRevision != null && expectedRevision != 0)
                || (!insert && !Integer.valueOf(currentRevision).equals(expectedRevision))) {
            throw new BusinessException(ResponseEnum.CONFLICT);
        }
        if (insert) {
            profile = new PersonalAgentProfile();
            profile.setUid(uid);
            profile.setBotId(request.getBotId());
            profile.setCreateTime(now);
        }
        profile.setRevision(currentRevision + 1);
        profile.setPreferredName(StringUtils.trimToNull(request.getPreferredName()));
        profile.setLocale(StringUtils.trimToNull(request.getLocale()));
        profile.setTimezone(StringUtils.trimToNull(request.getTimezone()));
        profile.setCommunicationStyle(StringUtils.trimToNull(request.getCommunicationStyle()));
        profile.setValuesJson(PersonalAgentJson.optional(request.getValuesJson()));
        profile.setPreferencesJson(PersonalAgentJson.optional(request.getPreferencesJson()));
        profile.setConstraintsJson(PersonalAgentJson.optional(request.getConstraintsJson()));
        profile.setReviewCadence(StringUtils.trimToNull(request.getReviewCadence()));
        profile.setUpdateTime(now);
        if (insert) {
            try {
                profileMapper.insert(profile);
            } catch (DuplicateKeyException e) {
                throw new BusinessException(ResponseEnum.CONFLICT);
            }
        } else {
            int rows = profileMapper.update(profile, new LambdaUpdateWrapper<PersonalAgentProfile>()
                    .eq(PersonalAgentProfile::getId, profile.getId())
                    .eq(PersonalAgentProfile::getUid, uid)
                    .eq(PersonalAgentProfile::getBotId, request.getBotId())
                    .eq(PersonalAgentProfile::getRevision, currentRevision));
            if (rows != 1) {
                throw new BusinessException(ResponseEnum.CONFLICT);
            }
        }
        return profile;
    }

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentWorkItem saveWorkItem(
            String uid, Long id, SavePersonalAgentWorkItemRequest request, String actor) {
        authorizationService.requireEnabledBot(uid, request.getBotId());
        String type = member(request.getItemType(), ITEM_TYPES, null);
        String status = member(request.getStatus(), ITEM_STATUSES, "ACTIVE");
        String source = member(actor, SOURCES, null);
        if (request.getParentId() != null) {
            PersonalAgentWorkItem parent = requireWorkItem(uid, request.getBotId(), request.getParentId());
            if (!"GOAL".equals(parent.getItemType()) || request.getParentId().equals(id)) {
                throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
            }
        }
        LocalDateTime now = LocalDateTime.now();
        PersonalAgentWorkItem item = id == null ? new PersonalAgentWorkItem() : requireWorkItem(uid, request.getBotId(), id);
        if (id == null) {
            item.setUid(uid);
            item.setBotId(request.getBotId());
            item.setCreateTime(now);
        }
        item.setParentId(request.getParentId());
        item.setItemType(type);
        item.setTitle(request.getTitle().trim());
        item.setDescription(StringUtils.trimToNull(request.getDescription()));
        item.setSuccessCriteria(StringUtils.trimToNull(request.getSuccessCriteria()));
        item.setStatus(status);
        item.setPriority(request.getPriority() == null ? 3 : request.getPriority());
        item.setDueAt(request.getDueAt());
        item.setSource(source);
        item.setUpdateTime(now);
        if (id == null) {
            workItemMapper.insert(item);
        } else {
            int rows = workItemMapper.update(item, scopeWork(uid, request.getBotId()).eq(PersonalAgentWorkItem::getId, id));
            if (rows != 1) {
                throw new BusinessException(ResponseEnum.OPERATION_FAILED);
            }
        }
        return item;
    }

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentDecision recordDecision(
            String uid, RecordPersonalAgentDecisionRequest request, String actor) {
        authorizationService.requireEnabledBot(uid, request.getBotId());
        if (request.getWorkItemId() != null) {
            requireWorkItem(uid, request.getBotId(), request.getWorkItemId());
        }
        LocalDateTime now = LocalDateTime.now();
        PersonalAgentDecision decision = new PersonalAgentDecision();
        decision.setUid(uid);
        decision.setBotId(request.getBotId());
        decision.setWorkItemId(request.getWorkItemId());
        decision.setQuestion(request.getQuestion().trim());
        decision.setRecommendation(request.getRecommendation().trim());
        decision.setChosenOption(StringUtils.trimToNull(request.getChosenOption()));
        decision.setRationale(StringUtils.trimToNull(request.getRationale()));
        decision.setEvidenceJson(PersonalAgentJson.optional(request.getEvidenceJson()));
        decision.setConfidence(request.getConfidence());
        decision.setRiskLevel(member(request.getRiskLevel(), RISKS, "LOW"));
        decision.setStatus(member(request.getStatus(), DECISION_STATUSES, "OPEN"));
        decision.setFollowUpAt(request.getFollowUpAt());
        decision.setSource(member(actor, SOURCES, null));
        decision.setCreateTime(now);
        decision.setUpdateTime(now);
        decisionMapper.insert(decision);
        return decision;
    }

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentOutcome recordOutcome(
            String uid, Long decisionId, RecordPersonalAgentOutcomeRequest request, String actor) {
        authorizationService.requireEnabledBot(uid, request.getBotId());
        PersonalAgentDecision decision = requireDecision(uid, request.getBotId(), decisionId);
        PersonalAgentOutcome outcome = new PersonalAgentOutcome();
        outcome.setUid(uid);
        outcome.setBotId(request.getBotId());
        outcome.setDecisionId(decisionId);
        outcome.setResult(member(request.getResult(), OUTCOMES, null));
        outcome.setActualOutcome(request.getActualOutcome().trim());
        outcome.setEvidenceJson(PersonalAgentJson.optional(request.getEvidenceJson()));
        outcome.setRating(request.getRating());
        outcome.setEvaluatedBy(member(actor, Set.of("USER", "AGENT", "SYSTEM"), null));
        outcome.setEvaluatedAt(LocalDateTime.now());
        outcome.setCreateTime(LocalDateTime.now());
        try {
            outcomeMapper.insert(outcome);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }
        decision.setStatus("CLOSED");
        decision.setUpdateTime(LocalDateTime.now());
        decisionMapper.update(decision, scopeDecision(uid, request.getBotId())
                .eq(PersonalAgentDecision::getId, decisionId));
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new PersonalAgentOutcomeRecordedEvent(
                    uid, request.getBotId(), decisionId, outcome.getResult(), outcome.getRating()));
        }
        return outcome;
    }

    public PersonalAgentProfile findProfile(String uid, Integer botId) {
        return profileMapper.selectOne(new LambdaQueryWrapper<PersonalAgentProfile>()
                .eq(PersonalAgentProfile::getUid, uid)
                .eq(PersonalAgentProfile::getBotId, botId)
                .last("LIMIT 1"));
    }

    public PersonalAgentPolicyVersion activePolicy(String uid, Integer botId) {
        return policyMapper.selectOne(new LambdaQueryWrapper<PersonalAgentPolicyVersion>()
                .eq(PersonalAgentPolicyVersion::getUid, uid)
                .eq(PersonalAgentPolicyVersion::getBotId, botId)
                .eq(PersonalAgentPolicyVersion::getStatus, "ACTIVE")
                .last("LIMIT 1"));
    }

    private PersonalAgentWorkItem requireWorkItem(String uid, Integer botId, Long id) {
        PersonalAgentWorkItem item = workItemMapper.selectOne(scopeWork(uid, botId)
                .eq(PersonalAgentWorkItem::getId, id)
                .last("LIMIT 1"));
        if (item == null) {
            throw new BusinessException(ResponseEnum.DATA_NOT_EXIST);
        }
        return item;
    }

    private PersonalAgentDecision requireDecision(String uid, Integer botId, Long id) {
        PersonalAgentDecision decision = decisionMapper.selectOne(scopeDecision(uid, botId)
                .eq(PersonalAgentDecision::getId, id)
                .last("LIMIT 1"));
        if (decision == null) {
            throw new BusinessException(ResponseEnum.DATA_NOT_EXIST);
        }
        return decision;
    }

    private LambdaQueryWrapper<PersonalAgentWorkItem> scopeWork(String uid, Integer botId) {
        return new LambdaQueryWrapper<PersonalAgentWorkItem>()
                .eq(PersonalAgentWorkItem::getUid, uid)
                .eq(PersonalAgentWorkItem::getBotId, botId);
    }

    private LambdaQueryWrapper<PersonalAgentDecision> scopeDecision(String uid, Integer botId) {
        return new LambdaQueryWrapper<PersonalAgentDecision>()
                .eq(PersonalAgentDecision::getUid, uid)
                .eq(PersonalAgentDecision::getBotId, botId);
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
}
