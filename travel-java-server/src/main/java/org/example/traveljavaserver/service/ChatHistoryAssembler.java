package org.example.traveljavaserver.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.entity.ChatMessage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * v3 上下文修复：把落库的聊天记录装配成合法的 LLM 历史消息。
 *
 * 解决 v2 的两个问题：
 * 1. 历史窗口取的是"最早"消息（orderByAsc + LIMIT），超过窗口后上下文不再更新；
 *   这里按时间正序输入，只保留最新 maxHistory 条 user/assistant（tool 消息随其所属轮次保留）。
 * 2. v2 丢弃 tool 消息；若简单补回又会因缺少配对的 assistant tool_calls 被 OpenAI 兼容接口拒绝。
 *   这里按 OpenAI 协议做配对校验：只有带完整 tool 响应的 assistant tool_calls 才保留，
 *   孤立 tool 消息、响应不完整的 tool_calls 一律丢弃。
 */
@Slf4j
@Component
public class ChatHistoryAssembler {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * @param ascMessages 按时间正序排列的原始消息（含 user / assistant / tool）
     * @param maxHistory  最多保留多少条 user/assistant 消息（tool 消息不计数）
     * @return 可直接发给 LLM 的历史消息列表（role/content，必要时带 OpenAI 标准 tool_calls）
     */
    public List<Map<String, Object>> assemble(List<ChatMessage> ascMessages, int maxHistory) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (ascMessages == null || ascMessages.isEmpty() || maxHistory <= 0) {
            return result;
        }

        int start = findWindowStart(ascMessages, maxHistory);
        List<ChatMessage> window = ascMessages.subList(start, ascMessages.size());

        PendingToolBlock pending = null;
        for (ChatMessage msg : window) {
            String role = msg.getRole();
            if ("assistant".equals(role)) {
                pending = flush(pending, result);
                List<Map<String, Object>> toolCalls = parseToolCalls(msg.getToolCalls());
                String content = nullToEmpty(msg.getContent());
                if (toolCalls.isEmpty()) {
                    result.add(assistantMessage(content));
                } else {
                    pending = new PendingToolBlock(content, toolCalls);
                }
            } else if ("tool".equals(role)) {
                if (pending != null) {
                    pending.acceptToolResponse(msg);
                    if (pending.isComplete()) {
                        pending = flush(pending, result);
                    }
                }
                // 没有匹配的 assistant tool_calls 的孤立 tool 消息：丢弃
            } else if ("user".equals(role)) {
                pending = flush(pending, result);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("role", "user");
                m.put("content", nullToEmpty(msg.getContent()));
                result.add(m);
            }
            // 其他未知 role 忽略
        }
        flush(pending, result);
        return result;
    }

    /** 从后往前数 maxHistory 条 user/assistant，返回窗口起始下标。 */
    private int findWindowStart(List<ChatMessage> messages, int maxHistory) {
        int count = 0;
        for (int i = messages.size() - 1; i >= 0; i--) {
            String role = messages.get(i).getRole();
            if ("user".equals(role) || "assistant".equals(role)) {
                count++;
                if (count == maxHistory) {
                    return i;
                }
            }
        }
        return 0;
    }

    /**
     * 结束当前 pending 块：
     * - 全部 tool_calls 都有响应：按顺序输出 assistant（带 tool_calls）+ 对应 tool 消息；
     * - 响应不完整：丢弃 tool_calls 与 tool 消息，仅保留 assistant 的文本内容（如有）。
     */
    private PendingToolBlock flush(PendingToolBlock pending, List<Map<String, Object>> out) {
        if (pending == null) {
            return null;
        }
        if (pending.isComplete()) {
            Map<String, Object> assistant = assistantMessage(pending.content);
            assistant.put("tool_calls", pending.toolCalls);
            out.add(assistant);
            for (Map<String, Object> call : pending.toolCalls) {
                String id = String.valueOf(call.get("id"));
                out.add(pending.responses.get(id));
            }
        } else if (!pending.content.isBlank()) {
            out.add(assistantMessage(pending.content));
        }
        return null;
    }

    private Map<String, Object> assistantMessage(String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", "assistant");
        m.put("content", content);
        return m;
    }

    /** 解析落库的 tool_calls（OpenAI 标准结构）；兼容简化的 {id,name,arguments}。 */
    private List<Map<String, Object>> parseToolCalls(String toolCallsJson) {
        if (toolCallsJson == null || toolCallsJson.isBlank()) {
            return List.of();
        }
        try {
            List<Map<String, Object>> raw = objectMapper.readValue(toolCallsJson, new TypeReference<>() {});
            List<Map<String, Object>> normalized = new ArrayList<>();
            for (Map<String, Object> item : raw) {
                Object idObj = item.get("id");
                if (idObj == null || String.valueOf(idObj).isBlank()) {
                    continue;
                }
                String id = String.valueOf(idObj);
                String name;
                String arguments;
                Object fn = item.get("function");
                if (fn instanceof Map<?, ?> fnMap) {
                    name = fnMap.get("name") == null ? "" : String.valueOf(fnMap.get("name"));
                    arguments = fnMap.get("arguments") == null ? "" : String.valueOf(fnMap.get("arguments"));
                } else {
                    name = item.get("name") == null ? "" : String.valueOf(item.get("name"));
                    arguments = item.get("arguments") == null ? "" : String.valueOf(item.get("arguments"));
                }
                if (name.isBlank()) {
                    continue;
                }
                Map<String, Object> function = new LinkedHashMap<>();
                function.put("name", name);
                function.put("arguments", arguments);
                Map<String, Object> call = new LinkedHashMap<>();
                call.put("id", id);
                call.put("type", "function");
                call.put("function", function);
                normalized.add(call);
            }
            return normalized;
        } catch (Exception e) {
            log.warn("[history] invalid tool_calls JSON ignored: {}", e.getMessage());
            return List.of();
        }
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private final class PendingToolBlock {
        private final String content;
        private final List<Map<String, Object>> toolCalls;
        private final Set<String> expectedIds = new LinkedHashSet<>();
        private final Map<String, Map<String, Object>> responses = new LinkedHashMap<>();

        private PendingToolBlock(String content, List<Map<String, Object>> toolCalls) {
            this.content = content;
            this.toolCalls = toolCalls;
            for (Map<String, Object> call : toolCalls) {
                expectedIds.add(String.valueOf(call.get("id")));
            }
        }

        private void acceptToolResponse(ChatMessage msg) {
            String callId = msg.getToolCallId();
            if (callId == null || !expectedIds.contains(callId) || responses.containsKey(callId)) {
                return;
            }
            Map<String, Object> tool = new LinkedHashMap<>();
            tool.put("role", "tool");
            tool.put("tool_call_id", callId);
            String name = msg.getToolName();
            if (name != null && !name.isBlank()) {
                tool.put("name", name);
            }
            tool.put("content", nullToEmpty(msg.getContent()));
            responses.put(callId, tool);
        }

        private boolean isComplete() {
            return responses.keySet().containsAll(expectedIds);
        }
    }
}
