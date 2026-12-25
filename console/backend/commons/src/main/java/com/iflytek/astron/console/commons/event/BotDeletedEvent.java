package com.iflytek.astron.console.commons.event;

import lombok.Getter;
import org.springframework.context.ApplicationEvent;

@Getter
public class BotDeletedEvent extends ApplicationEvent {
    private static final long serialVersionUID = 1L;

    private final String uid;
    private final Integer botId;

    public BotDeletedEvent(Object source, String uid, Integer botId) {
        super(source);
        this.uid = uid;
        this.botId = botId;
    }
}
