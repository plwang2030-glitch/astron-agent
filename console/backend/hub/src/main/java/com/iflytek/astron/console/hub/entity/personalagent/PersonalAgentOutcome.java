package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("personal_agent_outcome")
public class PersonalAgentOutcome {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Integer botId;
    private Long decisionId;
    private String result;
    private String actualOutcome;
    private String evidenceJson;
    private Integer rating;
    private String evaluatedBy;
    private LocalDateTime evaluatedAt;
    private LocalDateTime createTime;
}
