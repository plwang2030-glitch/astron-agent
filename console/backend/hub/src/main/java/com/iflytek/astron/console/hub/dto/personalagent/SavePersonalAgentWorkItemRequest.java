package com.iflytek.astron.console.hub.dto.personalagent;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class SavePersonalAgentWorkItemRequest {
    @NotNull
    private Integer botId;
    private Long parentId;
    @NotBlank
    @Size(max = 16)
    private String itemType;
    @NotBlank
    @Size(max = 255)
    private String title;
    @Size(max = 10000)
    private String description;
    @Size(max = 5000)
    private String successCriteria;
    @Size(max = 24)
    private String status;
    @Min(1)
    @Max(5)
    private Integer priority;
    private LocalDateTime dueAt;
}
