package com.iflytek.astron.console.hub.service.personalagent;

import com.iflytek.astron.console.commons.exception.BusinessException;
import com.iflytek.astron.console.hub.dto.personalagent.CreatePersonalAgentEvolutionProposalRequest;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentEvolutionProposal;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentPolicyVersion;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentEvolutionProposalMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentPolicyVersionMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonalAgentEvolutionServiceTest {
    @Mock
    private PersonalAgentAuthorizationService authorization;
    @Mock
    private PersonalAgentEvolutionProposalMapper proposalMapper;
    @Mock
    private PersonalAgentPolicyVersionMapper policyMapper;

    @Test
    void approvalCreatesNextImmutablePolicyVersion() {
        PersonalAgentEvolutionProposal proposal = proposal(3);
        PersonalAgentPolicyVersion active = policy(3);
        when(proposalMapper.selectOne(any())).thenReturn(proposal);
        when(policyMapper.selectOne(any())).thenReturn(active);
        when(proposalMapper.update(any(), any())).thenReturn(1);
        when(policyMapper.update(any(), any())).thenReturn(1);
        PersonalAgentEvolutionService service = service();

        PersonalAgentPolicyVersion result = service.approve("u1", 7, 11L, "verified");

        ArgumentCaptor<PersonalAgentPolicyVersion> inserted = ArgumentCaptor.forClass(PersonalAgentPolicyVersion.class);
        verify(policyMapper).insert(inserted.capture());
        assertEquals(4, inserted.getValue().getVersion());
        assertEquals(3, inserted.getValue().getParentVersion());
        assertEquals("ACTIVE", inserted.getValue().getStatus());
        assertEquals("{\"answerStyle\":\"concise\"}", result.getPolicyJson());
    }

    @Test
    void staleProposalCannotReplaceCurrentPolicy() {
        when(proposalMapper.selectOne(any())).thenReturn(proposal(2));
        when(policyMapper.selectOne(any())).thenReturn(policy(3));
        PersonalAgentEvolutionService service = service();

        assertThrows(BusinessException.class, () -> service.approve("u1", 7, 11L, "reviewed"));

        verify(proposalMapper, never()).update(any(), any());
        verify(policyMapper, never()).insert(any(PersonalAgentPolicyVersion.class));
    }

    @Test
    void concurrentApprovalLoserCannotCreateAnotherPolicyVersion() {
        when(proposalMapper.selectOne(any())).thenReturn(proposal(3));
        when(policyMapper.selectOne(any())).thenReturn(policy(3));
        when(proposalMapper.update(any(), any())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service().approve("u1", 7, 11L, "reviewed"));

        verify(policyMapper, never()).insert(any(PersonalAgentPolicyVersion.class));
    }

    @Test
    void oversizedPolicyCannotBypassRuntimeContextBudget() {
        CreatePersonalAgentEvolutionProposalRequest request = new CreatePersonalAgentEvolutionProposalRequest();
        request.setBotId(7);
        request.setCandidatePolicyJson("{\"rule\":\"" + "x".repeat(3_000) + "\"}");
        request.setRationale("too large");

        assertThrows(BusinessException.class, () -> service().propose("u1", request, "USER"));

        verify(proposalMapper, never()).insert(any(PersonalAgentEvolutionProposal.class));
    }

    private PersonalAgentEvolutionService service() {
        return new PersonalAgentEvolutionService(authorization, proposalMapper, policyMapper);
    }

    private PersonalAgentEvolutionProposal proposal(int baseVersion) {
        PersonalAgentEvolutionProposal proposal = new PersonalAgentEvolutionProposal();
        proposal.setId(11L);
        proposal.setUid("u1");
        proposal.setBotId(7);
        proposal.setBasePolicyVersion(baseVersion);
        proposal.setCandidatePolicyJson("{\"answerStyle\":\"concise\"}");
        proposal.setRationale("Observed better outcomes");
        proposal.setStatus("PENDING");
        return proposal;
    }

    private PersonalAgentPolicyVersion policy(int version) {
        PersonalAgentPolicyVersion policy = new PersonalAgentPolicyVersion();
        policy.setId(5L);
        policy.setUid("u1");
        policy.setBotId(7);
        policy.setVersion(version);
        policy.setStatus("ACTIVE");
        return policy;
    }
}
