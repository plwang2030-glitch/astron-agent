package com.iflytek.astron.console.hub.service.aigc;

import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.iflytek.astron.console.hub.entity.aigc.AigcApiKey;
import com.iflytek.astron.console.hub.mapper.aigc.AigcApiKeyMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;

/**
 * API keys for audit teams' server-to-server calls. The key is shown once at creation; only its
 * SHA-256 is stored. Each key also has a callback secret used to sign batch callbacks.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AigcApiKeyService {

    private static final String KEY_PREFIX = "aigc_";
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final int MAX_KEYS_PER_USER = 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AigcApiKeyMapper mapper;

    /** The authenticated caller of the open API. */
    public record Principal(Long keyId, String uid, int dailyQuota, String callbackSecret) {}

    public JSONObject create(String uid, String name, Integer dailyQuota) {
        if (StringUtils.isBlank(name)) {
            throw new IllegalArgumentException("请填写 API Key 名称");
        }
        long count = mapper.selectCount(Wrappers.lambdaQuery(AigcApiKey.class)
                .eq(AigcApiKey::getUid, uid)
                .eq(AigcApiKey::getStatus, AigcApiKey.ACTIVE));
        if (count >= MAX_KEYS_PER_USER) {
            throw new IllegalArgumentException("每个账号最多 " + MAX_KEYS_PER_USER + " 个有效 API Key");
        }
        String raw = KEY_PREFIX + random(40);
        String secret = "whsec_" + random(32);
        AigcApiKey k = new AigcApiKey();
        k.setUid(uid);
        k.setName(StringUtils.left(name.trim(), 64));
        k.setKeyPrefix(raw.substring(0, 12));
        k.setKeyHash(AigcMediaService.sha256(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        k.setCallbackSecret(secret);
        k.setDailyQuota(dailyQuota == null ? 0 : Math.max(0, dailyQuota));
        k.setStatus(AigcApiKey.ACTIVE);
        k.setCreateTime(LocalDateTime.now());
        k.setUpdateTime(LocalDateTime.now());
        mapper.insert(k);
        log.info("AIGC API key created, keyId={}, uid={}, dailyQuota={}", k.getId(), uid, k.getDailyQuota());
        return json(k).fluentPut("apiKey", raw)
                .fluentPut("callbackSecret", secret)
                .fluentPut("note", "API Key 只显示这一次，请妥善保存；回调签名密钥可在列表中查看。");
    }

    public List<JSONObject> list(String uid) {
        return mapper.selectList(Wrappers.lambdaQuery(AigcApiKey.class)
                .eq(AigcApiKey::getUid, uid)
                .orderByDesc(AigcApiKey::getId)).stream().map(k -> json(k).fluentPut("callbackSecret", k.getCallbackSecret())).toList();
    }

    public void revoke(String uid, Long id) {
        AigcApiKey k = mapper.selectById(id);
        if (k == null || !StringUtils.equals(k.getUid(), uid)) {
            throw new IllegalArgumentException("API Key 不存在");
        }
        k.setStatus(AigcApiKey.REVOKED);
        k.setUpdateTime(LocalDateTime.now());
        mapper.updateById(k);
        log.info("AIGC API key revoked, keyId={}, uid={}", id, uid);
    }

    /** {@code null} when the key is unknown or revoked. */
    public Principal authenticate(String raw) {
        if (StringUtils.isBlank(raw) || !raw.startsWith(KEY_PREFIX) || raw.length() > 100) {
            return null;
        }
        String hash = AigcMediaService.sha256(raw.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        AigcApiKey k = mapper.selectOne(Wrappers.lambdaQuery(AigcApiKey.class).eq(AigcApiKey::getKeyHash, hash));
        if (k == null || !AigcApiKey.ACTIVE.equals(k.getStatus())) {
            return null;
        }
        if (k.getLastUsedTime() == null || k.getLastUsedTime().isBefore(LocalDateTime.now().minusMinutes(5))) {
            AigcApiKey touch = new AigcApiKey();
            touch.setId(k.getId());
            touch.setLastUsedTime(LocalDateTime.now());
            mapper.updateById(touch);
        }
        return new Principal(k.getId(), k.getUid(), k.getDailyQuota() == null ? 0 : k.getDailyQuota(), k.getCallbackSecret());
    }

    public Principal principalOf(Long keyId) {
        AigcApiKey k = keyId == null ? null : mapper.selectById(keyId);
        return k == null ? null
                : new Principal(k.getId(), k.getUid(), k.getDailyQuota() == null ? 0 : k.getDailyQuota(),
                        k.getCallbackSecret());
    }

    private static JSONObject json(AigcApiKey k) {
        return new JSONObject()
                .fluentPut("id", k.getId())
                .fluentPut("name", k.getName())
                .fluentPut("keyPrefix", k.getKeyPrefix() + "…")
                .fluentPut("dailyQuota", k.getDailyQuota())
                .fluentPut("status", k.getStatus())
                .fluentPut("lastUsedTime", k.getLastUsedTime() == null ? null : k.getLastUsedTime().toString())
                .fluentPut("createTime", k.getCreateTime() == null ? null : k.getCreateTime().toString());
    }

    private static String random(int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
