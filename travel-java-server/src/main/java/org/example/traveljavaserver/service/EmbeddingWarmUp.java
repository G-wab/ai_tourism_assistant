package org.example.traveljavaserver.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.entity.AttractionKb;
import org.example.traveljavaserver.mapper.AttractionKbMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启动预热：为 attraction_kb 中 embedding 为空的条目调用百炼 Embedding 并写入向量。
 * 失败时仅记录日志，不阻断应用启动；检索会降级为关键词路。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmbeddingWarmUp implements ApplicationRunner {

    private static final int BATCH_SIZE = 10;

    private final AttractionKbMapper attractionKbMapper;
    private final DashScopeEmbeddingClient embeddingClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public void run(ApplicationArguments args) {
        if (!embeddingClient.isAvailable()) {
            log.info("[embedding] 未启用或未配置密钥，跳过向量预热");
            return;
        }
        try {
            LambdaQueryWrapper<AttractionKb> q = new LambdaQueryWrapper<>();
            q.isNull(AttractionKb::getEmbedding);
            List<AttractionKb> pending = attractionKbMapper.selectList(q);
            if (pending.isEmpty()) {
                log.info("[embedding] 所有景点均已有向量，无需预热");
                return;
            }
            int done = 0;
            for (int i = 0; i < pending.size(); i += BATCH_SIZE) {
                List<AttractionKb> batch = pending.subList(i, Math.min(i + BATCH_SIZE, pending.size()));
                List<String> texts = batch.stream().map(this::embeddingText).toList();
                List<float[]> vectors = embeddingClient.embedBatch(texts);
                for (int j = 0; j < batch.size(); j++) {
                    AttractionKb item = batch.get(j);
                    item.setEmbedding(objectMapper.writeValueAsString(vectors.get(j)));
                    attractionKbMapper.updateById(item);
                    done++;
                }
                log.info("[embedding] 预热进度 {}/{}", done, pending.size());
            }
            log.info("[embedding] 预热完成，共 {} 条，模型 {}", done, embeddingClient.getModel());
        } catch (Exception e) {
            log.error("[embedding] 向量预热失败，检索将降级为关键词路: {}", e.getMessage());
        }
    }

    private String embeddingText(AttractionKb a) {
        return String.join(" ",
                nullToEmpty(a.getCity()),
                nullToEmpty(a.getCategory()),
                nullToEmpty(a.getName()),
                nullToEmpty(a.getTags()),
                nullToEmpty(a.getDescription()));
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
