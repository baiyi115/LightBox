package com.natsu.lightbox.service.demo;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.entity.FolderEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.OperationLogEntity;
import com.natsu.lightbox.entity.TagEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.mapper.FolderMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.OperationLogMapper;
import com.natsu.lightbox.mapper.TagMapper;
import com.natsu.lightbox.mapper.UserMapper;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DemoWorkspaceDataCleaner {

    private final NoteMapper noteMapper;
    private final FolderMapper folderMapper;
    private final TagMapper tagMapper;
    private final AgentConversationMapper conversationMapper;
    private final OperationLogMapper operationLogMapper;
    private final DemoSessionMapper demoSessionMapper;
    private final UserMapper userMapper;

    public DemoWorkspaceDataCleaner(NoteMapper noteMapper,
                                    FolderMapper folderMapper,
                                    TagMapper tagMapper,
                                    AgentConversationMapper conversationMapper,
                                    OperationLogMapper operationLogMapper,
                                    DemoSessionMapper demoSessionMapper,
                                    UserMapper userMapper) {
        this.noteMapper = noteMapper;
        this.folderMapper = folderMapper;
        this.tagMapper = tagMapper;
        this.conversationMapper = conversationMapper;
        this.operationLogMapper = operationLogMapper;
        this.demoSessionMapper = demoSessionMapper;
        this.userMapper = userMapper;
    }

    @Transactional(rollbackFor = Exception.class)
    public DemoCleanupTarget deleteSession(String sessionId) {
        DemoSessionEntity session = demoSessionMapper.selectById(sessionId);
        if (session == null) {
            return null;
        }
        Long userId = session.getUserId();
        List<Long> noteIds = clearWorkspace(userId);
        operationLogMapper.delete(new LambdaQueryWrapper<OperationLogEntity>()
            .and(wrapper -> wrapper
                .eq(OperationLogEntity::getDemoSessionId, sessionId)
                .or()
                .eq(OperationLogEntity::getSubjectUserId, userId)));
        demoSessionMapper.deleteById(sessionId);
        userMapper.deleteById(userId);
        return new DemoCleanupTarget(sessionId, userId, List.copyOf(noteIds));
    }

    @Transactional(rollbackFor = Exception.class)
    public List<Long> clearWorkspace(Long userId) {
        List<Long> noteIds = noteMapper.selectIdsByUserId(userId);
        conversationMapper.delete(new LambdaQueryWrapper<AgentConversationEntity>()
            .eq(AgentConversationEntity::getUserId, userId));
        noteMapper.delete(new LambdaQueryWrapper<NoteEntity>()
            .eq(NoteEntity::getUserId, userId));
        folderMapper.delete(new LambdaQueryWrapper<FolderEntity>()
            .eq(FolderEntity::getUserId, userId));
        tagMapper.delete(new LambdaQueryWrapper<TagEntity>()
            .eq(TagEntity::getUserId, userId));
        return List.copyOf(noteIds);
    }
}
