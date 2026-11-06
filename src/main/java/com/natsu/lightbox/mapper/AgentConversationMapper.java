package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.AgentConversationEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AgentConversationMapper extends BaseMapper<AgentConversationEntity> {

    @Select("SELECT * FROM agent_conversation WHERE id = #{conversationId} AND user_id = #{userId} FOR UPDATE")
    AgentConversationEntity lockOwnedConversation(
            @Param("conversationId") Long conversationId, @Param("userId") Long userId);

    @Update(
            "UPDATE agent_conversation SET active_run_id = #{runId}, updated_at = NOW() WHERE id = #{conversationId} AND user_id = #{userId} AND active_run_id IS NULL")
    int acquireActiveRun(
            @Param("conversationId") Long conversationId, @Param("userId") Long userId, @Param("runId") Long runId);

    @Update(
            "UPDATE agent_conversation SET active_run_id = NULL, updated_at = NOW() WHERE id = #{conversationId} AND active_run_id = #{runId}")
    int releaseActiveRun(@Param("conversationId") Long conversationId, @Param("runId") Long runId);

    @Update("UPDATE agent_conversation SET active_run_id = NULL, updated_at = NOW() WHERE active_run_id IS NOT NULL")
    int clearAllActiveRuns();
}
