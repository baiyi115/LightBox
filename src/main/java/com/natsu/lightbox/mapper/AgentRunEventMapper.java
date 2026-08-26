package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.AgentRunEventEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentRunEventMapper extends BaseMapper<AgentRunEventEntity> {

    @Select("SELECT COALESCE(MAX(seq), 0) FROM agent_run_event WHERE run_id = #{runId}")
    long selectMaxSeqByRunId(@Param("runId") Long runId);
}
