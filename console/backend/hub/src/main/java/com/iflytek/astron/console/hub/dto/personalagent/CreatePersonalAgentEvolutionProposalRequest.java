package com.iflytek.astron.console.hub.dto.personalagent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreatePersonalAgentEvolutionProposalRequest {
    @NotNull
    private Integer botId;
    @NotBlank
    @Size(max = 3000)
    private String candidatePolicyJson;
    @Size(max = 20000)
    private String diffJson;
    @Size(max = 20000)
    private String evidenceJson;
    @NotBlank
    @Size(max = 10000)
    private String rationale;
    @Size(max = 16)
    private String riskLevel;
}
