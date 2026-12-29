package org.example.traveljavaserver.service;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ChatStreamServiceMessageTest {

    @Test
    void convertsHistoryWithToolCallsIntoSpringAiMessages() {
        Map<String, Object> assistant = new LinkedHashMap<>();
        assistant.put("role", "assistant");
        assistant.put("content", "我来查一下");
        Map<String, Object> fn = Map.of("name", "search_attractions",
                "arguments", "{\"city\":\"北京\",\"keyword\":\"美食\"}");
        Map<String, Object> call = Map.of("id", "call_1", "type", "function", "function", fn);
        assistant.put("tool_calls", List.of(call));

        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("role", "tool");
        tool.put("tool_call_id", "call_1");
        tool.put("name", "search_attractions");
        tool.put("content", "[{\"name\":\"全聚德烤鸭\"}]");

        List<Map<String, Object>> history = List.of(
                Map.of("role", "user", "content", "北京有什么美食"),
                assistant,
                tool,
                Map.of("role", "assistant", "content", "北京有全聚德烤鸭")
        );

        List<Message> messages = ChatStreamService.toSpringAiMessages(history);

        assertEquals(4, messages.size());
        assertInstanceOf(UserMessage.class, messages.get(0));
        assertInstanceOf(AssistantMessage.class, messages.get(1));
        AssistantMessage assistantMessage = (AssistantMessage) messages.get(1);
        assertEquals("我来查一下", assistantMessage.getText());
        assertEquals(1, assistantMessage.getToolCalls().size());
        assertEquals("call_1", assistantMessage.getToolCalls().get(0).id());
        assertEquals("search_attractions", assistantMessage.getToolCalls().get(0).name());

        assertInstanceOf(ToolResponseMessage.class, messages.get(2));
        ToolResponseMessage toolMessage = (ToolResponseMessage) messages.get(2);
        assertEquals(1, toolMessage.getResponses().size());
        assertEquals("call_1", toolMessage.getResponses().get(0).id());
        assertEquals("search_attractions", toolMessage.getResponses().get(0).name());
        assertEquals("[{\"name\":\"全聚德烤鸭\"}]", toolMessage.getResponses().get(0).responseData());

        assertInstanceOf(AssistantMessage.class, messages.get(3));
        assertEquals("北京有全聚德烤鸭", messages.get(3).getText());
    }

    @Test
    void convertsPlainMessagesAndIgnoresUnknownRoles() {
        List<Map<String, Object>> history = List.of(
                Map.of("role", "user", "content", "你好"),
                Map.of("role", "assistant", "content", "你好，我是旅游助手"),
                Map.of("role", "unknown", "content", "ignored")
        );

        List<Message> messages = ChatStreamService.toSpringAiMessages(history);

        assertEquals(2, messages.size());
        assertInstanceOf(UserMessage.class, messages.get(0));
        assertInstanceOf(AssistantMessage.class, messages.get(1));
    }
}
