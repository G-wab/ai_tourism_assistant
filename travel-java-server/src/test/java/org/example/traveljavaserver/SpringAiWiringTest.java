package org.example.traveljavaserver;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatProperties;
import org.springframework.ai.model.openai.autoconfigure.OpenAiCommonProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * G1 证据：Spring AI 2.0.1 与 Spring Boot 4.0.6 的自动装配可用
 * （ChatClient / ChatModel / EmbeddingModel Bean 均创建成功；不发起网络请求）。
 */
@SpringBootTest
@ActiveProfiles("test")
class SpringAiWiringTest {

    @Autowired
    private ChatClient chatClient;

    @Autowired
    private ChatModel chatModel;

    @Autowired
    private EmbeddingModel embeddingModel;

    @Autowired
    private OpenAiCommonProperties commonProperties;

    @Autowired
    private OpenAiChatProperties chatProperties;

    @Test
    void springAiBeansAreWired() {
        assertNotNull(chatClient);
        assertNotNull(chatModel);
        assertNotNull(embeddingModel);
    }

    @Test
    void timeoutAndRetryAreConfigured() {
        assertEquals(300, commonProperties.getTimeout().getSeconds());
        assertEquals(1, commonProperties.getMaxRetries());
        assertEquals(300, chatProperties.getOptions().getTimeout().getSeconds());
        assertEquals(1, chatProperties.getOptions().getMaxRetries());
    }
}
