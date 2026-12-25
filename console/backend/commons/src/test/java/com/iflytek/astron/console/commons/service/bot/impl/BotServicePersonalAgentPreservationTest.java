package com.iflytek.astron.console.commons.service.bot.impl;

import com.iflytek.astron.console.commons.entity.bot.ChatBotBase;
import com.iflytek.astron.console.commons.event.BotDeletedEvent;
import com.iflytek.astron.console.commons.service.bot.BotDatasetService;
import com.iflytek.astron.console.commons.service.bot.ChatBotDataService;
import com.iflytek.astron.console.commons.util.RequestContextUtil;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BotServicePersonalAgentPreservationTest {
    @Test
    void staleConfigurationSavePreservesServerOwnedPersonalAgentGroup() {
        ChatBotDataService dataService = mock(ChatBotDataService.class);
        ChatBotBase saved = new ChatBotBase();
        saved.setBuiltinTools("[\"personal_agent\"]");
        when(dataService.findById(7)).thenReturn(Optional.of(saved));
        BotServiceImpl service = new BotServiceImpl();
        ReflectionTestUtils.setField(service, "chatBotDataService", dataService);

        String serialized = ReflectionTestUtils.invokeMethod(
                service, "serializeBuiltinToolsForUpdate", 7, List.of("a_share"));

        assertTrue(serialized.contains("a_share"));
        assertTrue(serialized.contains("personal_agent"));
    }

    @Test
    void successfulBotDeletionPublishesScopedLifecycleEvent() {
        ChatBotDataService dataService = mock(ChatBotDataService.class);
        BotDatasetService datasetService = mock(BotDatasetService.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        when(dataService.deleteBot(7, "u1")).thenReturn(true);
        BotServiceImpl service = new BotServiceImpl();
        ReflectionTestUtils.setField(service, "chatBotDataService", dataService);
        ReflectionTestUtils.setField(service, "botDatasetService", datasetService);
        ReflectionTestUtils.setField(service, "eventPublisher", publisher);

        try (MockedStatic<RequestContextUtil> context = mockStatic(RequestContextUtil.class)) {
            context.when(RequestContextUtil::getUID).thenReturn("u1");
            assertTrue(service.deleteBot(7));
        }

        ArgumentCaptor<BotDeletedEvent> event = ArgumentCaptor.forClass(BotDeletedEvent.class);
        verify(publisher).publishEvent(event.capture());
        assertEquals("u1", event.getValue().getUid());
        assertEquals(7, event.getValue().getBotId());
    }
}
