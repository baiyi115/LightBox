package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.AgentRunEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AgentRunMapper extends BaseMapper<AgentRunEntity> {
    @org.apache.ibatis.annotations.Select("SELECT * FROM agent_run WHERE id = #{runId} FOR UPDATE")
    AgentRunEntity lockRun(@org.apache.ibatis.annotations.Param("runId") Long runId);

    @org.apache.ibatis.annotations.Update("UPDATE agent_message m JOIN agent_run r "
            + "ON r.assistant_message_id = m.id AND r.conversation_id = m.conversation_id "
            + "SET m.status = 'failed', m.updated_at = NOW() "
            + "WHERE r.status IN ('CREATED', 'RUNNING') AND m.role = 'assistant' AND m.status = 'generating'")
    int failInterruptedAssistantMessages();

    @org.apache.ibatis.annotations.Update("UPDATE agent_run SET last_event_seq = #{seq} WHERE id = #{runId}")
    int advanceEventSequence(
            @org.apache.ibatis.annotations.Param("runId") Long runId,
            @org.apache.ibatis.annotations.Param("seq") long seq);

    @org.apache.ibatis.annotations.Update("UPDATE agent_run SET events_complete = FALSE WHERE id = #{runId}")
    int markEventsIncomplete(@org.apache.ibatis.annotations.Param("runId") Long runId);
}
