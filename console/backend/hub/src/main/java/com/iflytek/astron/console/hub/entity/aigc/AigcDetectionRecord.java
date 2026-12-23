package com.iflytek.astron.console.hub.entity.aigc;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** One checked file: where it came from, its preserved copy and the three-level verdict. */
@Data
@TableName("aigc_detection_record")
public class AigcDetectionRecord {
    public static final String CHANNEL_CHAT = "CHAT";
    public static final String CHANNEL_CONSOLE = "CONSOLE";
    public static final String CHANNEL_API = "API";
    public static final String CHANNEL_BATCH = "BATCH";

    public static final String PENDING = "PENDING";
    public static final String RUNNING = "RUNNING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private String channel;
    private Long apiKeyId;
    private String taskId;
    private String dataId;
    private Integer botId;
    private String sourceUrl;
    private String fileName;
    private String mediaType;
    private String mime;
    private Long fileSize;
    private String sha256;
    private String evidenceKey;
    private String mediaInfo;
    private String status;
    private String verdict;
    private String confidence;
    private String verdictDetail;
    private String error;
    private String reportKey;
    private String reportUrl;
    private String reviewLabel;
    private String reviewGenerator;
    private String reviewNote;
    private String reviewer;
    private LocalDateTime reviewTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
