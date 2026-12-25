package com.iflytek.astron.console.hub.dto.personalagent;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class SavePersonalAgentProfileRequest {
    @NotNull
    private Integer botId;
    /** Expected current revision. Omit or use 0 only when creating the first profile. */
    @Min(0)
    private Integer revision;
    @Size(max = 128)
    private String preferredName;
    @Size(max = 32)
    private String locale;
    @Size(max = 64)
    private String timezone;
    @Size(max = 1000)
    private String communicationStyle;
    @Size(max = 10000)
    private String valuesJson;
    @Size(max = 20000)
    private String preferencesJson;
    @Size(max = 20000)
    private String constraintsJson;
    @Size(max = 32)
    private String reviewCadence;
}
