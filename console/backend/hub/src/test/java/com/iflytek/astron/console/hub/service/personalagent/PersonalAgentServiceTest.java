package com.iflytek.astron.console.hub.service.personalagent;

import com.iflytek.astron.console.commons.exception.BusinessException;
import com.iflytek.astron.console.hub.dto.personalagent.RecordPersonalAgentOutcomeRequest;
import com.iflytek.astron.console.hub.dto.personalagent.SavePersonalAgentProfileRequest;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDecision;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentProfile;
import com.iflytek.astron.console.hub.event.PersonalAgentOutcomeRecordedEvent;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentDecisionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentEvolutionProposalMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentOutcomeMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentPolicyVersionMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentProfileMapper;
import com.iflytek.astron.console.hub.mapper.personalagent.PersonalAgentWorkItemMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonalAgentServiceTest {
    @Mock
    private PersonalAgentAuthorizationService authorization;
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
    private ApplicationEventPublisher eventPublisher;

    @Test
    void staleProfileRevisionIsRejectedBeforeUpdate() {
        PersonalAgentProfile existing = profile(4);
        when(profileMapper.selectOne(any())).thenReturn(existing);
        SavePersonalAgentProfileRequest request = request(3);

        assertThrows(BusinessException.class, () -> service().saveProfile("u1", request));

        verify(profileMapper, never()).update(any(), any());
    }

    @Test
    void concurrentProfileUpdateIsRejectedWhenRevisionPredicateLoses() {
        PersonalAgentProfile existing = profile(4);
        when(profileMapper.selectOne(any())).thenReturn(existing);
        when(profileMapper.update(any(), any())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service().saveProfile("u1", request(4)));
    }

    @Test
    void successfulProfileUpdateAdvancesExactlyOneRevision() {
        PersonalAgentProfile existing = profile(4);
        when(profileMapper.selectOne(any())).thenReturn(existing);
        when(profileMapper.update(any(), any())).thenReturn(1);

        PersonalAgentProfile result = service().saveProfile("u1", request(4));

        assertEquals(5, result.getRevision());
    }

    @Test
    void concurrentFirstInsertReturnsConflict() {
        when(profileMapper.selectOne(any())).thenReturn(null);
        when(profileMapper.insert(any(PersonalAgentProfile.class)))
                .thenThrow(new DuplicateKeyException("scope"));

        assertThrows(BusinessException.class, () -> service().saveProfile("u1", request(0)));
    }

    @Test
    void userRecordedOutcomePublishesModelCalibrationEvent() {
        PersonalAgentDecision decision = new PersonalAgentDecision();
        decision.setId(50L);
        decision.setUid("u1");
        decision.setBotId(7);
        when(decisionMapper.selectOne(any())).thenReturn(decision);
        when(outcomeMapper.insert(any(com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentOutcome.class)))
                .thenReturn(1);
        RecordPersonalAgentOutcomeRequest request = new RecordPersonalAgentOutcomeRequest();
        request.setBotId(7);
        request.setResult("POSITIVE");
        request.setActualOutcome("worked in production");
        request.setRating(5);
        PersonalAgentService service = service();
        service.setEventPublisher(eventPublisher);

        service.recordOutcome("u1", 50L, request, "USER");

        ArgumentCaptor<PersonalAgentOutcomeRecordedEvent> event =
                ArgumentCaptor.forClass(PersonalAgentOutcomeRecordedEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertEquals("u1", event.getValue().uid());
        assertEquals(50L, event.getValue().decisionId());
        assertEquals("POSITIVE", event.getValue().result());
    }

    private PersonalAgentService service() {
        return new PersonalAgentService(authorization, profileMapper, workItemMapper, decisionMapper,
                outcomeMapper, policyMapper, proposalMapper);
    }

    private SavePersonalAgentProfileRequest request(Integer revision) {
        SavePersonalAgentProfileRequest request = new SavePersonalAgentProfileRequest();
        request.setBotId(7);
        request.setRevision(revision);
        request.setPreferredName("User");
        return request;
    }

    private PersonalAgentProfile profile(int revision) {
        PersonalAgentProfile profile = new PersonalAgentProfile();
        profile.setId(1L);
        profile.setUid("u1");
        profile.setBotId(7);
        profile.setRevision(revision);
        return profile;
    }
}
