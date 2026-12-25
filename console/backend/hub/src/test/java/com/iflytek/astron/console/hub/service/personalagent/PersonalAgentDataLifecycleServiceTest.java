package com.iflytek.astron.console.hub.service.personalagent;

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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonalAgentDataLifecycleServiceTest {
    @Mock
    private PersonalAgentProfileMapper profileMapper;
    @Mock
    private PersonalAgentWorkItemMapper workItemMapper;
    @Mock
    private PersonalAgentDecisionMapper decisionMapper;
    @Mock
    private PersonalAgentOutcomeMapper outcomeMapper;
    @Mock
    private PersonalAgentPolicyVersionMapper policyMapper;
    @Mock
    private PersonalAgentEvolutionProposalMapper proposalMapper;
    @Mock
    private PersonalAgentDeliberationMapper deliberationMapper;
    @Mock
    private PersonalAgentCandidateMapper candidateMapper;
    @Mock
    private PersonalAgentVerificationMapper verificationMapper;
    @Mock
    private PersonalAgentModelScoreMapper modelScoreMapper;

    @Test
    void purgeDeletesEveryStructuredPersonalAgentTable() {
        when(profileMapper.delete(any())).thenReturn(1);
        when(workItemMapper.delete(any())).thenReturn(2);
        when(decisionMapper.delete(any())).thenReturn(3);
        when(outcomeMapper.delete(any())).thenReturn(4);
        when(policyMapper.delete(any())).thenReturn(5);
        when(proposalMapper.delete(any())).thenReturn(6);
        when(deliberationMapper.delete(any())).thenReturn(7);
        when(candidateMapper.delete(any())).thenReturn(8);
        when(verificationMapper.delete(any())).thenReturn(9);
        when(modelScoreMapper.delete(any())).thenReturn(10);
        PersonalAgentDataLifecycleService service = new PersonalAgentDataLifecycleService(
                profileMapper, workItemMapper, decisionMapper, outcomeMapper, policyMapper, proposalMapper,
                deliberationMapper, candidateMapper, verificationMapper, modelScoreMapper);

        assertEquals(55, service.purgeBot("u1", 7));

        verify(profileMapper).delete(any());
        verify(workItemMapper).delete(any());
        verify(decisionMapper).delete(any());
        verify(outcomeMapper).delete(any());
        verify(policyMapper).delete(any());
        verify(proposalMapper).delete(any());
        verify(deliberationMapper).delete(any());
        verify(candidateMapper).delete(any());
        verify(verificationMapper).delete(any());
        verify(modelScoreMapper).delete(any());
    }
}
