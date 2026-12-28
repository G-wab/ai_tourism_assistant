package org.example.traveljavaserver.tool;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具注册中心：以 name() 为 key 存放，支持运行时新增工具。
 *
 * @deprecated v3 起由 Spring AI 的 {@code .tools(bean...)} 托管工具注册与调用，
 *             本类仅保留给 legacy /chat 链路，T3 完成后退役。
 */
@Deprecated
@Component
public class ToolRegistry {

    private final Map<String, Tool> tools = new LinkedHashMap<>();

    public ToolRegistry(List<Tool> toolBeans) {
        for (Tool t : toolBeans) {
            register(t);
        }
    }

    public void register(Tool tool) {
        tools.put(tool.name(), tool);
    }

    public Tool get(String name) {
        return tools.get(name);
    }

    /** 提供给 LLM 的工具定义列表 */
    public List<Map<String, Object>> definitions() {
        return tools.values().stream().map(Tool::definition).toList();
    }
}