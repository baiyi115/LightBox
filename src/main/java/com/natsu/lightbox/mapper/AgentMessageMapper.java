package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.AgentMessageEntity;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface AgentMessageMapper extends BaseMapper<AgentMessageEntity> {

    /** Demo clone: message bodies go in by chunk instead of one insert each. */
    @Insert(
            "<script>INSERT INTO agent_message (conversation_id, role, content, status, tool_name, metadata_json, "
                    + "created_at, updated_at) VALUES "
                    + "<foreach item='m' collection='messages' separator=','>"
                    + "(#{m.conversationId}, #{m.role}, #{m.content}, #{m.status}, "
                    + "#{m.toolName,jdbcType=VARCHAR}, #{m.metadataJson,jdbcType=VARCHAR}, "
                    + "#{m.createdAt}, #{m.updatedAt})"
                    + "</foreach></script>")
    int insertBatch(@Param("messages") List<AgentMessageEntity> messages);
}
