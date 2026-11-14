package com.natsu.lightbox.service.agent;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.service.ai.AiProperties;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Token budgeting / compaction for agent LLM requests. */
@Component
public class AgentContextBudget {

    private static final int MIN_REQUEST_TOKEN_BUDGET = 12000;
    private static final int TOOL_SCHEMA_TOKEN_RESERVE = 1200;

    private final AiProperties aiProperties;

    public AgentContextBudget(AiProperties aiProperties) {
        this.aiProperties = aiProperties;
    }

    public List<AgentMessage> fitRequestBudget(
            List<AgentMessage> messages, AgentMessage currentUserMessage, AgentMessage currentNoteMessage) {
        return fitRequestBudget(messages, currentUserMessage, currentNoteMessage, null);
    }

    public List<AgentMessage> fitRequestBudget(
            List<AgentMessage> messages,
            AgentMessage currentUserMessage,
            AgentMessage currentNoteMessage,
            AgentMessage workingMemory) {
        if (workingMemory != null) {
            messages = new ArrayList<>(messages);
            // Working memory is rebuilt after every tool round, so it must not sit
            // near the front: providers cache a request by its longest unchanged
            // prefix, and an early-changing message would invalidate every token
            // after it on each round. Appended last, the whole conversation prefix
            // stays byte-identical and only the memory tail is re-billed.
            messages.add(workingMemory);
        }
        int requestBudget = Math.max(MIN_REQUEST_TOKEN_BUDGET, contextConfig().getMaxRequestTokens());
        int messageBudget = Math.max(1024, requestBudget - TOOL_SCHEMA_TOKEN_RESERVE);
        List<MessageGroup> groups = groupMessages(messages);
        Set<Integer> selected = new HashSet<>();
        Set<AgentMessage> requiredMessages = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        requiredMessages.add(messages.get(0));
        requiredMessages.add(currentUserMessage);
        if (workingMemory != null) requiredMessages.add(workingMemory);
        if (currentNoteMessage != null) {
            requiredMessages.add(currentNoteMessage);
        }

        // The newest tool exchange is the evidence this round is built on. It is
        // normally the last group, but working memory sits behind it, so match the
        // newest exchange itself rather than "whatever comes last".
        int newestToolExchange = -1;
        for (int index = 0; index < groups.size(); index++) {
            if (groups.get(index).toolExchange()) newestToolExchange = index;
        }

        int usedTokens = 0;
        for (int index = 0; index < groups.size(); index++) {
            MessageGroup group = groups.get(index);
            boolean required =
                    group.messages().stream().anyMatch(requiredMessages::contains) || index == newestToolExchange;
            if (required) {
                selected.add(index);
                usedTokens += estimateGroupTokens(group);
            }
        }

        for (int index = groups.size() - 1; index >= 0; index--) {
            if (selected.contains(index)) {
                continue;
            }
            int groupTokens = estimateGroupTokens(groups.get(index));
            if (usedTokens + groupTokens <= messageBudget) {
                selected.add(index);
                usedTokens += groupTokens;
            } else {
                break;
            }
        }

        List<AgentMessage> result = new ArrayList<>();
        for (int index = 0; index < groups.size(); index++) {
            if (selected.contains(index)) {
                result.addAll(groups.get(index).messages());
            }
        }
        if (estimateMessagesTokens(result) <= messageBudget) {
            return result;
        }
        List<AgentMessage> compacted = result;
        for (int toolBudget : new int[] {768, 256, 128}) {
            compacted = result.stream()
                    .map(message -> message == workingMemory
                            ? message
                            : compactMessage(message, currentUserMessage, currentNoteMessage, toolBudget))
                    .toList();
            if (estimateMessagesTokens(compacted) <= messageBudget) return compacted;
        }
        throw new BusinessException(ResultCode.BAD_REQUEST, "Agent context exceeds the configured request budget");
    }

    public int maxToolResultTokens() {
        return Math.max(128, contextConfig().getMaxToolResultTokens());
    }

