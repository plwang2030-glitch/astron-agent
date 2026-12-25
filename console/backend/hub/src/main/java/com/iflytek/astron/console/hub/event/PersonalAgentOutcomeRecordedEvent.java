package com.iflytek.astron.console.hub.event;

public record PersonalAgentOutcomeRecordedEvent(
        String uid,
        Integer botId,
        Long decisionId,
        String result,
        Integer rating) {
}
