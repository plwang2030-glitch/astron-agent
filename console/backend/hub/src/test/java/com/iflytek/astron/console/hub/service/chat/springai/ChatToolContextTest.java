package com.iflytek.astron.console.hub.service.chat.springai;

import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatToolContextTest {

    @Test
    void collectsTraceEntriesInOrderAndDrainClears() {
        ChatToolContext ctx = new ChatToolContext("u1");
        assertEquals("u1", ctx.getUserId());
        ctx.addTrace(new JSONObject().fluentPut("deskToolName", "Web Search"));
        ctx.addTrace(new JSONObject().fluentPut("deskToolName", "MCP: x"));
        assertEquals(2, ctx.drainTrace().size());
        assertTrue(ctx.drainTrace().isEmpty(), "drain should clear the buffer");
    }

    @Test
    void successfulTraceCanBackClaimVerification() {
        ChatToolContext ctx = new ChatToolContext("u1");
        ctx.addTrace(new JSONObject()
                .fluentPut("toolName", "web_search")
                .fluentPut("success", true));
        ctx.addTrace(new JSONObject()
                .fluentPut("toolName", "calculator")
                .fluentPut("success", false));
        ctx.addTrace(new JSONObject()
                .fluentPut("toolName", "personal_collaboration")
                .fluentPut("success", true));
        ctx.addTrace(new JSONObject()
                .fluentPut("toolName", "legacy_without_explicit_success"));

        assertTrue(ctx.hasSuccessfulTrace("web_search"));
        assertTrue(!ctx.hasSuccessfulTrace("calculator"));
        String traceId = ctx.evidenceCatalog().getFirst().get("traceId").toString();
        ChatToolContext.EvidenceTrace reserved = ctx.reserveEvidenceTrace(traceId, "web_search");
        assertEquals("web_search", reserved.toolName());
        assertNull(ctx.reserveEvidenceTrace(traceId, "web_search"), "parallel verifier cannot reserve one trace twice");
        ctx.releaseEvidenceTrace(traceId);
        assertEquals("web_search", ctx.reserveEvidenceTrace(traceId, "web_search").toolName());
        assertTrue(ctx.commitEvidenceTrace(traceId));
        assertNull(ctx.consumeEvidenceTrace(traceId, "web_search"), "one trace cannot verify two claims");
        assertTrue(ctx.evidenceCatalog().isEmpty(), "consumed traces leave the evidence catalog");
        assertEquals(4, ctx.traceEntries().size());
    }

    @Test
    void independentCandidateModeCanHidePriorExpertResults() {
        ChatToolContext ctx = new ChatToolContext("u1");
        ctx.beginIndependentCandidateCollection(11L);
        ctx.beginIndependentCandidateCollection(12L);
        assertTrue(ctx.isIndependentCandidateCollection());
        ctx.endIndependentCandidateCollection(11L);
        assertTrue(ctx.isIndependentCandidateCollection(), "another run still requires independent candidates");
        ctx.endIndependentCandidateCollection(12L);
        assertTrue(!ctx.isIndependentCandidateCollection());
        assertTrue(ctx.isCritiquePhase());
        ctx.postResultNote("ordinary", "ordinary answer", 1, "model-a", 10);
        ctx.postResultNote("critic", "counterexample", 2, "model-b", 10, "Find risks and counterexamples");
        assertEquals("GENERAL", ctx.boardNotes().get(0).sourceRole());
        assertEquals("CRITIC", ctx.boardNotes().get(1).sourceRole());
        ctx.endCollaboration(11L);
        ctx.endCollaboration(12L);
        assertTrue(!ctx.isCritiquePhase());
    }

    @Test
    void collaborationAllowsEachExpertOnlyOnceButResetsForNextRun() {
        ChatToolContext ctx = new ChatToolContext("u1");
        assertTrue(ctx.claimCollaborationExpertCall(34), "ordinary teams may retry an expert");
        assertTrue(ctx.claimCollaborationExpertCall(34));

        ctx.beginIndependentCandidateCollection(11L);
        assertTrue(ctx.claimCollaborationExpertCall(34));
        assertFalse(ctx.claimCollaborationExpertCall(34), "a solver retry would waste the collaboration budget");
        assertTrue(ctx.claimCollaborationExpertCall(35));
        ctx.endCollaboration(11L);

        ctx.beginIndependentCandidateCollection(12L);
        assertTrue(ctx.claimCollaborationExpertCall(34), "a later collaboration starts with a fresh set");
    }

    @Test
    void collaborationBoundsExternalResearchAndResetsForNextRun() {
        ChatToolContext ctx = new ChatToolContext("u1");
        for (int i = 0; i < 11; i++) {
            assertTrue(ctx.claimCollaborationWebSearch(), "ordinary teams do not use the collaboration quota");
        }

        ctx.beginIndependentCandidateCollection(11L);
        for (int i = 0; i < 10; i++) {
            assertTrue(ctx.claimCollaborationWebSearch());
        }
        assertFalse(ctx.claimCollaborationWebSearch());
        ctx.endCollaboration(11L);

        ctx.beginIndependentCandidateCollection(12L);
        assertTrue(ctx.claimCollaborationWebSearch());
    }

    @Test
    void nullEntryIgnored() {
        ChatToolContext ctx = new ChatToolContext("u");
        ctx.addTrace(null);
        assertTrue(ctx.drainTrace().isEmpty());
    }
}
