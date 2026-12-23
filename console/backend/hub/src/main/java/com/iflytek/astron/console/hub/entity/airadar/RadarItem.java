package com.iflytek.astron.console.hub.entity.airadar;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** One collected item: a paper, release, repository, filing or article. */
@Data
@TableName("ai_radar_item")
public class RadarItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String sourceId;
    private String sourceName;
    private String tier;
    private String category;
    private String ownerUid;
    private String url;
    private String urlHash;
    private String title;
    private String summary;
    private String author;
    private String lang;
    private String metrics;
    private LocalDateTime publishedAt;
    private LocalDateTime fetchedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
