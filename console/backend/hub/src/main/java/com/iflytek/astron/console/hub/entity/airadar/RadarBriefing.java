package com.iflytek.astron.console.hub.entity.airadar;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** A daily or weekly briefing written by the user's radar agent. */
@Data
@TableName("ai_radar_briefing")
public class RadarBriefing {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private LocalDate briefDate;
    private String briefType;
    private String triggerType;
    private Integer botId;
    private String status;
    private String content;
    private String pageKey;
    private String pageUrl;
    private Integer itemCount;
    private String error;
    private Integer costMs;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
