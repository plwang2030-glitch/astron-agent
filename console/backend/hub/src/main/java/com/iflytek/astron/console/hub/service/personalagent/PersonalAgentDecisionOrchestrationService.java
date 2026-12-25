package com.iflytek.astron.console.hub.service.personalagent;

import com.iflytek.astron.console.hub.dto.personalagent.RecordPersonalAgentDecisionRequest;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDecision;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PersonalAgentDecisionOrchestrationService {
    private final PersonalAgentService personalAgentService;
    private final PersonalAgentCollaborationService collaborationService;

    /**
     * Decision insert and gate finalization share one transaction; either both commit or both roll
     * back.
     */
    @Transactional(rollbackFor = Exception.class)
    public PersonalAgentDecision recordGatedDecision(
            String uid,
            RecordPersonalAgentDecisionRequest request,
            Long deliberationId,
            Long selectedCandidateId) {
        PersonalAgentDecision decision = personalAgentService.recordDecision(uid, request, "AGENT");
        collaborationService.linkDecision(
                uid, request.getBotId(), deliberationId, decision.getId(), selectedCandidateId);
        return decision;
    }
}
