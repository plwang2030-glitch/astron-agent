package com.iflytek.astron.console.hub.entity.airadar;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** Per-user radar settings: briefing agent, schedules, reader profile, custom feeds. */
@Data
@TableName("ai_radar_subscription")
public class RadarSubscription {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Integer botId;
    private Integer dailyEnabled;
    private Integer weeklyEnabled;
    private String profile;
    private String focus;
    private String customSources;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
