package org.example.traveljavaserver;

import org.example.traveljavaserver.service.DashScopeEmbeddingClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实调用百炼 Embedding 的在线验证，仅在设置 EMBEDDING_LIVE_TEST=true 时执行。
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "embedding.enabled=true")
@EnabledIfEnvironmentVariable(named = "EMBEDDING_LIVE_TEST", matches = "true")
class EmbeddingLiveTest {

    @Autowired
    private DashScopeEmbeddingClient embeddingClient;

    @Test
    void embedsChineseTextWithBailianModel() {
        long start = System.nanoTime();
        float[] vector = embeddingClient.embed("杭州西湖位于浙江省杭州市，是著名的旅游景点");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        System.out.println("EMBED_LIVE_OK model=" + embeddingClient.getModel() + " dim=" + vector.length + " elapsedMs=" + elapsedMs);
        assertEquals("qwen3.7-text-embedding", embeddingClient.getModel());
        assertEquals(1024, vector.length);
        assertTrue(elapsedMs >= 0);
    }
}
