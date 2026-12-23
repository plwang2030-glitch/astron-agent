package com.iflytek.astron.console.hub.dto.personalagent;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class PersonalAgentBotDto {
    private Integer botId;
    private String name;
    private String avatar;
    private boolean enabled;
}
