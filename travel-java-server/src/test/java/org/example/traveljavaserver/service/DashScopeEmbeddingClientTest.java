package org.example.traveljavaserver.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class DashScopeEmbeddingClientTest {

    @Test
    void callsDashScopeNativeEndpointAndOrdersVectorsByTextIndex() throws Exception {
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/services/embeddings/text-embedding/text-embedding", exchange -> {
            capturedPath.set(exchange.getRequestURI().getPath());
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String response = """
                    {"output":{"embeddings":[
                      {"text_index":1,"embedding":[0.3,0.4]},
                      {"text_index":0,"embedding":[0.1,0.2]}
                    ]},"usage":{"total_tokens":4}}
                    """;
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            DashScopeEmbeddingClient client = new DashScopeEmbeddingClient(
                    "test-key", "http://127.0.0.1:" + port + "/api/v1", "qwen3.7-text-embedding", true, 5);

            List<float[]> vectors = client.embedBatch(List.of("文本A", "文本B"));

            assertEquals(2, vectors.size());
            assertArrayEquals(new float[]{0.1f, 0.2f}, vectors.get(0), 1e-6f);
            assertArrayEquals(new float[]{0.3f, 0.4f}, vectors.get(1), 1e-6f);
            assertEquals("/api/v1/services/embeddings/text-embedding/text-embedding", capturedPath.get());
            assertEquals("Bearer test-key", capturedAuth.get());
            assertTrue(capturedBody.get().contains("\"model\":\"qwen3.7-text-embedding\""));
            assertTrue(capturedBody.get().contains("文本A"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsWhenDisabledOrKeyMissing() {
        DashScopeEmbeddingClient disabled = new DashScopeEmbeddingClient("k", "http://localhost", "m", false, 5);
        assertFalse(disabled.isAvailable());
        assertThrows(IllegalStateException.class, () -> disabled.embed("x"));

        DashScopeEmbeddingClient noKey = new DashScopeEmbeddingClient("", "http://localhost", "m", true, 5);
        assertFalse(noKey.isAvailable());
    }
}
