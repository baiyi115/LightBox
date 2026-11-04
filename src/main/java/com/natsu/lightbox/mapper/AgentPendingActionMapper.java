package com.natsu.lightbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.natsu.lightbox.entity.AgentPendingActionEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AgentPendingActionMapper extends BaseMapper<AgentPendingActionEntity> {
    @org.apache.ibatis.annotations.Select(
            "SELECT * FROM agent_pending_action WHERE action_id=#{actionId} AND user_id=#{userId} FOR UPDATE")
    AgentPendingActionEntity lockAction(
            @org.apache.ibatis.annotations.Param("userId") Long userId,
            @org.apache.ibatis.annotations.Param("actionId") String actionId);
}
