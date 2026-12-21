package com.tongji.search.index;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.IndexRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.counter.service.CounterService;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.knowpost.model.KnowPostDetailRow;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class SearchIndexServiceTest {
    @Test
    void failureToRemovePrivatePostPropagatesAndRedeliveryWritesAgain() throws IOException {
        var es = mock(ElasticsearchClient.class);
        var mapper = mock(KnowPostMapper.class);
        var row = new KnowPostDetailRow();
        row.setStatus("published");
        row.setVisible("private");
        when(mapper.findDetailById(3L)).thenReturn(row);
        when(es.index(any(IndexRequest.class))).thenThrow(new IOException("ES unavailable")).thenReturn(null);
        var index = new SearchIndexService(es, mapper, mock(CounterService.class), new ObjectMapper());
        assertThrows(IllegalStateException.class, () -> index.upsertKnowPost(3L));
        index.upsertKnowPost(3L);
        verify(es, times(2)).index(any(IndexRequest.class));
    }
}
