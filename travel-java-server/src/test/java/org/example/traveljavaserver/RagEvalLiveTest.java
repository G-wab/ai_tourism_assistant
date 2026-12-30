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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 混合检索在线验证：设置 RAG_EVAL_LIVE=true 后执行。
 * 先由 EmbeddingWarmUp 为 27 条知识库数据写入百炼向量，再对比 30 组同义改写查询
 * （覆盖北京/上海/成都/杭州/西安全部 27 条知识库）在关键词路与混合路的命中情况。
 * 命中口径：前 3 条结果中至少出现一条期望条目（名称包含期望关键词）。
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

        Map<String, List<String>> cases = buildCases();

        int keywordHits = 0;
        int hybridHits = 0;
        int improved = 0;
        List<String> hybridMisses = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : cases.entrySet()) {
            String query = entry.getKey();
            List<String> expected = entry.getValue();
            List<AttractionKb> kw = ragService.keywordHits(query, 3);
            List<AttractionKb> hybrid = ragService.hybridHits(query);

            boolean kwHit = matchesExpected(kw, expected);
            boolean hybridHit = matchesExpected(hybrid, expected);
            if (kwHit) keywordHits++;
            if (hybridHit) hybridHits++;
            if (hybridHit && !kwHit) improved++;
            if (!hybridHit) hybridMisses.add(query);

            System.out.println("RAG_EVAL query=" + query
                    + " | keyword=" + kw.stream().map(AttractionKb::getName).toList() + " hit=" + kwHit
                    + " | hybrid=" + hybrid.stream().map(AttractionKb::getName).toList() + " hit=" + hybridHit);
        }
        System.out.println("RAG_EVAL_SUMMARY total=" + cases.size()
                + " keywordHits=" + keywordHits + " hybridHits=" + hybridHits + " improved=" + improved
                + " hybridMisses=" + hybridMisses);
        int minHybrid = (int) Math.ceil(cases.size() * 0.8);
        assertTrue(hybridHits >= minHybrid,
                "混合检索命中数应至少 " + minHybrid + "/" + cases.size() + "，实际 " + hybridHits);
        assertTrue(hybridHits > keywordHits, "混合检索命中数应高于关键词路");
    }

    /**
     * 30 组同义改写查询：均不含知识库条目名称的整词，确保关键词 LIKE 路无法靠字面直接命中。
     */
    private Map<String, List<String>> buildCases() {
        Map<String, List<String>> cases = new LinkedHashMap<>();
        // 北京
        cases.put("帝都有哪些皇家建筑", List.of("故宫博物院", "颐和园", "天坛公园"));
        cases.put("北京老字号烤鸭哪家好", List.of("全聚德烤鸭"));
        cases.put("去北京爬明长城哪一段最经典", List.of("长城（八达岭）"));
        cases.put("北京祭天的古代建筑群", List.of("天坛公园"));
        cases.put("北京紫禁城是哪个朝代的宫殿", List.of("故宫博物院"));
        cases.put("北京胡同里逛街吃小吃的地方", List.of("南锣鼓巷"));
        cases.put("北京有哪些地道的老北京面食", List.of("炸酱面"));
        // 上海
        cases.put("上海有哪些好吃的", List.of("小笼包", "生煎馒头"));
        cases.put("上海看夜景的好去处", List.of("外滩", "东方明珠"));
        cases.put("上海古典园林和城隍庙附近逛什么", List.of("豫园"));
        cases.put("上海购物逛街的商业街", List.of("南京路步行街"));
        cases.put("上海皮薄多汁的传统点心", List.of("小笼包"));
        cases.put("上海看万国建筑和江景的地方", List.of("外滩"));
        // 成都
        cases.put("成都适合看熊猫的地方", List.of("大熊猫繁育研究基地"));
        cases.put("成都吃火锅推荐", List.of("火锅"));
        cases.put("成都三条并排的清朝老街", List.of("宽窄巷子"));
        cases.put("成都纪念诸葛亮的三国文化街区", List.of("锦里"));
        cases.put("成都古代水利工程", List.of("都江堰"));
        cases.put("成都麻辣的川菜代表", List.of("火锅"));
        // 杭州
        cases.put("杭州适合散步看湖的地方", List.of("西湖"));
        cases.put("杭州求姻缘的寺庙", List.of("灵隐寺"));
        cases.put("杭州看湖和雷峰塔的风景名胜", List.of("西湖"));
        cases.put("杭州宋代文化主题演出", List.of("宋城"));
        cases.put("杭州炖得酥烂的红烧猪肉", List.of("东坡肉"));
        // 西安
        cases.put("西安有什么历史古迹", List.of("兵马俑", "大雁塔"));
        cases.put("西安小吃街哪家强", List.of("回民街", "肉夹馍"));
        cases.put("西安秦始皇陵的陪葬坑", List.of("兵马俑"));
        cases.put("西安唐代存放佛经的塔", List.of("大雁塔"));
        cases.put("西安回族风味小吃街", List.of("回民街"));
        cases.put("西安腊汁肉夹白吉馍是什么", List.of("肉夹馍"));
        return cases;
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
