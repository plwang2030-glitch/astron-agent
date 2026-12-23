package com.iflytek.astron.console.hub.entity.aigc;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** The result of one detector on one record; re-running a detector adds a newer row. */
@Data
@TableName("aigc_detection_finding")
public class AigcDetectionFinding {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long recordId;
    private String detector;
    private String dimension;
    private String status;
    private BigDecimal score;
    private String summary;
    private String evidence;
    private String detectorVersion;
    private Integer costMs;
    private LocalDateTime createTime;
}
