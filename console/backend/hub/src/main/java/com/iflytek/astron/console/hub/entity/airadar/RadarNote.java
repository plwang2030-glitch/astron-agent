package com.iflytek.astron.console.hub.entity.airadar;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** Notebook entry: a first-hand note, a one-line clue or a topic. */
@Data
@TableName("ai_radar_note")
public class RadarNote {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private String kind;
    private String origin;
    private String content;
    private String audience;
    private String problem;
    private String columnName;
    private String tier;
    private String sourceUrl;
    private Long itemId;
    private Long parentId;
    private String status;
    private String weekKey;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
