package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("personal_agent_profile")
public class PersonalAgentProfile {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Integer botId;
    private String preferredName;
    private String locale;
    private String timezone;
    private String communicationStyle;
    private String valuesJson;
    private String preferencesJson;
    private String constraintsJson;
    private String reviewCadence;
    private Integer revision;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
