package com.iflytek.astron.console.hub.dto.personalagent;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RecordPersonalAgentOutcomeRequest {
    @NotNull
    private Integer botId;
    @NotBlank
    @Size(max = 24)
    private String result;
    @NotBlank
    @Size(max = 20000)
    private String actualOutcome;
    @Size(max = 20000)
    private String evidenceJson;
    @Min(1)
    @Max(5)
    private Integer rating;
}
