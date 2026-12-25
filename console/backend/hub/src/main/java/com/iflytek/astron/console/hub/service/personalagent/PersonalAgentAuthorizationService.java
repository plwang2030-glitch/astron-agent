package com.iflytek.astron.console.hub.service.personalagent;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.iflytek.astron.console.commons.constant.ResponseEnum;
import com.iflytek.astron.console.commons.entity.bot.ChatBotBase;
import com.iflytek.astron.console.commons.enums.bot.BotTypeEnum;
import com.iflytek.astron.console.commons.exception.BusinessException;
import com.iflytek.astron.console.commons.mapper.bot.ChatBotBaseMapper;
import com.iflytek.astron.console.hub.dto.personalagent.PersonalAgentBotDto;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class PersonalAgentAuthorizationService {
    public static final String GROUP = "personal_agent";

    private final ChatBotBaseMapper chatBotBaseMapper;
    private final RedissonClient redissonClient;

    public List<PersonalAgentBotDto> listOwnedBots(String uid) {
        requireUid(uid);
        return chatBotBaseMapper.selectList(ownedQuery(uid).orderByDesc(ChatBotBase::getUpdateTime))
                .stream()
                .map(bot -> PersonalAgentBotDto.builder()
                        .botId(bot.getId())
                        .name(bot.getBotName())
                        .avatar(bot.getAvatar())
                        .enabled(isEnabled(bot))
                        .build())
                .toList();
    }

    public ChatBotBase requireOwnedBot(String uid, Integer botId) {
        requireUid(uid);
        if (botId == null) {
            throw new BusinessException(ResponseEnum.PARAMETER_ERROR);
        }
        ChatBotBase bot = chatBotBaseMapper.selectOne(ownedQuery(uid)
                .eq(ChatBotBase::getId, botId)
                .last("LIMIT 1"));
        if (bot == null) {
            throw new BusinessException(ResponseEnum.INSUFFICIENT_PERMISSIONS);
        }
        return bot;
    }

    public ChatBotBase requireEnabledBot(String uid, Integer botId) {
        ChatBotBase bot = requireOwnedBot(uid, botId);
        if (!isEnabled(bot)) {
            throw new BusinessException(ResponseEnum.INSUFFICIENT_PERMISSIONS);
        }
        return bot;
    }

    public PersonalAgentBotDto activate(String uid, Integer botId) {
        requireUid(uid);
        RLock lock = redissonClient.getLock("user:update:basic:bot:uid:" + uid);
        try {
            if (!lock.tryLock(5, TimeUnit.SECONDS)) {
                throw new BusinessException(ResponseEnum.OPERATION_FAILED);
            }
            return activateLocked(uid, botId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ResponseEnum.OPERATION_FAILED);
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private PersonalAgentBotDto activateLocked(String uid, Integer botId) {
        ChatBotBase bot = requireOwnedBot(uid, botId);
        List<String> groups = new ArrayList<>(parseGroups(bot.getBuiltinTools()));
        if (!groups.contains(GROUP)) {
            groups.add(GROUP);
            ChatBotBase update = new ChatBotBase();
            update.setBuiltinTools(JSON.toJSONString(groups));
            int rows = chatBotBaseMapper.update(update, new LambdaUpdateWrapper<ChatBotBase>()
                    .eq(ChatBotBase::getId, botId)
                    .eq(ChatBotBase::getUid, uid)
                    .isNull(ChatBotBase::getSpaceId)
                    .eq(ChatBotBase::getVersion, BotTypeEnum.SYSTEM_BOT.getType())
                    .eq(ChatBotBase::getIsDelete, 0));
            if (rows != 1) {
                throw new BusinessException(ResponseEnum.OPERATION_FAILED);
            }
        }
        return PersonalAgentBotDto.builder()
                .botId(bot.getId())
                .name(bot.getBotName())
                .avatar(bot.getAvatar())
                .enabled(true)
                .build();
    }

    public boolean isEnabled(ChatBotBase bot) {
        return bot != null && parseGroups(bot.getBuiltinTools()).contains(GROUP);
    }

    public static List<String> withoutPersonalAgent(List<String> groups) {
        return groups == null ? List.of() : groups.stream().filter(group -> !GROUP.equals(group)).toList();
    }

    private List<String> parseGroups(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        try {
            return JSON.parseArray(json, String.class)
                    .stream()
                    .filter(StringUtils::isNotBlank)
                    .map(String::trim)
                    .distinct()
                    .toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private LambdaQueryWrapper<ChatBotBase> ownedQuery(String uid) {
        return new LambdaQueryWrapper<ChatBotBase>()
                .eq(ChatBotBase::getUid, uid)
                .isNull(ChatBotBase::getSpaceId)
                .eq(ChatBotBase::getVersion, BotTypeEnum.SYSTEM_BOT.getType())
                .eq(ChatBotBase::getIsDelete, 0);
    }

    private void requireUid(String uid) {
        if (StringUtils.isBlank(uid)) {
            throw new BusinessException(ResponseEnum.UNAUTHORIZED);
        }
    }
}
