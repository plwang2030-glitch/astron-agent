package com.iflytek.astron.console.hub.listener;

import com.iflytek.astron.console.hub.event.PersonalAgentOutcomeRecordedEvent;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentCollaborationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class PersonalAgentOutcomeListener {
    private final PersonalAgentCollaborationService collaborationService;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void handleOutcome(PersonalAgentOutcomeRecordedEvent event) {
        try {
            collaborationService.recordOutcome(
                    event.uid(), event.botId(), event.decisionId(), event.result(), event.rating());
        } catch (RuntimeException error) {
            // The user's outcome is authoritative and must stay saved even if score maintenance fails.
            log.warn("Personal model score update skipped, uid={}, botId={}, decisionId={}, errorType={}",
                    event.uid(), event.botId(), event.decisionId(), error.getClass().getSimpleName());
        }
    }
}
