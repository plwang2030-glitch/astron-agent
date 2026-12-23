package com.iflytek.astron.console.hub.service.personalagent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDecision;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentEvolutionProposal;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentOutcome;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentPolicyVersion;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentProfile;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentWorkItem;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentDecisionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentEvolutionProposalMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentOutcomeMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentPolicyVersionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentProfileMapper;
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

    /** Permanently erases all structured Personal Agent data in the authenticated user/bot scope. */
    @Transactional(rollbackFor = Exception.class)
    public int purgeBot(String uid, Integer botId) {
        int deleted = 0;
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
