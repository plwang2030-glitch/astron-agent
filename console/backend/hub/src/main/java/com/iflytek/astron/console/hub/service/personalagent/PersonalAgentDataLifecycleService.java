package com.iflytek.astron.console.hub.service.personalagent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentCandidate;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDecision;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDeliberation;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentEvolutionProposal;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentModelScore;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentOutcome;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentPolicyVersion;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentProfile;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentVerification;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentWorkItem;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PersonalAgentDataLifecycleService {
    private final PersonalAgentProfileMapper profileMapper;
    private final PersonalAgentWorkItemMapper workItemMapper;
    private final PersonalAgentDecisionMapper decisionMapper;
    private final PersonalAgentOutcomeMapper outcomeMapper;
    private final PersonalAgentPolicyVersionMapper policyMapper;
    private final PersonalAgentEvolutionProposalMapper proposalMapper;
    private final PersonalAgentDeliberationMapper deliberationMapper;
    private final PersonalAgentCandidateMapper candidateMapper;
    private final PersonalAgentVerificationMapper verificationMapper;
    private final PersonalAgentModelScoreMapper modelScoreMapper;

    /** Permanently erases all structured Personal Agent data in the authenticated user/bot scope. */
    @Transactional(rollbackFor = Exception.class)
    public int purgeBot(String uid, Integer botId) {
        int deleted = 0;
        deleted += verificationMapper.delete(new LambdaQueryWrapper<PersonalAgentVerification>()
                .eq(PersonalAgentVerification::getUid, uid)
                .eq(PersonalAgentVerification::getBotId, botId));
        deleted += candidateMapper.delete(new LambdaQueryWrapper<PersonalAgentCandidate>()
                .eq(PersonalAgentCandidate::getUid, uid)
                .eq(PersonalAgentCandidate::getBotId, botId));
        deleted += modelScoreMapper.delete(new LambdaQueryWrapper<PersonalAgentModelScore>()
                .eq(PersonalAgentModelScore::getUid, uid)
                .eq(PersonalAgentModelScore::getBotId, botId));
        deleted += deliberationMapper.delete(new LambdaQueryWrapper<PersonalAgentDeliberation>()
                .eq(PersonalAgentDeliberation::getUid, uid)
                .eq(PersonalAgentDeliberation::getBotId, botId));
        deleted += outcomeMapper.delete(new LambdaQueryWrapper<PersonalAgentOutcome>()
                .eq(PersonalAgentOutcome::getUid, uid)
                .eq(PersonalAgentOutcome::getBotId, botId));
        deleted += decisionMapper.delete(new LambdaQueryWrapper<PersonalAgentDecision>()
                .eq(PersonalAgentDecision::getUid, uid)
                .eq(PersonalAgentDecision::getBotId, botId));
        deleted += workItemMapper.delete(new LambdaQueryWrapper<PersonalAgentWorkItem>()
                .eq(PersonalAgentWorkItem::getUid, uid)
                .eq(PersonalAgentWorkItem::getBotId, botId));
        deleted += proposalMapper.delete(new LambdaQueryWrapper<PersonalAgentEvolutionProposal>()
                .eq(PersonalAgentEvolutionProposal::getUid, uid)
                .eq(PersonalAgentEvolutionProposal::getBotId, botId));
        deleted += policyMapper.delete(new LambdaQueryWrapper<PersonalAgentPolicyVersion>()
                .eq(PersonalAgentPolicyVersion::getUid, uid)
                .eq(PersonalAgentPolicyVersion::getBotId, botId));
        deleted += profileMapper.delete(new LambdaQueryWrapper<PersonalAgentProfile>()
                .eq(PersonalAgentProfile::getUid, uid)
                .eq(PersonalAgentProfile::getBotId, botId));
        log.info("Personal Agent data purged, uid={}, botId={}, rows={}", uid, botId, deleted);
        return deleted;
    }
}
