package com.iflytek.astron.console.hub.dto.personalagent;

import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDecision;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentEvolutionProposal;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentOutcome;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentPolicyVersion;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentProfile;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentWorkItem;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class PersonalAgentOverviewDto {
    private PersonalAgentProfile profile;
    private List<PersonalAgentWorkItem> workItems;
    private List<PersonalAgentDecision> decisions;
    private List<PersonalAgentOutcome> outcomes;
    private PersonalAgentPolicyVersion activePolicy;
    private List<PersonalAgentEvolutionProposal> proposals;
}
