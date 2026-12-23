package com.iflytek.astron.console.hub.entity.airadar;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** An item the user has already been shown in a briefing. */
@Data
@TableName("ai_radar_seen")
public class RadarSeen {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Long itemId;
    private LocalDate briefDate;
    private LocalDateTime createTime;
}
