package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("personal_agent_verification")
public class PersonalAgentVerification {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deliberationId;
    private String uid;
    private Integer botId;
    private Long candidateId;
    private Long targetCandidateId;
    private String claim;
    private String checkType;
    private String verdict;
    private String evidence;
    private String source;
    private String evidenceTraceId;
    private String details;
    private LocalDateTime createTime;
}
