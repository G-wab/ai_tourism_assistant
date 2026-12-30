package org.example.traveljavaserver.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会话历史消息（仅面向展示）：只包含 user / assistant 的最终文本，
 * 不暴露 tool 记录、工具调用参数与 tool_calls 等内部上下文。
 */
@Data
public class ChatMessageVO {
    private Long id;
    private String role;
    private String content;
    private LocalDateTime createdAt;
}
