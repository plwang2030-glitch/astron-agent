package com.iflytek.astron.console.hub.service.personalagent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.iflytek.astron.console.commons.constant.ResponseEnum;
import com.iflytek.astron.console.commons.exception.BusinessException;
import com.iflytek.astron.console.hub.dto.personalagent.CreatePersonalAgentEvolutionProposalRequest;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentEvolutionProposal;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentPolicyVersion;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentEvolutionProposalMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentPolicyVersionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class PersonalAgentEvolutionService {
    private static final Set<String> RISKS = Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL");
    private static final Set<String> REQUESTERS = Set.of("USER", "AGENT", "SYSTEM");

    private final PersonalAgentAuthorizationService authorizationService;
    private final PersonalAgentEvolutionProposalMapper proposalMapper;
    private final PersonalAgentPolicyVersionMapper policyMapper;

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentEvolutionProposal propose(
            String uid, CreatePersonalAgentEvolutionProposalRequest request, String actor) {
        authorizationService.requireEnabledBot(uid, request.getBotId());
        PersonalAgentPolicyVersion active = activePolicy(uid, request.getBotId());
        String candidate = PersonalAgentJson.requiredObject(request.getCandidatePolicyJson());
        if (candidate.length() > 3_000) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        String hash = hash(candidate);
        PersonalAgentEvolutionProposal existing = proposalMapper.selectOne(
                new LambdaQueryWrapper<PersonalAgentEvolutionProposal>()
                        .eq(PersonalAgentEvolutionProposal::getUid, uid)
                        .eq(PersonalAgentEvolutionProposal::getBotId, request.getBotId())
                        .eq(PersonalAgentEvolutionProposal::getCandidateHash, hash)
                        .eq(PersonalAgentEvolutionProposal::getStatus, "PENDING")
                        .last("LIMIT 1"));
        if (existing != null) {
            return existing;
        }

        LocalDateTime now = LocalDateTime.now();
        PersonalAgentEvolutionProposal proposal = new PersonalAgentEvolutionProposal();
        proposal.setUid(uid);
        proposal.setBotId(request.getBotId());
        proposal.setBasePolicyVersion(active == null ? 0 : active.getVersion());
        proposal.setCandidatePolicyJson(candidate);
        proposal.setDiffJson(PersonalAgentJson.optional(request.getDiffJson()));
        proposal.setEvidenceJson(PersonalAgentJson.optional(request.getEvidenceJson()));
        proposal.setRationale(request.getRationale().trim());
        proposal.setCandidateHash(hash);
        proposal.setRiskLevel(member(request.getRiskLevel(), RISKS, "LOW"));
        proposal.setStatus("PENDING");
        proposal.setRequester(member(actor, REQUESTERS, null));
        proposal.setCreateTime(now);
        proposal.setUpdateTime(now);
        try {
            proposalMapper.insert(proposal);
            return proposal;
        } catch (DuplicateKeyException e) {
            PersonalAgentEvolutionProposal duplicate = proposalMapper.selectOne(
                    new LambdaQueryWrapper<PersonalAgentEvolutionProposal>()
                            .eq(PersonalAgentEvolutionProposal::getUid, uid)
                            .eq(PersonalAgentEvolutionProposal::getBotId, request.getBotId())
                            .eq(PersonalAgentEvolutionProposal::getCandidateHash, hash)
                            .eq(PersonalAgentEvolutionProposal::getStatus, "PENDING")
                            .last("LIMIT 1"));
            if (duplicate != null) {
                return duplicate;
            }
            throw e;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentPolicyVersion approve(
            String uid, Integer botId, Long proposalId, String comment) {
        authorizationService.requireEnabledBot(uid, botId);
        if (StringUtils.isBlank(comment)) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        PersonalAgentEvolutionProposal proposal = requirePending(uid, botId, proposalId);
        PersonalAgentPolicyVersion active = activePolicy(uid, botId);
        int currentVersion = active == null ? 0 : active.getVersion();
        if (proposal.getBasePolicyVersion() == null || proposal.getBasePolicyVersion() != currentVersion) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }

        LocalDateTime now = LocalDateTime.now();
        PersonalAgentEvolutionProposal proposalUpdate = new PersonalAgentEvolutionProposal();
        proposalUpdate.setStatus("APPLIED");
        proposalUpdate.setReviewerUid(uid);
        proposalUpdate.setReviewComment(StringUtils.abbreviate(StringUtils.trimToNull(comment), 1000));
        proposalUpdate.setReviewedAt(now);
        proposalUpdate.setUpdateTime(now);
        int proposalRows = proposalMapper.update(proposalUpdate,
                new LambdaUpdateWrapper<PersonalAgentEvolutionProposal>()
                        .eq(PersonalAgentEvolutionProposal::getId, proposalId)
                        .eq(PersonalAgentEvolutionProposal::getUid, uid)
                        .eq(PersonalAgentEvolutionProposal::getBotId, botId)
                        .eq(PersonalAgentEvolutionProposal::getStatus, "PENDING"));
        if (proposalRows != 1) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }

        if (active != null) {
            PersonalAgentPolicyVersion retire = new PersonalAgentPolicyVersion();
            retire.setStatus("RETIRED");
            int retired = policyMapper.update(retire, new LambdaUpdateWrapper<PersonalAgentPolicyVersion>()
                    .eq(PersonalAgentPolicyVersion::getId, active.getId())
                    .eq(PersonalAgentPolicyVersion::getUid, uid)
                    .eq(PersonalAgentPolicyVersion::getBotId, botId)
                    .eq(PersonalAgentPolicyVersion::getStatus, "ACTIVE"));
            if (retired != 1) {
                throw new BusinessException(ResponseEnum.OPERATION_FAILED);
            }
        }

        PersonalAgentPolicyVersion next = new PersonalAgentPolicyVersion();
        next.setUid(uid);
        next.setBotId(botId);
        next.setVersion(currentVersion + 1);
        next.setParentVersion(active == null ? null : active.getVersion());
        next.setPolicyJson(proposal.getCandidatePolicyJson());
        next.setRationale(proposal.getRationale());
        next.setSource("USER_APPROVED");
        next.setProposalId(proposalId);
        next.setStatus("ACTIVE");
        next.setCreateTime(now);
        policyMapper.insert(next);
        log.info("Personal Agent policy approved, uid={}, botId={}, proposalId={}, version={}",
                uid, botId, proposalId, next.getVersion());
        return next;
    }

    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentEvolutionProposal reject(
            String uid, Integer botId, Long proposalId, String comment) {
        authorizationService.requireEnabledBot(uid, botId);
        if (StringUtils.isBlank(comment)) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        requirePending(uid, botId, proposalId);
        LocalDateTime now = LocalDateTime.now();
        PersonalAgentEvolutionProposal update = new PersonalAgentEvolutionProposal();
        update.setStatus("REJECTED");
        update.setReviewerUid(uid);
        update.setReviewComment(StringUtils.abbreviate(StringUtils.trimToNull(comment), 1000));
        update.setReviewedAt(now);
        update.setUpdateTime(now);
        int rows = proposalMapper.update(update, new LambdaUpdateWrapper<PersonalAgentEvolutionProposal>()
                .eq(PersonalAgentEvolutionProposal::getId, proposalId)
                .eq(PersonalAgentEvolutionProposal::getUid, uid)
                .eq(PersonalAgentEvolutionProposal::getBotId, botId)
                .eq(PersonalAgentEvolutionProposal::getStatus, "PENDING"));
        if (rows != 1) {
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        }
        update.setId(proposalId);
        update.setUid(uid);
        update.setBotId(botId);
        return update;
    }

    private PersonalAgentEvolutionProposal requirePending(String uid, Integer botId, Long proposalId) {
        if (proposalId == null) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        PersonalAgentEvolutionProposal proposal = proposalMapper.selectOne(
                new LambdaQueryWrapper<PersonalAgentEvolutionProposal>()
                        .eq(PersonalAgentEvolutionProposal::getId, proposalId)
                        .eq(PersonalAgentEvolutionProposal::getUid, uid)
                        .eq(PersonalAgentEvolutionProposal::getBotId, botId)
                        .eq(PersonalAgentEvolutionProposal::getStatus, "PENDING")
                        .last("LIMIT 1"));
        if (proposal == null) {
            throw new BusinessException(ResponseEnum.DATA_NOT_EXIST);
        }
        return proposal;
    }

    private PersonalAgentPolicyVersion activePolicy(String uid, Integer botId) {
        return policyMapper.selectOne(new LambdaQueryWrapper<PersonalAgentPolicyVersion>()
                .eq(PersonalAgentPolicyVersion::getUid, uid)
                .eq(PersonalAgentPolicyVersion::getBotId, botId)
                .eq(PersonalAgentPolicyVersion::getStatus, "ACTIVE")
                .last("LIMIT 1"));
    }

    private String member(String value, Set<String> allowed, String fallback) {
        String normalized = StringUtils.upperCase(StringUtils.trimToEmpty(value));
        if (StringUtils.isBlank(normalized)) {
            return fallback;
        }
        if (!allowed.contains(normalized)) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        return normalized;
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
}
