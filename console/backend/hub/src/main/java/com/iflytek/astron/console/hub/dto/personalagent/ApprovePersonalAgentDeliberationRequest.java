package com.iflytek.astron.console.hub.dto.personalagent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ApprovePersonalAgentDeliberationRequest {
    @NotBlank
    @Size(max = 1000)
    private String comment;
}
