package com.iflytek.astron.console.hub.entity.aigc;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** Server-to-server credential of the detection gateway; only the key's hash is stored. */
@Data
@TableName("aigc_api_key")
public class AigcApiKey {
    public static final String ACTIVE = "ACTIVE";
    public static final String REVOKED = "REVOKED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private String name;
    private String keyPrefix;
    private String keyHash;
    private String callbackSecret;
    private Integer dailyQuota;
    private String status;
    private LocalDateTime lastUsedTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
