package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.AgentMessageEntity;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface AgentMessageMapper extends BaseMapper<AgentMessageEntity> {

    @org.apache.ibatis.annotations.Update("UPDATE agent_message m JOIN agent_conversation c ON c.id=m.conversation_id "
            + "SET m.metadata_json=JSON_REMOVE(m.metadata_json,'$.evidenceSnapshots') "
            + "WHERE c.user_id=#{userId} AND JSON_VALID(m.metadata_json) "
            + "AND JSON_CONTAINS(m.metadata_json,CONCAT('{\"noteId\":',#{noteId},'}'),'$.evidenceSnapshots')")
    int deleteEvidenceForNote(@Param("userId") Long userId, @Param("noteId") Long noteId);

    @org.apache.ibatis.annotations.Update(
            "UPDATE agent_message SET metadata_json=JSON_REMOVE(metadata_json,'$.evidenceSnapshots') "
                    + "WHERE JSON_VALID(metadata_json) AND JSON_UNQUOTE(JSON_EXTRACT(metadata_json,'$.evidenceSnapshots[0].expiresAt')) <= #{now}")
    int deleteExpiredEvidence(@Param("now") String now);

    /** Demo clone: message bodies go in by chunk instead of one insert each. */
    @Insert("<script>INSERT INTO agent_message (conversation_id, role, content, status, tool_name, metadata_json, "
            + "created_at, updated_at) VALUES "
            + "<foreach item='m' collection='messages' separator=','>"
            + "(#{m.conversationId}, #{m.role}, #{m.content}, #{m.status}, "
            + "#{m.toolName,jdbcType=VARCHAR}, #{m.metadataJson,jdbcType=VARCHAR}, "
            + "#{m.createdAt}, #{m.updatedAt})"
            + "</foreach></script>")
    int insertBatch(@Param("messages") List<AgentMessageEntity> messages);
}
