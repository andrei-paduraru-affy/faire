package com.affytechnologies.faire.service.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingInputType;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class RepositoryEmbeddingBatchServiceTest {

  @Test
  void sendsBoundedBatchesAndPreservesGlobalOrder() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setEmbeddingBatchSize(2);
    EmbeddingClient client = mock(EmbeddingClient.class);
    when(client.provider()).thenReturn(RepositoryIndexProperties.EmbeddingProvider.OPENAI);
    List<Double> vector = vector();
    when(client.createEmbeddings(List.of("one", "two"), EmbeddingInputType.DOCUMENT))
        .thenReturn(List.of(new EmbeddingResult(0, vector), new EmbeddingResult(1, vector)));
    when(client.createEmbeddings(List.of("three"), EmbeddingInputType.DOCUMENT))
        .thenReturn(List.of(new EmbeddingResult(0, vector)));
    RepositoryEmbeddingBatchService service =
        new RepositoryEmbeddingBatchService(properties, List.of(client));

    List<EmbeddingResult> result = service.createEmbeddings(List.of("one", "two", "three"), EmbeddingInputType.DOCUMENT);

    assertThat(result).extracting(EmbeddingResult::index).containsExactly(0, 1, 2);
    verify(client).createEmbeddings(List.of("one", "two"), EmbeddingInputType.DOCUMENT);
    verify(client).createEmbeddings(List.of("three"), EmbeddingInputType.DOCUMENT);
  }

  @Test
  void rejectsEmbeddingWithWrongDimensions() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    EmbeddingClient client = mock(EmbeddingClient.class);
    when(client.provider()).thenReturn(RepositoryIndexProperties.EmbeddingProvider.OPENAI);
    when(client.createEmbeddings(List.of("one"), EmbeddingInputType.DOCUMENT))
        .thenReturn(List.of(new EmbeddingResult(0, List.of(1.0))));
    RepositoryEmbeddingBatchService service =
        new RepositoryEmbeddingBatchService(properties, List.of(client));

    assertThatThrownBy(() -> service.createEmbeddings(List.of("one"), EmbeddingInputType.DOCUMENT))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("1536");
  }

  @Test
  void rejectsNonFiniteEmbeddingValues() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    EmbeddingClient client = mock(EmbeddingClient.class);
    when(client.provider()).thenReturn(RepositoryIndexProperties.EmbeddingProvider.OPENAI);
    List<Double> invalidVector = new ArrayList<>(vector());
    invalidVector.set(0, Double.NaN);
    when(client.createEmbeddings(List.of("one"), EmbeddingInputType.DOCUMENT))
        .thenReturn(List.of(new EmbeddingResult(0, invalidVector)));
    RepositoryEmbeddingBatchService service =
        new RepositoryEmbeddingBatchService(properties, List.of(client));

    assertThatThrownBy(() -> service.createEmbeddings(List.of("one"), EmbeddingInputType.DOCUMENT))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("non-finite");
  }

  private List<Double> vector() {
    return Collections.nCopies(RepositoryIndexProperties.DEFAULT_EMBEDDING_DIMENSIONS, 0.1);
  }
}
