package com.natsu.lightbox.service.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.natsu.lightbox.common.OwnershipGuard;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.AgentMessageEntity;
import com.natsu.lightbox.entity.AgentPendingActionEntity;
import com.natsu.lightbox.entity.AgentRunEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentMessageMapper;
import com.natsu.lightbox.mapper.AgentPendingActionMapper;
import com.natsu.lightbox.mapper.AgentRunEventMapper;
import com.natsu.lightbox.mapper.AgentRunMapper;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.vo.AgentConversationResponse;
import com.natsu.lightbox.vo.AgentMessageResponse;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class AgentConversationService {

    public static final String CONVERSATION_ACTIVE = "active";
    public static final String CONVERSATION_ARCHIVED = "archived";
    public static final String MESSAGE_COMPLETED = "completed";
    public static final String MESSAGE_GENERATING = "generating";
    public static final String MESSAGE_FAILED = "failed";
    public static final String MESSAGE_CANCELLED = "cancelled";
    private static final String DEFAULT_TITLE = "新对话";
    private static final int GENERATED_TITLE_LIMIT = 48;
    private static final int MIN_CONTEXT_MESSAGE_LIMIT = 2;
    private static final int MAX_CONTEXT_MESSAGE_LIMIT = 50;
    private static final int MIN_CONTEXT_TOKEN_BUDGET = 256;

    private final AgentConversationMapper conversationMapper;
    private final AgentMessageMapper messageMapper;
    private final AgentPendingActionMapper pendingActionMapper;
    private final AgentRunMapper runMapper;
    private final AgentRunEventMapper runEventMapper;
    private final ObjectMapper objectMapper;
    private final AiProperties aiProperties;

    public AgentConversationService(
            AgentConversationMapper conversationMapper,
            AgentMessageMapper messageMapper,
            AgentPendingActionMapper pendingActionMapper,
            AgentRunMapper runMapper,
            AgentRunEventMapper runEventMapper,
            ObjectMapper objectMapper,
            AiProperties aiProperties) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.pendingActionMapper = pendingActionMapper;
        this.runMapper = runMapper;
        this.runEventMapper = runEventMapper;
        this.objectMapper = objectMapper;
        this.aiProperties = aiProperties;
    }

    public AgentConversationResponse createConversation(Long userId, String title) {
        AgentConversationEntity conversation = new AgentConversationEntity();
        LocalDateTime now = LocalDateTime.now();
        conversation.setUserId(userId);
        conversation.setTitle(normalizeTitle(title, DEFAULT_TITLE));
        conversation.setStatus(CONVERSATION_ACTIVE);
        conversation.setCreatedAt(now);
        conversation.setUpdatedAt(now);
        conversationMapper.insert(conversation);
        return toConversationResponse(conversation);
    }

    public PageResponse<AgentConversationResponse> listConversations(Long userId, long pageNum, long pageSize) {
        Page<AgentConversationEntity> page = conversationMapper.selectPage(
                new Page<>(pageNum, pageSize),
                new LambdaQueryWrapper<AgentConversationEntity>()
                        .eq(AgentConversationEntity::getUserId, userId)
                        .isNull(AgentConversationEntity::getArchivedAt)
                        .orderByDesc(AgentConversationEntity::getUpdatedAt, AgentConversationEntity::getId));
        return PageResponse.<AgentConversationResponse>builder()
                .pageNum(page.getCurrent())
                .pageSize(page.getSize())
                .total(page.getTotal())
                .records(page.getRecords().stream()
                        .map(this::toConversationResponse)
                        .toList())
                .build();
    }

    public PageResponse<AgentMessageResponse> listMessages(
            Long userId, Long conversationId, long pageNum, long pageSize) {
        getOwnedConversation(userId, conversationId);
        Page<AgentMessageEntity> page = messageMapper.selectPage(
                new Page<>(pageNum, pageSize),
                new LambdaQueryWrapper<AgentMessageEntity>()
                        .eq(AgentMessageEntity::getConversationId, conversationId)
                        .orderByDesc(AgentMessageEntity::getId));
        List<AgentMessageResponse> records = new ArrayList<>(
                page.getRecords().stream().map(this::toMessageResponse).toList());
        Collections.reverse(records);
        return PageResponse.<AgentMessageResponse>builder()
                .pageNum(page.getCurrent())
                .pageSize(page.getSize())
                .total(page.getTotal())
                .records(records)
                .build();
    }

    public AgentConversationResponse updateConversation(
            Long userId, Long conversationId, String title, Boolean archived) {
        AgentConversationEntity conversation = getOwnedConversation(userId, conversationId);
        if (!StringUtils.hasText(title) && archived == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "No conversation changes provided");
        }

        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<AgentConversationEntity> update = new LambdaUpdateWrapper<AgentConversationEntity>()
                .eq(AgentConversationEntity::getId, conversationId)
                .eq(AgentConversationEntity::getUserId, userId)
                .set(AgentConversationEntity::getUpdatedAt, now);
        if (StringUtils.hasText(title)) {
            String normalizedTitle = normalizeTitle(title, DEFAULT_TITLE);
            update.set(AgentConversationEntity::getTitle, normalizedTitle);
            conversation.setTitle(normalizedTitle);
        }
        if (archived != null) {
            LocalDateTime archivedAt = archived ? now : null;
            String status = archived ? CONVERSATION_ARCHIVED : CONVERSATION_ACTIVE;
            update.set(AgentConversationEntity::getArchivedAt, archivedAt)
                    .set(AgentConversationEntity::getStatus, status);
            conversation.setArchivedAt(archivedAt);
            conversation.setStatus(status);
        }
        conversationMapper.update(null, update);
        conversation.setUpdatedAt(now);
        return toConversationResponse(conversation);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteConversation(Long userId, Long conversationId) {
        AgentConversationEntity conversation = conversationMapper.lockOwnedConversation(conversationId, userId);
        if (conversation == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Agent conversation not found");
        }
        if (conversation.getActiveRunId() != null) {
            throw new BusinessException(
                    ResultCode.CONFLICT, "Wait for the current response before deleting this conversation");
        }
        pendingActionMapper.delete(new LambdaQueryWrapper<AgentPendingActionEntity>()
                .eq(AgentPendingActionEntity::getConversationId, conversationId)
                .eq(AgentPendingActionEntity::getUserId, userId));
        runEventMapper.deleteByConversation(conversationId, userId);
        runMapper.delete(new LambdaQueryWrapper<AgentRunEntity>()
                .eq(AgentRunEntity::getConversationId, conversationId)
                .eq(AgentRunEntity::getUserId, userId));
        messageMapper.delete(
                new LambdaQueryWrapper<AgentMessageEntity>().eq(AgentMessageEntity::getConversationId, conversationId));
        conversationMapper.delete(new LambdaQueryWrapper<AgentConversationEntity>()
                .eq(AgentConversationEntity::getId, conversationId)
                .eq(AgentConversationEntity::getUserId, userId));
    }

    public AgentConversationEntity resolveConversation(
            Long userId, Long conversationId, String legacySessionId, String firstQuery) {
        Long resolvedId = conversationId != null ? conversationId : parseLegacyConversationId(legacySessionId);
        if (resolvedId != null) {
            return getOwnedConversation(userId, resolvedId);
        }
        AgentConversationResponse created = createConversation(userId, generatedTitle(firstQuery));
        return getOwnedConversation(userId, created.getId());
    }

    public List<AgentMessage> loadModelContext(Long userId, Long conversationId) {
        getOwnedConversation(userId, conversationId);
        AiProperties.Context contextConfig =
                aiProperties.getContext() == null ? new AiProperties.Context() : aiProperties.getContext();
        int messageLimit = Math.min(
                MAX_CONTEXT_MESSAGE_LIMIT, Math.max(MIN_CONTEXT_MESSAGE_LIMIT, contextConfig.getMaxHistoryMessages()));
        List<AgentMessageEntity> history =
                new ArrayList<>(messageMapper.selectList(new LambdaQueryWrapper<AgentMessageEntity>()
                        .eq(AgentMessageEntity::getConversationId, conversationId)
                        .eq(AgentMessageEntity::getStatus, MESSAGE_COMPLETED)
                        .in(AgentMessageEntity::getRole, "user", "assistant")
                        .orderByDesc(AgentMessageEntity::getId)
                        .last("LIMIT " + messageLimit)));
        Collections.reverse(history);
        List<AgentMessage> messages = history.stream()
                .map(message -> "assistant".equals(message.getRole())
                        ? AgentMessage.assistant(message.getContent())
                        : AgentMessage.user(message.getContent()))
                .toList();
        int tokenBudget = Math.max(MIN_CONTEXT_TOKEN_BUDGET, contextConfig.getMaxHistoryTokens());
        return trimHistoryToBudget(messages, tokenBudget);
    }

    private List<AgentMessage> trimHistoryToBudget(List<AgentMessage> messages, int tokenBudget) {
        List<AgentMessage> selected = new ArrayList<>();
        int remaining = tokenBudget;
        for (int index = messages.size() - 1; index >= 0; index--) {
            AgentMessage message = messages.get(index);
            int messageTokens = estimateTokens(message.getContent()) + 4;
            if (messageTokens <= remaining) {
                selected.add(0, message);
                remaining -= messageTokens;
                continue;
            }
            if (selected.isEmpty() && remaining > 4) {
                String truncated = truncateToTokenBudget(message.getContent(), remaining - 4);
                selected.add(agentMessageForRole(message.getRole(), truncated));
            }
            break;
        }
        return selected;
    }

    private AgentMessage agentMessageForRole(String role, String content) {
        return "assistant".equals(role) ? AgentMessage.assistant(content) : AgentMessage.user(content);
    }

    private String truncateToTokenBudget(String content, int tokenBudget) {
        if (!StringUtils.hasText(content) || estimateTokens(content) <= tokenBudget) {
            return content;
        }
        String suffix = "\n…[truncated]";
        int contentBudget = Math.max(1, tokenBudget - estimateTokens(suffix));
        int low = 0;
        int high = content.length();
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (estimateTokens(content.substring(0, middle)) <= contentBudget) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return content.substring(0, low) + suffix;
    }

    private int estimateTokens(String content) {
        if (!StringUtils.hasText(content)) {
            return 0;
        }
        int asciiCharacters = 0;
        int nonAsciiCharacters = 0;
        for (int offset = 0; offset < content.length(); ) {
            int codePoint = content.codePointAt(offset);
            if (codePoint <= 0x7f) {
                asciiCharacters++;
            } else {
                nonAsciiCharacters++;
            }
            offset += Character.charCount(codePoint);
        }
        return ((asciiCharacters + 3) / 4) + nonAsciiCharacters;
    }

    @Transactional(rollbackFor = Exception.class)
    public AgentTurn beginTurn(Long userId, Long conversationId, String query) {
        return beginTurn(userId, conversationId, query, false);
    }

    /**
     * Starts a turn.
     *
     * @param retry when true the answer is regenerated for a question that is already
     *              stored: no user message is inserted, so a retry does not duplicate
     *              the question in the transcript. The caller removes the old reply
     *              via {@link #prepareRetry(Long, Long, Long)} beforehand.
     */
    @Transactional(rollbackFor = Exception.class)
    public AgentTurn beginTurn(Long userId, Long conversationId, String query, boolean retry) {
        AgentConversationEntity conversation = getOwnedConversation(userId, conversationId);
        LocalDateTime now = LocalDateTime.now();

        Long userMessageId = null;
        if (!retry) {
            AgentMessageEntity userMessage = new AgentMessageEntity();
            userMessage.setConversationId(conversationId);
            userMessage.setRole("user");
            userMessage.setContent(query);
            userMessage.setStatus(MESSAGE_COMPLETED);
            userMessage.setCreatedAt(now);
            userMessage.setUpdatedAt(now);
            messageMapper.insert(userMessage);
            userMessageId = userMessage.getId();
        }

        AgentMessageEntity assistantMessage = new AgentMessageEntity();
        assistantMessage.setConversationId(conversationId);
        assistantMessage.setRole("assistant");
        assistantMessage.setContent("");
        assistantMessage.setStatus(MESSAGE_GENERATING);
        assistantMessage.setCreatedAt(now);
        assistantMessage.setUpdatedAt(now);
        messageMapper.insert(assistantMessage);

        LambdaUpdateWrapper<AgentConversationEntity> update = new LambdaUpdateWrapper<AgentConversationEntity>()
                .eq(AgentConversationEntity::getId, conversationId)
                .eq(AgentConversationEntity::getUserId, userId)
                .set(AgentConversationEntity::getUpdatedAt, now)
                .set(AgentConversationEntity::getStatus, CONVERSATION_ACTIVE)
                .set(AgentConversationEntity::getArchivedAt, null);
        if (!retry && DEFAULT_TITLE.equals(conversation.getTitle())) {
            update.set(AgentConversationEntity::getTitle, generatedTitle(query));
        }
        conversationMapper.update(null, update);
        return new AgentTurn(conversationId, userMessageId, assistantMessage.getId());
    }

    /**
     * Deletes the reply a regeneration replaces.
     *
     * @param assistantMessageId explicit row, or {@code null} for the conversation's
     *                           trailing answer
     */
    @Transactional(rollbackFor = Exception.class)
    public void prepareRetry(Long userId, Long conversationId, Long assistantMessageId) {
        getOwnedConversation(userId, conversationId);
        LambdaQueryWrapper<AgentMessageEntity> query = new LambdaQueryWrapper<AgentMessageEntity>()
                .eq(AgentMessageEntity::getConversationId, conversationId)
                .eq(AgentMessageEntity::getRole, "assistant");
        if (assistantMessageId != null) {
            query.eq(AgentMessageEntity::getId, assistantMessageId);
        } else {
            query.orderByDesc(AgentMessageEntity::getId).last("LIMIT 1");
        }
        AgentMessageEntity previous = messageMapper.selectOne(query);
        if (previous != null) {
            messageMapper.deleteById(previous.getId());
        }
    }

    public void completeAssistant(Long assistantMessageId, String content, String metadataJson) {
        updateAssistant(assistantMessageId, content, MESSAGE_COMPLETED, metadataJson);
    }

    public void failAssistant(Long assistantMessageId, String content, String metadataJson) {
        updateAssistant(assistantMessageId, content, MESSAGE_FAILED, metadataJson);
    }

    public void cancelAssistant(Long assistantMessageId, String content, String metadataJson) {
        updateAssistant(assistantMessageId, content, MESSAGE_CANCELLED, metadataJson);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedMessages() {
        messageMapper.update(
                null,
                new LambdaUpdateWrapper<AgentMessageEntity>()
                        .eq(AgentMessageEntity::getStatus, MESSAGE_GENERATING)
                        .set(AgentMessageEntity::getStatus, MESSAGE_FAILED)
                        .set(AgentMessageEntity::getUpdatedAt, LocalDateTime.now()));
    }

    public void resolveAction(Long userId, Long conversationId, Long assistantMessageId, String actionId, String status)
            throws Exception {
        getOwnedConversation(userId, conversationId);
        AgentMessageEntity message = messageMapper.selectOne(new LambdaQueryWrapper<AgentMessageEntity>()
                .eq(AgentMessageEntity::getId, assistantMessageId)
                .eq(AgentMessageEntity::getConversationId, conversationId)
                .eq(AgentMessageEntity::getRole, "assistant"));
        if (message == null || !StringUtils.hasText(message.getMetadataJson())) {
            return;
        }
        JsonNode metadata = objectMapper.readTree(message.getMetadataJson());
        JsonNode actions = metadata.path("actions");
        if (!actions.isArray()) {
            return;
        }
        boolean changed = false;
        for (JsonNode action : actions) {
            if (action instanceof ObjectNode objectAction
                    && actionId.equals(action.path("actionId").asText())) {
                objectAction.put("status", status);
                changed = true;
            }
        }
        if (changed) {
            messageMapper.update(
                    null,
                    new LambdaUpdateWrapper<AgentMessageEntity>()
                            .eq(AgentMessageEntity::getId, assistantMessageId)
                            .eq(AgentMessageEntity::getConversationId, conversationId)
                            .set(AgentMessageEntity::getMetadataJson, objectMapper.writeValueAsString(metadata))
                            .set(AgentMessageEntity::getUpdatedAt, LocalDateTime.now()));
        }
    }

    private void updateAssistant(Long assistantMessageId, String content, String status, String metadataJson) {
        messageMapper.update(
                null,
                new LambdaUpdateWrapper<AgentMessageEntity>()
                        .eq(AgentMessageEntity::getId, assistantMessageId)
                        .set(AgentMessageEntity::getContent, content == null ? "" : content)
                        .set(AgentMessageEntity::getStatus, status)
                        .set(AgentMessageEntity::getMetadataJson, metadataJson)
                        .set(AgentMessageEntity::getUpdatedAt, LocalDateTime.now()));
    }

    private AgentConversationEntity getOwnedConversation(Long userId, Long conversationId) {
        return OwnershipGuard.getOwned(
                conversationMapper,
                AgentConversationEntity::getId,
                conversationId,
                AgentConversationEntity::getUserId,
                userId,
                ResultCode.NOT_FOUND,
                "Agent conversation not found");
    }

    private Long parseLegacyConversationId(String legacySessionId) {
        if (!StringUtils.hasText(legacySessionId)) {
            return null;
        }
        try {
            return Long.valueOf(legacySessionId.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String generatedTitle(String query) {
        if (!StringUtils.hasText(query)) {
            return DEFAULT_TITLE;
        }
        String normalized = query.replaceAll("\\s+", " ").trim();
        return normalized.length() > GENERATED_TITLE_LIMIT
                ? normalized.substring(0, GENERATED_TITLE_LIMIT) + "…"
                : normalized;
    }

    private String normalizeTitle(String title, String fallback) {
        if (!StringUtils.hasText(title)) {
            return fallback;
        }
        String normalized = title.replaceAll("\\s+", " ").trim();
        return normalized.length() > 120 ? normalized.substring(0, 120) : normalized;
    }

    private AgentConversationResponse toConversationResponse(AgentConversationEntity entity) {
        return AgentConversationResponse.builder()
                .id(entity.getId())
                .title(entity.getTitle())
                .status(entity.getStatus())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .archivedAt(entity.getArchivedAt())
                .build();
    }

    private AgentMessageResponse toMessageResponse(AgentMessageEntity entity) {
        return AgentMessageResponse.builder()
                .id(entity.getId())
                .conversationId(entity.getConversationId())
                .role(entity.getRole())
                .content(entity.getContent())
                .status(entity.getStatus())
                .toolName(entity.getToolName())
                .metadataJson(AgentEvidenceService.publicMetadata(entity.getMetadataJson(), objectMapper))
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    public record AgentTurn(Long conversationId, Long userMessageId, Long assistantMessageId) {}
}
