package com.iflytek.astron.console.hub.listener;

import com.iflytek.astron.console.commons.event.BotDeletedEvent;
import com.iflytek.astron.console.hub.service.personalagent.PersonalAgentDataLifecycleService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PersonalAgentBotDeletedListener {
    private final PersonalAgentDataLifecycleService dataLifecycleService;

    /** Synchronous by design: deletion failure rolls the owning bot-deletion transaction back. */
    @EventListener
    public void handleBotDeleted(BotDeletedEvent event) {
        dataLifecycleService.purgeBot(event.getUid(), event.getBotId());
    }
}
