package com.iflytek.astron.console.hub.controller.personalagent;

import com.iflytek.astron.console.commons.util.RequestContextUtil;
import com.iflytek.astron.console.hub.dto.personalagent.SavePersonalAgentProfileRequest;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentProfile;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentAuthorizationService;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentCollaborationService;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentDataLifecycleService;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentEvolutionService;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonalAgentControllerTest {
    @Mock
    private PersonalAgentAuthorizationService authorizationService;
    @Mock
    private PersonalAgentService personalAgentService;
    @Mock
    private PersonalAgentEvolutionService evolutionService;
    @Mock
    private PersonalAgentDataLifecycleService dataLifecycleService;
    @Mock
    private PersonalAgentCollaborationService collaborationService;
    @InjectMocks
    private PersonalAgentController controller;

    @Test
    void profileUsesAuthenticatedUidAndCarriesExpectedRevision() {
        SavePersonalAgentProfileRequest request = new SavePersonalAgentProfileRequest();
        request.setBotId(7);
        request.setRevision(4);
        PersonalAgentProfile saved = new PersonalAgentProfile();
        saved.setRevision(5);
        when(personalAgentService.saveProfile("u1", request)).thenReturn(saved);

        try (MockedStatic<RequestContextUtil> context = mockStatic(RequestContextUtil.class)) {
            context.when(RequestContextUtil::getUID).thenReturn("u1");
            assertEquals(5, controller.saveProfile(request).data().getRevision());
        }

        verify(personalAgentService).saveProfile("u1", request);
    }

    @Test
    void eraseChecksOwnershipBeforeDeletingScopedData() {
        when(dataLifecycleService.purgeBot("u1", 7)).thenReturn(6);

        try (MockedStatic<RequestContextUtil> context = mockStatic(RequestContextUtil.class)) {
            context.when(RequestContextUtil::getUID).thenReturn("u1");
            assertEquals(6, controller.eraseData(7).data());
        }

        verify(authorizationService).requireEnabledBot("u1", 7);
        verify(dataLifecycleService).purgeBot("u1", 7);
    }
}