    public String limitText(String content, int maxLength) {
        if (!StringUtils.hasText(content)) {
            return "";
        }
        String trimmed = content.trim();
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) + "\n...[truncated]" : trimmed;
    }

    public String limitContext(String content) {
        return limitText(content, 2500);
    }

    public String limitToTokenBudget(String value, int tokenBudget) {
        int normalizedBudget = Math.max(128, tokenBudget);
        if (!StringUtils.hasText(value) || estimateTokens(value) <= normalizedBudget) {
            return value;
        }
        String suffix = "\n...[truncated]";
        int contentBudget = Math.max(1, normalizedBudget - estimateTokens(suffix));
        int low = 0;
        int high = value.length();
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (estimateTokens(value.substring(0, middle)) <= contentBudget) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        if (low > 0
                && low < value.length()
                && Character.isHighSurrogate(value.charAt(low - 1))
                && Character.isLowSurrogate(value.charAt(low))) {
            low--;
        }
        return value.substring(0, low) + suffix;
    }

    private AgentMessage compactMessage(
            AgentMessage message, AgentMessage currentUserMessage, AgentMessage currentNoteMessage, int toolBudget) {
        if (message.hasToolCalls()) {
            List<AgentToolCall> calls = message.getToolCalls().stream()
                    .map(call -> AgentToolCall.request(
                            call.id(), call.name(), estimateTokens(call.arguments()) > 256 ? "{}" : call.arguments()))
                    .toList();
            return AgentMessage.assistantWithToolCalls(calls);
        }
        if ("tool".equals(message.getRole())) {
            return AgentMessage.tool(
                    message.getToolCallId(),
                    message.getToolCallName(),
                    limitToTokenBudget(message.getContent(), toolBudget));
        }
        int contentBudget;
        if (message == currentUserMessage) {
            contentBudget = 3000;
        } else if (message == currentNoteMessage) {
            contentBudget = 1500;
        } else if ("system".equals(message.getRole())) {
            contentBudget = 1600;
        } else {
            contentBudget = 1600;
        }
        String content = limitToTokenBudget(message.getContent(), contentBudget);
        AgentMessage compacted = "assistant".equals(message.getRole())
                ? AgentMessage.assistant(content)
                : "system".equals(message.getRole()) ? AgentMessage.system(content) : AgentMessage.user(content);
        if ("current_note_evidence".equals(message.getToolCallName()))
            compacted.setToolCallName("current_note_evidence");
        return compacted;
    }

    private int estimateMessagesTokens(List<AgentMessage> messages) {
        return estimateGroupTokens(new MessageGroup(messages, false));
    }

    private List<MessageGroup> groupMessages(List<AgentMessage> messages) {
        List<MessageGroup> groups = new ArrayList<>();
        for (int index = 0; index < messages.size(); ) {
            AgentMessage message = messages.get(index);
            if (message.hasToolCalls()) {
                List<AgentMessage> exchange = new ArrayList<>();
                exchange.add(message);
                index++;
                while (index < messages.size()
                        && "tool".equals(messages.get(index).getRole())) {
                    exchange.add(messages.get(index++));
                }
                groups.add(new MessageGroup(exchange, true));
            } else {
                groups.add(new MessageGroup(List.of(message), false));
                index++;
            }
        }
        return groups;
    }

    private int estimateGroupTokens(MessageGroup group) {
        int tokens = 0;
        for (AgentMessage message : group.messages()) {
            tokens += 4 + estimateTokens(message.getContent());
            if (message.getToolCallId() != null) {
                tokens += estimateTokens(message.getToolCallId()) + estimateTokens(message.getToolCallName());
            }
            if (message.getToolCalls() != null) {
                for (AgentToolCall toolCall : message.getToolCalls()) {
                    tokens += 8 + estimateTokens(toolCall.name()) + estimateTokens(toolCall.arguments());
                }
            }
        }
        return tokens;
    }

    /** CJK counts as one token per code point, ASCII as roughly four characters per token. */
    public int estimateTokens(String value) {
        if (!StringUtils.hasText(value)) {
            return 0;
        }
        int asciiCharacters = 0;
        int nonAsciiCharacters = 0;
        for (int offset = 0; offset < value.length(); ) {
            int codePoint = value.codePointAt(offset);
            if (codePoint <= 0x7f) {
                asciiCharacters++;
            } else {
                nonAsciiCharacters++;
            }
            offset += Character.charCount(codePoint);
        }
        return ((asciiCharacters + 3) / 4) + nonAsciiCharacters;
    }

    private AiProperties.Context contextConfig() {
        return aiProperties.getContext() == null ? new AiProperties.Context() : aiProperties.getContext();
    }

    private record MessageGroup(List<AgentMessage> messages, boolean toolExchange) {}
}
