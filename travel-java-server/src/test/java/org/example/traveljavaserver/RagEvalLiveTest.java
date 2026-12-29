package org.example.traveljavaserver;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.example.traveljavaserver.entity.AttractionKb;
import org.example.traveljavaserver.mapper.AttractionKbMapper;
import org.example.traveljavaserver.service.DashScopeEmbeddingClient;
import org.example.traveljavaserver.service.RagService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 混合检索在线验证：设置 RAG_EVAL_LIVE=true 后执行。
 * 先由 EmbeddingWarmUp 为 27 条知识库数据写入百炼向量，再对比 10 组同义查询的关键词路与混合路命中情况。
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "embedding.enabled=true")
@EnabledIfEnvironmentVariable(named = "RAG_EVAL_LIVE", matches = "true")
class RagEvalLiveTest {

    @Autowired
    private RagService ragService;

    @Autowired
    private AttractionKbMapper attractionKbMapper;

    @Autowired
    private DashScopeEmbeddingClient embeddingClient;

    @Test
    void hybridRetrievalImprovesOnSynonymQueries() {
        LambdaQueryWrapper<AttractionKb> embeddedQuery = new LambdaQueryWrapper<>();
        embeddedQuery.isNotNull(AttractionKb::getEmbedding);
        long embedded = attractionKbMapper.selectCount(embeddedQuery);
        assertEquals(27L, embedded, "27 条知识库数据应全部完成向量预热");
        assertEquals("qwen3.7-text-embedding", embeddingClient.getModel());
        System.out.println("RAG_WARMUP_OK embedded=" + embedded + " model=" + embeddingClient.getModel());

        Map<String, List<String>> cases = new LinkedHashMap<>();
        cases.put("帝都有哪些皇家建筑", List.of("故宫博物院", "颐和园", "天坛公园"));
        cases.put("上海有哪些好吃的", List.of("小笼包", "生煎馒头"));
        cases.put("成都适合看熊猫的地方", List.of("大熊猫繁育研究基地"));
        cases.put("西安有什么历史古迹", List.of("兵马俑", "大雁塔"));
        cases.put("杭州适合散步看湖的地方", List.of("西湖"));
        cases.put("北京老字号烤鸭哪家好", List.of("全聚德烤鸭"));
        cases.put("上海看夜景的好去处", List.of("外滩", "东方明珠"));
        cases.put("成都吃火锅推荐", List.of("火锅"));
        cases.put("西安小吃街哪家强", List.of("回民街", "肉夹馍"));
        cases.put("杭州求姻缘的寺庙", List.of("灵隐寺"));

        int keywordHits = 0;
        int hybridHits = 0;
        for (Map.Entry<String, List<String>> entry : cases.entrySet()) {
            String query = entry.getKey();
            List<String> expected = entry.getValue();
            List<AttractionKb> kw = ragService.keywordHits(query, 3);
            List<AttractionKb> hybrid = ragService.hybridHits(query);

            boolean kwHit = matchesExpected(kw, expected);
            boolean hybridHit = matchesExpected(hybrid, expected);
            if (kwHit) keywordHits++;
            if (hybridHit) hybridHits++;

            System.out.println("RAG_EVAL query=" + query
                    + " | keyword=" + kw.stream().map(AttractionKb::getName).toList() + " hit=" + kwHit
                    + " | hybrid=" + hybrid.stream().map(AttractionKb::getName).toList() + " hit=" + hybridHit);
        }
        int improved = 0;
        for (Map.Entry<String, List<String>> entry : cases.entrySet()) {
            boolean kw = matchesExpected(ragService.keywordHits(entry.getKey(), 3), entry.getValue());
            boolean hy = matchesExpected(ragService.hybridHits(entry.getKey()), entry.getValue());
            if (hy && !kw) improved++;
        }
        System.out.println("RAG_EVAL_SUMMARY keywordHits=" + keywordHits + " hybridHits=" + hybridHits + " improved=" + improved + "/" + cases.size());
        assertTrue(hybridHits >= 8, "混合检索命中数应至少 8/10，实际 " + hybridHits);
        assertTrue(hybridHits > keywordHits, "混合检索命中数应高于关键词路");
    }

    private boolean matchesExpected(List<AttractionKb> items, List<String> expected) {
        for (AttractionKb item : items) {
            for (String token : expected) {
                if (item.getName() != null && item.getName().contains(token)) {
                    return true;
                }
            }
        }
        return false;
    }
}
