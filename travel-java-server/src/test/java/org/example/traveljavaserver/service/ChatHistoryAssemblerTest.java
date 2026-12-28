package org.example.traveljavaserver.service;

import org.example.traveljavaserver.entity.ChatMessage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 上下文修复单测（纯函数，不启动 Spring / 不调用 LLM）：
 * 1) 最新窗口；2) tool 消息与 assistant tool_calls 配对；3) 孤立/不完整工具消息过滤。
 */
class ChatHistoryAssemblerTest {

    private final ChatHistoryAssembler assembler = new ChatHistoryAssembler();

    @Test
    void keepsLatestWindowWhenHistoryExceedsLimit() {
        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            messages.add(msg("user", "u" + i, null, null, null));
            messages.add(msg("assistant", "a" + i, null, null, null));
        }

        List<Map<String, Object>> out = assembler.assemble(messages, 8);

        assertEquals(8, out.size());
        assertEquals("u7", out.get(0).get("content"));
        assertEquals("a10", out.get(7).get("content"));
        assertTrue(out.stream().noneMatch(m -> "u1".equals(m.get("content"))));
        assertTrue(out.stream().noneMatch(m -> "a6".equals(m.get("content"))));
    }

    @Test
    void keepsAssistantToolCallsPairedWithToolResponse() {
        String toolCalls = "[{\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"search_attractions\",\"arguments\":\"{\\\"city\\\":\\\"北京\\\",\\\"keyword\\\":\\\"美食\\\"}\"}}]";
        List<ChatMessage> messages = List.of(
                msg("user", "北京有哪些美食", null, null, null),
                msg("assistant", "我来查一下", null, null, toolCalls),
                msg("tool", "[{\"name\":\"全聚德烤鸭\"}]", "search_attractions", "call_1", null),
                msg("assistant", "北京有全聚德烤鸭等美食", null, null, null)
        );

        List<Map<String, Object>> out = assembler.assemble(messages, 8);

        assertEquals(4, out.size());
        assertEquals(List.of("user", "assistant", "tool", "assistant"),
                out.stream().map(m -> m.get("role")).toList());

        Map<String, Object> assistantWithTools = out.get(1);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> calls = (List<Map<String, Object>>) assistantWithTools.get("tool_calls");
        assertNotNull(calls);
        assertEquals(1, calls.size());
        assertEquals("call_1", calls.get(0).get("id"));
        assertEquals("function", calls.get(0).get("type"));

        Map<String, Object> toolMsg = out.get(2);
        assertEquals("call_1", toolMsg.get("tool_call_id"));
        assertEquals("search_attractions", toolMsg.get("name"));
    }

    @Test
    void dropsOrphanToolMessages() {
        List<ChatMessage> messages = List.of(
                msg("user", "u1", null, null, null),
                msg("tool", "orphan result", "get_weather", "call_missing", null),
                msg("assistant", "a1", null, null, null)
        );

        List<Map<String, Object>> out = assembler.assemble(messages, 8);

        assertEquals(List.of("user", "assistant"), out.stream().map(m -> m.get("role")).toList());
        assertEquals(2, out.size());
    }

    @Test
    void stripsIncompleteToolCallsAndTheirResponses() {
        String toolCalls = "[{\"id\":\"call_2\",\"type\":\"function\",\"function\":{\"name\":\"get_weather\",\"arguments\":\"{\\\"city\\\":\\\"上海\\\"}\"}}]";
        List<ChatMessage> messages = List.of(
                msg("user", "查上海天气", null, null, null),
                msg("assistant", "我来查询", null, null, toolCalls),
                msg("user", "算了，换个问题", null, null, null)
        );

        List<Map<String, Object>> out = assembler.assemble(messages, 8);

        assertEquals(List.of("user", "assistant", "user"), out.stream().map(m -> m.get("role")).toList());
        assertFalse(out.get(1).containsKey("tool_calls"));
        assertEquals("我来查询", out.get(1).get("content"));
    }

    @Test
    void normalizesLegacySimplifiedToolCallsFormat() {
        String legacy = "[{\"id\":\"call_3\",\"name\":\"get_weather\",\"arguments\":\"{\\\"city\\\":\\\"成都\\\"}\"}]";
        List<ChatMessage> messages = List.of(
                msg("user", "查成都天气", null, null, null),
                msg("assistant", "", null, null, legacy),
                msg("tool", "{\"weather\":\"晴\"}", "get_weather", "call_3", null)
        );

        List<Map<String, Object>> out = assembler.assemble(messages, 8);

        assertEquals(3, out.size());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> calls = (List<Map<String, Object>>) out.get(1).get("tool_calls");
        assertEquals("call_3", calls.get(0).get("id"));
        assertEquals("function", calls.get(0).get("type"));
        @SuppressWarnings("unchecked")
        Map<String, Object> fn = (Map<String, Object>) calls.get(0).get("function");
        assertEquals("get_weather", fn.get("name"));
    }

    private ChatMessage msg(String role, String content, String toolName, String toolCallId, String toolCalls) {
        ChatMessage m = new ChatMessage();
        m.setRole(role);
        m.setContent(content);
        m.setToolName(toolName);
        m.setToolCallId(toolCallId);
        m.setToolCalls(toolCalls);
        return m;
    }
}
