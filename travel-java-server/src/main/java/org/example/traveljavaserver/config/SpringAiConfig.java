package org.example.traveljavaserver.config;

import com.openai.core.Timeout;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.http.okhttp.OpenAiHttpClientBuilderCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * v3 配置：ChatClient Bean + Caffeine 缓存开关。
 * Builder 由 spring-ai-starter-model-openai 自动装配（读取 spring.ai.openai.*）。
 * 不在这里设置 defaultSystem：旅行规划与对话的系统提示词由各自业务链路传入，避免叠加成多条 system 消息。
 */
@Configuration
@EnableCaching
public class SpringAiConfig {

    /**
     * Spring AI 2.0.1 实测：自动配置的 OpenAiChatOptions 会把请求级 timeout 固定为默认 60s
     * （spring.ai.openai.chat.options.timeout 未被 toOptions() 传入），长行程 JSON 会被请求级超时中断。
     * 因此在 ChatClient 默认选项里显式设置请求超时与重试次数；model/temperature 仍由模型默认值补齐。
     */
    @Bean
    public ChatClient chatClient(ChatClient.Builder builder,
                                 @Value("${spring.ai.openai.timeout:60s}") Duration timeout,
                                 @Value("${spring.ai.openai.max-retries:3}") int maxRetries) {
        return builder
                .defaultOptions(OpenAiChatOptions.builder()
                        .timeout(timeout)
                        .maxRetries(maxRetries))
                .build();
    }

    /**
     * Spring AI 2.0.1 实测：OpenAiSetup 只把 timeout 写入 request 超时，
     * OkHttp 的 read/write/connect 仍是 SDK 默认 60s，长行程 JSON 会在 60s 被中断。
     * 这里用官方 OpenAiHttpClientBuilderCustomizer 把整套超时对齐到 spring.ai.openai.timeout。
     */
    @Bean
    public OpenAiHttpClientBuilderCustomizer openAiTimeoutCustomizer(
            @Value("${spring.ai.openai.timeout:60s}") Duration timeout) {
        Timeout fullTimeout = Timeout.builder()
                .connect(timeout)
                .read(timeout)
                .write(timeout)
                .request(timeout)
                .build();
        return builder -> builder.timeout(fullTimeout);
    }
}
