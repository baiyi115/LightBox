package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.AgentConversationEntity;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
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

    /** Demo clone: ids come back in VALUES order so messages can be attached afterwards. */
    @Insert("<script>INSERT INTO agent_conversation (user_id, title, status, created_at, updated_at, archived_at) "
            + "VALUES <foreach item='c' collection='conversations' separator=','>"
            + "(#{c.userId}, #{c.title}, #{c.status}, #{c.createdAt}, #{c.updatedAt}, "
            + "#{c.archivedAt,jdbcType=TIMESTAMP})</foreach></script>")
    @Options(useGeneratedKeys = true, keyProperty = "conversations.id")
    int insertBatch(@Param("conversations") List<AgentConversationEntity> conversations);
}
