package com.iflytek.astron.console.hub.dto.personalagent;

import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentCandidate;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentDeliberation;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentModelScore;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentVerification;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class PersonalAgentCollaborationOverviewDto {
    private List<PersonalAgentDeliberation> deliberations;
    private List<PersonalAgentCandidate> candidates;
    private List<PersonalAgentVerification> verifications;
    private List<PersonalAgentModelScore> modelScores;
}
