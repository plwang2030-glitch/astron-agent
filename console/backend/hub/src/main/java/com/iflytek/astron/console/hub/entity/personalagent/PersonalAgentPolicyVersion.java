package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("personal_agent_policy_version")
public class PersonalAgentPolicyVersion {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Integer botId;
    private Integer version;
    private Integer parentVersion;
    private String policyJson;
    private String rationale;
    private String source;
    private Long proposalId;
    private String status;
    private LocalDateTime createTime;
}
