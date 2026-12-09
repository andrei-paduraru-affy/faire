package com.affytechnologies.faire.service.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.dataaccess.entity.RepositoryEmbedding;
import com.affytechnologies.faire.dataaccess.repository.RepositoryEmbeddingRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RepositoryEmbeddingVectorServiceTest {

  @Mock private RepositoryEmbeddingRepository repositoryEmbeddingRepository;

  @Test
  void formatsEmbeddingAsPgVectorLiteral() {
    RepositoryEmbeddingVectorService service =
        new RepositoryEmbeddingVectorService(repositoryEmbeddingRepository);

    String vector = service.toPgVectorLiteral(List.of(1.0, -0.25, 3.5));

    assertThat(vector).isEqualTo("[1.0,-0.25,3.5]");
  }

  @Test
  void skipsVectorUpdatesWhenColumnIsUnavailable() {
    RepositoryEmbeddingVectorService service =
        new RepositoryEmbeddingVectorService(repositoryEmbeddingRepository);
    when(repositoryEmbeddingRepository.existsEmbeddingVectorColumn()).thenReturn(false);

    service.updateVectors(
        List.of(repositoryEmbedding(UUID.randomUUID())),
        List.of(new EmbeddingResult(0, List.of(1.0, 2.0))));

    verify(repositoryEmbeddingRepository, never()).updateEmbeddingVector(any(), any());
  }

  @Test
  void updatesVectorColumnWhenAvailable() {
    RepositoryEmbeddingVectorService service =
        new RepositoryEmbeddingVectorService(repositoryEmbeddingRepository);
    UUID repositoryEmbeddingId = UUID.randomUUID();
    when(repositoryEmbeddingRepository.existsEmbeddingVectorColumn()).thenReturn(true);
    when(repositoryEmbeddingRepository.updateEmbeddingVector(
            repositoryEmbeddingId, "[1.0,2.0]"))
        .thenReturn(1);

    service.updateVectors(
        List.of(repositoryEmbedding(repositoryEmbeddingId)),
        List.of(new EmbeddingResult(0, List.of(1.0, 2.0))));

    verify(repositoryEmbeddingRepository)
        .updateEmbeddingVector(eq(repositoryEmbeddingId), eq("[1.0,2.0]"));
  }

  private RepositoryEmbedding repositoryEmbedding(UUID repositoryEmbeddingId) {
    RepositoryEmbedding repositoryEmbedding = new RepositoryEmbedding();
    repositoryEmbedding.setRepositoryEmbeddingId(repositoryEmbeddingId);
    return repositoryEmbedding;
  }
}
