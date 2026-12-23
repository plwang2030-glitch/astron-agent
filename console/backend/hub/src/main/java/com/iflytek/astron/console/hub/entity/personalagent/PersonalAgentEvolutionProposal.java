package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("personal_agent_evolution_proposal")
public class PersonalAgentEvolutionProposal {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Integer botId;
    private Integer basePolicyVersion;
    private String candidatePolicyJson;
    private String diffJson;
    private String evidenceJson;
    private String rationale;
    private String candidateHash;
    private String riskLevel;
    private String status;
    private String requester;
    private String reviewerUid;
    private String reviewComment;
    private LocalDateTime reviewedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
