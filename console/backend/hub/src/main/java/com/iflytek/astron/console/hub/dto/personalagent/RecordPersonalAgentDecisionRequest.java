package com.iflytek.astron.console.hub.dto.personalagent;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class RecordPersonalAgentDecisionRequest {
    @NotNull
    private Integer botId;
    private Long workItemId;
    @NotBlank
    @Size(max = 1000)
    private String question;
    @NotBlank
    @Size(max = 20000)
    private String recommendation;
    @Size(max = 10000)
    private String chosenOption;
    @Size(max = 20000)
    private String rationale;
    @Size(max = 20000)
    private String evidenceJson;
    @DecimalMin("0.0")
    @DecimalMax("1.0")
    private BigDecimal confidence;
    @Size(max = 16)
    private String riskLevel;
    @Size(max = 24)
    private String status;
    private LocalDateTime followUpAt;
}
