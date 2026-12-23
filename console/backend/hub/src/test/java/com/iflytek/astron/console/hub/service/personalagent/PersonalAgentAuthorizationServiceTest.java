package com.iflytek.astron.console.hub.service.personalagent;

import com.iflytek.astron.console.commons.entity.bot.ChatBotBase;
import com.iflytek.astron.console.commons.mapper.bot.ChatBotBaseMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonalAgentAuthorizationServiceTest {
    @Mock
    private ChatBotBaseMapper botMapper;
    @Mock
    private RedissonClient redissonClient;
    @Mock
    private RLock lock;

    @Test
    void activationPreservesExistingBuiltInGroups() throws InterruptedException {
        ChatBotBase bot = bot("u1", 7, "[\"a_share\"]");
        when(botMapper.selectOne(any())).thenReturn(bot);
        when(botMapper.update(any(), any())).thenReturn(1);
        when(redissonClient.getLock("user:update:basic:bot:uid:u1")).thenReturn(lock);
        when(lock.tryLock(5, 10, java.util.concurrent.TimeUnit.SECONDS)).thenReturn(true);
        PersonalAgentAuthorizationService service = new PersonalAgentAuthorizationService(botMapper, redissonClient);

        service.activate("u1", 7);

        ArgumentCaptor<ChatBotBase> update = ArgumentCaptor.forClass(ChatBotBase.class);
        verify(botMapper).update(update.capture(), any());
        assertTrue(update.getValue().getBuiltinTools().contains("a_share"));
        assertTrue(update.getValue().getBuiltinTools().contains("personal_agent"));
    }

    @Test
    void nestedAgentsCannotReceivePersonalAgentGroup() {
        assertEquals(List.of("a_share"), PersonalAgentAuthorizationService.withoutPersonalAgent(
                List.of("personal_agent", "a_share")));
    }

    private ChatBotBase bot(String uid, int id, String groups) {
        ChatBotBase bot = new ChatBotBase();
        bot.setId(id);
        bot.setUid(uid);
        bot.setBotName("Mine");
        bot.setBuiltinTools(groups);
        bot.setIsDelete(0);
        return bot;
    }
}
