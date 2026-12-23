package com.iflytek.astron.console.hub.entity.aigc;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** A batch of files checked asynchronously, with an optional callback when all are done. */
@Data
@TableName("aigc_detection_task")
public class AigcDetectionTask {
    public static final String RUNNING = "RUNNING";
    public static final String DONE = "DONE";
    public static final String CALLBACK_PENDING = "PENDING";
    public static final String CALLBACK_SENT = "SENT";
    public static final String CALLBACK_FAILED = "FAILED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String taskId;
    private String uid;
    private Long apiKeyId;
    private Integer total;
    private Integer finished;
    private String status;
    private String callbackUrl;
    private String callbackStatus;
    private Integer callbackAttempts;
    private String callbackError;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
