package org.example.traveljavaserver.tool;

import java.util.Map;

/**
 * Function Calling 工具统一接口。
 * 每个工具需要：
 *   1. 提供 OpenAI 协议的工具定义（name/description/parameters）
 *   2. 执行调用并返回 JSON 字符串作为 tool result
 *
 * @deprecated v3 起工具改用 Spring AI {@code @Tool}/{@code @ToolParam} 注解；
 *             本接口仅供 Day 1 尚未迁移的 legacy /chat 链路使用，T3 完成后移除主链路引用。
 */
@Deprecated
public interface Tool {

    /** 工具名（英文，与工具定义中保持一致） */
    String name();

    /** OpenAI Function Calling 工具定义（用于 messages 中的 tools 字段） */
    Map<String, Object> definition();

    /**
     * 执行工具
     * @param arguments  LLM 通过 Function Calling 解析出的参数 JSON
     * @return 工具结果（字符串，会作为 role=tool 的消息回传 LLM）
     */
    String execute(String arguments) throws Exception;
}