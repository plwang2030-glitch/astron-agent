package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;
import java.math.BigDecimal;

@Data
@TableName("personal_agent_decision")
public class PersonalAgentDecision {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Integer botId;
    private Long workItemId;
    private String question;
    private String recommendation;
    private String chosenOption;
    private String rationale;
    private String evidenceJson;
    private BigDecimal confidence;
    private String riskLevel;
    private String status;
    private LocalDateTime followUpAt;
    private String source;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
