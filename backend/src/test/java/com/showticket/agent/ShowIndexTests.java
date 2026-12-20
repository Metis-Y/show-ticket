package com.showticket.agent;

import com.showticket.dto.ShowSummary;
import com.showticket.mapper.ShowMapper;
import com.showticket.rag.ChromaShowStore;
import com.showticket.rag.ShowEmbedding;
import com.showticket.rag.ShowIndexChanged;
import com.showticket.rag.ShowIndexListener;
import com.showticket.rag.ShowIndexService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.showticket.rag.ShowIndexService.CONTENT;
import static com.showticket.rag.ShowIndexService.SPECIAL_RULES;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ShowIndexTests {

    @Mock ShowMapper mapper;
    @Mock ShowEmbedding embedding;
    @Mock ChromaShowStore store;
    @InjectMocks ShowIndexService index;

    @BeforeEach
    void setUp() {
        when(store.ensureCollection(CONTENT)).thenReturn("content");
        when(store.ensureCollection(SPECIAL_RULES)).thenReturn("rules");
    }

    @Test
    void startupAddsBothDocumentsAndCommittedChangeOnlyUpdatesChangedText() {
        ShowSummary show = new ShowSummary();
        show.setId(7L);
        show.setTitle("弦乐之夜");
        show.setDescription("古典四重奏");
        show.setSpecialRules("住院可申请复核");
        when(mapper.findIndexDocuments(null)).thenReturn(List.of(show));
        when(mapper.findIndexDocuments(7L)).thenReturn(List.of(show));
        when(embedding.isConfigured()).thenReturn(true);
        List<float[]> vectors = List.of(new float[]{1, 0});
        when(embedding.embed(anyList())).thenReturn(vectors);
        when(store.documents("content", null)).thenReturn(new HashMap<>());
        when(store.documents("rules", null)).thenReturn(new HashMap<>());
        when(store.documents("content", "7")).thenReturn(new HashMap<>(Map.of("7", "原演出名")));
        when(store.documents("rules", "7")).thenReturn(new HashMap<>(Map.of("7", show.getSpecialRules())));

        ShowIndexListener listener = new ShowIndexListener(index, embedding);
        try {
            listener.run(new DefaultApplicationArguments());
            verify(store, timeout(3000)).upsert("rules", List.of("7"), List.of(show.getSpecialRules()), vectors);
            listener.afterCommit(new ShowIndexChanged(7L));
            verify(store, timeout(3000).times(2)).upsert("content", List.of("7"), List.of("弦乐之夜\n古典四重奏"), vectors);
            verify(store, timeout(3000).times(2)).delete("rules", List.of());
            verify(embedding, times(1)).embed(List.of(show.getSpecialRules()));
        } finally {
            listener.close();
        }
    }

    @Test
    void reconciliationRemovesUnlistedShowsAndClearedTermsWithoutEmbedding() {
        ShowSummary show = new ShowSummary();
        show.setId(7L);
        show.setTitle("保留场次");
        when(mapper.findIndexDocuments(null)).thenReturn(List.of(show));
        when(store.documents("content", null)).thenReturn(new HashMap<>(Map.of("7", "保留场次", "9", "已下架")));
        when(store.documents("rules", null)).thenReturn(new HashMap<>(Map.of("7", "已撤销条款", "9", "已下架条款")));

        index.sync(null);

        verify(store).delete("content", List.of("9"));
        verify(store).delete(eq("rules"), argThat(ids -> ids.size() == 2 && ids.containsAll(List.of("7", "9"))));
        verifyNoInteractions(embedding);
    }
}
