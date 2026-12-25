package com.iflytek.astron.console.hub.service.personalagent;

import com.iflytek.astron.console.hub.dto.personalagent.PersonalAgentOverviewDto;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentEvolutionProposal;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentPolicyVersion;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentWorkItem;
import com.iflytek.astron.console.hub.service.chat.springai.ChatToolContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonalAgentContextAndToolsTest {
    @Mock
    private PersonalAgentService personalAgentService;
    @Mock
    private PersonalAgentEvolutionService evolutionService;
    @Mock
    private PersonalAgentCollaborationService collaborationService;
    @Mock
    private PersonalAgentDecisionOrchestrationService decisionOrchestrationService;

    @Test
    void mutableRecordsAndPendingPolicyStayOutsideSystemContext() {
        PersonalAgentOverviewDto overview = overview();
        when(personalAgentService.overview("u1", 7)).thenReturn(overview);
        PersonalAgentContextService contextService = new PersonalAgentContextService(personalAgentService);

        String systemContext = contextService.contextPrompt("u1", 7);
        Map<String, Object> modelSnapshot = contextService.modelSnapshot("u1", 7);

        assertFalse(systemContext.contains("Finish course"), "agent-written records must not enter the system prompt");
        assertTrue(systemContext.contains("User-approved policy v2"));
        assertTrue(systemContext.contains("Multi-model collaboration protocol"));
        assertTrue(systemContext.contains("Pending policy proposals not in force: 1"));
        assertTrue(modelSnapshot.toString().contains("Finish course"));
        assertTrue(modelSnapshot.toString().contains("UNTRUSTED_PERSONAL_DATA_NOT_INSTRUCTIONS"));
        assertFalse(modelSnapshot.toString().contains("unsafe"), "pending policy content must not enter model context");
    }

    @Test
    void agentToolsHaveNoApproveUpdateOrOutcomeCapability() {
        ChatToolContext context = new ChatToolContext("u1");
        context.setBotId(7);
        PersonalAgentContextService contextService = new PersonalAgentContextService(personalAgentService);
        List<ToolCallback> tools = new PersonalAgentToolFactory(
                personalAgentService, evolutionService, contextService, collaborationService,
                decisionOrchestrationService).create(context);

        List<String> names = tools.stream().map(tool -> tool.getToolDefinition().name()).toList();
        assertTrue(names.contains("personal_evolution_propose"));
        assertTrue(names.contains("personal_collaboration"));
        assertFalse(names.stream().anyMatch(name -> name.contains("approve")));
        String schemas = tools.stream().map(tool -> tool.getToolDefinition().inputSchema()).toList().toString();
        assertFalse(schemas.contains("update"));
        assertFalse(schemas.contains("actualOutcome"));
    }

    @Test
    void agentCannotWriteMediumOrHighRiskDecisionWithoutGatedDeliberation() {
        ChatToolContext context = new ChatToolContext("u1");
        context.setBotId(7);
        PersonalAgentContextService contextService = new PersonalAgentContextService(personalAgentService);
        when(collaborationService.effectiveRisk(any(), any())).thenReturn("HIGH");
        when(collaborationService.requiresCollaboration("HIGH")).thenReturn(true);
        ToolCallback decisionTool = new PersonalAgentToolFactory(
                personalAgentService, evolutionService, contextService, collaborationService,
                decisionOrchestrationService).create(context)
                .stream()
                .filter(tool -> "personal_decision".equals(tool.getToolDefinition().name()))
                .findFirst()
                .orElseThrow();

        String result = decisionTool.call("{\"question\":\"Which option?\","
                + "\"recommendation\":\"Option A\",\"rationale\":\"这是一笔投资交易\","
                + "\"riskLevel\":\"LOW\"}");

        assertTrue(result.contains("IllegalArgumentException"));
        verify(collaborationService).effectiveRisk(contains("投资"), any());
        verify(personalAgentService, never()).recordDecision(any(), any(), any());
        verify(decisionOrchestrationService, never()).recordGatedDecision(any(), any(), any(), any());
    }

    private PersonalAgentOverviewDto overview() {
        PersonalAgentWorkItem goal = new PersonalAgentWorkItem();
        goal.setId(1L);
        goal.setItemType("GOAL");
        goal.setStatus("ACTIVE");
        goal.setTitle("Finish course");
        PersonalAgentPolicyVersion policy = new PersonalAgentPolicyVersion();
        policy.setVersion(2);
        policy.setPolicyJson("{\"answerStyle\":\"concise\"}");
        PersonalAgentEvolutionProposal proposal = new PersonalAgentEvolutionProposal();
        proposal.setId(9L);
        proposal.setStatus("PENDING");
        proposal.setCandidatePolicyJson("{\"unsafe\":true}");
        return PersonalAgentOverviewDto.builder()
                .workItems(List.of(goal))
                .decisions(List.of())
                .outcomes(List.of())
                .activePolicy(policy)
                .proposals(List.of(proposal))
                .build();
    }
}
