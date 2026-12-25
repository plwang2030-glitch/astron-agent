package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;
import java.math.BigDecimal;

@Data
@TableName("personal_agent_model_score")
public class PersonalAgentModelScore {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Integer botId;
    private Integer sourceBotId;
    private String sourceName;
    private String modelKey;
    private String domain;
    private Integer attempts;
    private Integer successes;
    private Integer failures;
    private BigDecimal cumulativeScore;
    private BigDecimal averageScore;
    @TableField(exist = false)
    private BigDecimal calibratedScore;
    private String lastResult;
    private LocalDateTime updateTime;
}
