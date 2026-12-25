package com.iflytek.astron.console.hub.controller.personalagent;

import com.iflytek.astron.console.commons.response.ApiResult;
import com.iflytek.astron.console.commons.util.RequestContextUtil;
import com.iflytek.astron.console.hub.dto.personalagent.ApprovePersonalAgentDeliberationRequest;
import com.iflytek.astron.console.hub.dto.personalagent.CreatePersonalAgentEvolutionProposalRequest;
import com.iflytek.astron.console.hub.dto.personalagent.PersonalAgentBotDto;
import com.iflytek.astron.console.hub.dto.personalagent.PersonalAgentCollaborationOverviewDto;
import com.iflytek.astron.console.hub.dto.personalagent.PersonalAgentOverviewDto;
import com.iflytek.astron.console.hub.dto.personalagent.RecordPersonalAgentDecisionRequest;
import com.iflytek.astron.console.hub.dto.personalagent.RecordPersonalAgentOutcomeRequest;
import com.iflytek.astron.console.hub.dto.personalagent.ReviewPersonalAgentEvolutionProposalRequest;
import com.iflytek.astron.console.hub.dto.personalagent.SavePersonalAgentProfileRequest;
import com.iflytek.astron.console.hub.dto.personalagent.SavePersonalAgentWorkItemRequest;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDecision;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDeliberation;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentEvolutionProposal;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentOutcome;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentPolicyVersion;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentProfile;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentWorkItem;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentAuthorizationService;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentCollaborationService;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentDataLifecycleService;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentEvolutionService;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/personal-agent")
@Tag(name = "Personal Agent", description = "User-owned Personal Agent state and controlled evolution")
@RequiredArgsConstructor
public class PersonalAgentController {
    private final PersonalAgentAuthorizationService authorizationService;
    private final PersonalAgentService personalAgentService;
    private final PersonalAgentEvolutionService evolutionService;
    private final PersonalAgentDataLifecycleService dataLifecycleService;
    private final PersonalAgentCollaborationService collaborationService;

    @GetMapping("/bots")
    @Operation(summary = "List personal-space agents available for activation")
    public ApiResult<List<PersonalAgentBotDto>> bots() {
        return ApiResult.success(authorizationService.listOwnedBots(uid()));
    }

    @PostMapping("/bots/{botId}/activate")
    @Operation(summary = "Activate Personal Agent capabilities for an owned agent")
    public ApiResult<PersonalAgentBotDto> activate(@PathVariable Integer botId) {
        return ApiResult.success(authorizationService.activate(uid(), botId));
    }

    @GetMapping("/overview")
    public ApiResult<PersonalAgentOverviewDto> overview(@RequestParam Integer botId) {
        return ApiResult.success(personalAgentService.overview(uid(), botId));
    }

    @GetMapping("/collaboration/overview")
    @Operation(summary = "Get multi-model deliberations and outcome-calibrated model scores")
    public ApiResult<PersonalAgentCollaborationOverviewDto> collaborationOverview(
            @RequestParam Integer botId) {
        return ApiResult.success(collaborationService.overview(uid(), botId));
    }

    @PostMapping("/collaboration/{deliberationId}/approve")
    @Operation(summary = "Approve a quality-gated high-risk deliberation")
    public ApiResult<PersonalAgentDeliberation> approveCollaboration(
            @PathVariable Long deliberationId,
            @RequestParam Integer botId,
            @Valid @RequestBody ApprovePersonalAgentDeliberationRequest request) {
        return ApiResult.success(collaborationService.approveHighRisk(
                uid(), botId, deliberationId, request.getComment()));
    }

    @PutMapping("/profile")
    public ApiResult<PersonalAgentProfile> saveProfile(
            @Valid @RequestBody SavePersonalAgentProfileRequest request) {
        return ApiResult.success(personalAgentService.saveProfile(uid(), request));
    }

    @PostMapping("/work-items")
    public ApiResult<PersonalAgentWorkItem> createWorkItem(
            @Valid @RequestBody SavePersonalAgentWorkItemRequest request) {
        return ApiResult.success(personalAgentService.saveWorkItem(uid(), null, request, "USER"));
    }

    @PutMapping("/work-items/{id}")
    public ApiResult<PersonalAgentWorkItem> updateWorkItem(
            @PathVariable Long id, @Valid @RequestBody SavePersonalAgentWorkItemRequest request) {
        return ApiResult.success(personalAgentService.saveWorkItem(uid(), id, request, "USER"));
    }

    @PostMapping("/decisions")
    public ApiResult<PersonalAgentDecision> recordDecision(
            @Valid @RequestBody RecordPersonalAgentDecisionRequest request) {
        return ApiResult.success(personalAgentService.recordDecision(uid(), request, "USER"));
    }

    @PostMapping("/decisions/{decisionId}/outcome")
    public ApiResult<PersonalAgentOutcome> recordOutcome(
            @PathVariable Long decisionId,
            @Valid @RequestBody RecordPersonalAgentOutcomeRequest request) {
        return ApiResult.success(personalAgentService.recordOutcome(uid(), decisionId, request, "USER"));
    }

    @PostMapping("/proposals")
    public ApiResult<PersonalAgentEvolutionProposal> propose(
            @Valid @RequestBody CreatePersonalAgentEvolutionProposalRequest request) {
        return ApiResult.success(evolutionService.propose(uid(), request, "USER"));
    }

    @PostMapping("/proposals/{proposalId}/approve")
    public ApiResult<PersonalAgentPolicyVersion> approve(
            @PathVariable Long proposalId,
            @RequestParam Integer botId,
            @Valid @RequestBody ReviewPersonalAgentEvolutionProposalRequest request) {
        return ApiResult.success(evolutionService.approve(
                uid(), botId, proposalId, request.getComment()));
    }

    @PostMapping("/proposals/{proposalId}/reject")
    public ApiResult<PersonalAgentEvolutionProposal> reject(
            @PathVariable Long proposalId,
            @RequestParam Integer botId,
            @Valid @RequestBody ReviewPersonalAgentEvolutionProposalRequest request) {
        return ApiResult.success(evolutionService.reject(
                uid(), botId, proposalId, request.getComment()));
    }

    @DeleteMapping("/data")
    @Operation(summary = "Permanently erase all structured Personal Agent data")
    public ApiResult<Integer> eraseData(@RequestParam Integer botId) {
        String currentUid = uid();
        authorizationService.requireEnabledBot(currentUid, botId);
        return ApiResult.success(dataLifecycleService.purgeBot(currentUid, botId));
    }

    private String uid() {
        return RequestContextUtil.getUID();
    }
}
