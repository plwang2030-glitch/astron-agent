package com.iflytek.astron.console.hub.mapper.personalagent;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.iflytek.astron.console.hub.entity.personalagent.PersonalAgentModelScore;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;

@Mapper
public interface PersonalAgentModelScoreMapper extends BaseMapper<PersonalAgentModelScore> {
    @Insert("""
            INSERT INTO personal_agent_model_score
              (uid, bot_id, source_bot_id, source_name, model_key, domain,
               attempts, successes, failures, cumulative_score, average_score, last_result, update_time)
            VALUES
              (#{uid}, #{botId}, #{sourceBotId}, #{sourceName}, #{modelKey}, #{domain},
               1, #{successDelta}, #{failureDelta}, #{score}, #{score}, #{result}, CURRENT_TIMESTAMP)
            ON DUPLICATE KEY UPDATE
              average_score = (cumulative_score + #{score}) / (attempts + 1),
              cumulative_score = cumulative_score + #{score},
              attempts = attempts + 1,
              successes = successes + #{successDelta},
              failures = failures + #{failureDelta},
              source_bot_id = COALESCE(#{sourceBotId}, source_bot_id),
              last_result = #{result},
              update_time = CURRENT_TIMESTAMP
            """)
    int upsertOutcome(
            @Param("uid") String uid,
            @Param("botId") Integer botId,
            @Param("sourceBotId") Integer sourceBotId,
            @Param("sourceName") String sourceName,
            @Param("modelKey") String modelKey,
            @Param("domain") String domain,
            @Param("score") BigDecimal score,
            @Param("result") String result,
            @Param("successDelta") int successDelta,
            @Param("failureDelta") int failureDelta);
}
