package com.iflytek.astron.console.commons.service.bot.impl;

import com.iflytek.astron.console.commons.entity.bot.ChatBotBase;
import com.iflytek.astron.console.commons.service.bot.ChatBotDataService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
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
}
