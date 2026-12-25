package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("personal_agent_deliberation")
public class PersonalAgentDeliberation {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Integer botId;
    private String goal;
    private String taskType;
    private String domain;
    private String riskLevel;
    private String constraintsJson;
    private String successCriteriaJson;
    private String status;
    private Integer requiredCandidates;
    private Integer requiredVerifications;
    private Integer candidateCount;
    private Integer verifiedClaimCount;
    private Integer conflictCount;
    private String gateStatus;
    private String gateReason;
    private Long startedAtMs;
    private Long selectedCandidateId;
    private Long decisionId;
    private String approvedByUid;
    private String approvalComment;
    private LocalDateTime approvedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
