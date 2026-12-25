package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;
import java.math.BigDecimal;

@Data
@TableName("personal_agent_candidate")
public class PersonalAgentCandidate {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deliberationId;
    private String uid;
    private Integer botId;
    private Integer sourceBotId;
    private String sourceName;
    private String modelKey;
    private String sourceRole;
    private String sourceTask;
    private String content;
    private BigDecimal confidence;
    private String candidateHash;
    private String status;
    private Long latencyMs;
    private LocalDateTime createTime;
}
