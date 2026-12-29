package org.example.traveljavaserver.service;

import org.example.traveljavaserver.entity.AttractionKb;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RagServiceRrfTest {

    private final RagService ragService = new RagService(null, null);

    @Test
    void rrfFavoursItemsAppearingInBothRankings() {
        AttractionKb a = kb(1L, "A");
        AttractionKb b = kb(2L, "B");
        AttractionKb c = kb(3L, "C");

        List<AttractionKb> fused = ragService.rrfMerge(List.of(a, b), List.of(b, c));

        assertEquals(3, fused.size());
        assertEquals(2L, fused.get(0).getId(), "两路都命中的 B 应排第一");
        assertEquals(List.of(1L, 2L, 3L), fused.stream().map(AttractionKb::getId).sorted().toList(),
                "不应重复或丢失去重后的条目");
    }

    @Test
    void rrfHandlesEmptyAndSingleLists() {
        AttractionKb a = kb(1L, "A");
        AttractionKb b = kb(2L, "B");

        assertTrue(ragService.rrfMerge(List.of(), List.of()).isEmpty());
        assertEquals(List.of(b.getId(), a.getId()),
                ragService.rrfMerge(List.of(), List.of(b, a)).stream().map(AttractionKb::getId).toList());
        assertEquals(List.of(a.getId(), b.getId()),
                ragService.rrfMerge(List.of(a, b), null).stream().map(AttractionKb::getId).toList());
    }

    @Test
    void keywordExtractionRemovesCityAndQuestionWords() {
        assertEquals("美食", ragService.extractKeyword("北京有什么美食推荐", "北京"));
        assertEquals("拍照", ragService.extractKeyword("适合拍照的地方", null));
        assertEquals("", ragService.extractKeyword("北京有哪些", "北京"));
    }

    private AttractionKb kb(Long id, String name) {
        AttractionKb a = new AttractionKb();
        a.setId(id);
        a.setName(name);
        return a;
    }
}
