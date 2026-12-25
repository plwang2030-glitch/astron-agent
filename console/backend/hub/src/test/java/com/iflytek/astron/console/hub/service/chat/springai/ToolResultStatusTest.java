package com.iflytek.astron.console.hub.service.chat.springai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolResultStatusTest {
    @Test
    void structuredRuntimeErrorsAreNeverEvidence() {
        assertFalse(ToolResultStatus.isSuccessful("{\"error\":\"TOOL_CALL_FAILED\",\"message\":\"failed\"}"));
        assertFalse(ToolResultStatus.isSuccessful(""));
    }

    @Test
    void normalTextAndJsonRemainSuccessful() {
        assertTrue(ToolResultStatus.isSuccessful("verified result"));
        assertTrue(ToolResultStatus.isSuccessful("{\"data\":42}"));
    }
}
