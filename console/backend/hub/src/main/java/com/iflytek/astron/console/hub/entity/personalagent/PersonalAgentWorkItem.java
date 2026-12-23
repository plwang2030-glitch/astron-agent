package com.iflytek.astron.console.hub.entity.personalagent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("personal_agent_work_item")
public class PersonalAgentWorkItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String uid;
    private Integer botId;
    private Long parentId;
    private String itemType;
    private String title;
    private String description;
    private String successCriteria;
    private String status;
    private Integer priority;
    private LocalDateTime dueAt;
    private String source;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
