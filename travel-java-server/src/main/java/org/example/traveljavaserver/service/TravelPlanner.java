package org.example.traveljavaserver.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.vo.TravelRecommendVO;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

/**
 * v3：行程生成的 LLM 调用层（T1）。
 * 用 Spring AI ChatClient 的 Structured Output（.entity）替代 v2 的
 * "手写 JSON 结构提示词 + extractJson 正则提取 + ObjectMapper 反序列化"。
 * 单独成类，便于在缓存测试中 mock 掉真实 LLM 调用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TravelPlanner {

    static final String SYSTEM_PLANNER =
            "你是一个专业的旅游规划师。根据用户提供的城市、预算、天数生成详细行程，" +
                    "包含每天上午/下午/晚上的安排、景点介绍、交通建议和预算分配。";

    private final ChatClient chatClient;

    public TravelRecommendVO plan(String city, Integer days, Double budget) {
        TravelRecommendVO result = chatClient.prompt()
                .system(SYSTEM_PLANNER)
                .user(buildUserPrompt(city, budget, days))
                .call()
                .entity(TravelRecommendVO.class);
        if (result == null) {
            throw new IllegalStateException("结构化输出解析结果为空");
        }
        if (result.getSuccess() == null) {
            result.setSuccess(true);
        }
        return result;
    }

    String buildUserPrompt(String city, Double budget, Integer days) {
        return "请为用户生成一份旅游规划：\n" +
                "- 目的地城市：" + city + "\n" +
                "- 预算：" + budget + "元\n" +
                "- 旅行天数：" + days + "天\n\n" +
                "要求：\n" +
                "1. 每天包含上午、下午、晚上的行程安排，并给出景点介绍与交通建议；\n" +
                "2. 给出住宿、餐饮、交通、门票、其他五项预算分配；\n" +
                "3. 给出温馨提示与注意事项；\n" +
                "4. 天数必须与要求一致。";
    }
}
