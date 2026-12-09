package com.affytechnologies.faire.service.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.dataaccess.entity.RepositoryEmbedding;
import com.affytechnologies.faire.dataaccess.entity.RepositoryIndexGeneration;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.entity.enums.RepositoryIndexGenerationStatus;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.dataaccess.repository.RepositoryEmbeddingRepository;
import com.affytechnologies.faire.dataaccess.repository.RepositoryIndexGenerationRepository;
import com.affytechnologies.faire.service.embedding.RepositoryEmbeddingVectorService.VectorUpdateResult;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;

class RepositoryIndexGenerationServiceTest {

  @Test
  void validatesAndActivatesNewGenerationBeforeDeletingThePreviousGeneration() {
    RepositoryIndexGenerationRepository generationRepository =
        mock(RepositoryIndexGenerationRepository.class);
    RepositoryEmbeddingRepository embeddingRepository = mock(RepositoryEmbeddingRepository.class);
    RepositoryEmbeddingVectorService vectorService = mock(RepositoryEmbeddingVectorService.class);
    RepositoryIndexGeneration previous =
        RepositoryIndexGeneration.builder()
            .repositoryIndexGenerationId("previous-generation")
            .status(RepositoryIndexGenerationStatus.ACTIVE)
            .build();
    List<RepositoryEmbedding> records =
        List.of(new RepositoryEmbedding(), new RepositoryEmbedding());
    List<EmbeddingResult> embeddings =
        List.of(new EmbeddingResult(0, vector()), new EmbeddingResult(1, vector()));
    when(generationRepository.findAllByGitProviderAndRepoKeyAndStatus(
            GitProvider.GITHUB, "web", RepositoryIndexGenerationStatus.ACTIVE))
        .thenReturn(List.of(previous));
    when(generationRepository.saveAndFlush(any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    when(embeddingRepository.saveAll(any())).thenReturn(records);
    when(embeddingRepository.countByIndexGenerationId(anyString())).thenReturn(2L);
    when(vectorService.updateVectors(records, embeddings))
        .thenReturn(new VectorUpdateResult(true, 2));
    when(embeddingRepository.countVectorsByIndexGenerationId(anyString())).thenReturn(2L);
    when(generationRepository.supersedeActiveGenerations(any(), any(), any(), any()))
        .thenReturn(1);
    when(generationRepository.activateGeneration(
            anyString(),
            eq(RepositoryIndexGenerationStatus.BUILDING),
            eq(RepositoryIndexGenerationStatus.ACTIVE),
            any()))
        .thenReturn(1);
    RepositoryIndexGenerationService service =
        service(generationRepository, embeddingRepository, vectorService);

    String generationId =
        service.activateGeneration(
            GitProvider.GITHUB,
            repository(),
            "commit",
            "fingerprint",
            records,
            embeddings);

    assertThat(records)
        .allSatisfy(
            record -> assertThat(record.getIndexGenerationId()).isEqualTo(generationId));
    ArgumentCaptor<RepositoryIndexGeneration> generationCaptor =
        ArgumentCaptor.forClass(RepositoryIndexGeneration.class);
    verify(generationRepository).saveAndFlush(generationCaptor.capture());
    assertThat(generationCaptor.getValue().getStatus())
        .isEqualTo(RepositoryIndexGenerationStatus.BUILDING);
    InOrder order = inOrder(embeddingRepository, vectorService, generationRepository);
    order.verify(embeddingRepository).countByIndexGenerationId(generationId);
    order.verify(vectorService).updateVectors(records, embeddings);
    order.verify(embeddingRepository).countVectorsByIndexGenerationId(generationId);
    order.verify(generationRepository)
        .supersedeActiveGenerations(
            GitProvider.GITHUB,
            "web",
            RepositoryIndexGenerationStatus.ACTIVE,
            RepositoryIndexGenerationStatus.SUPERSEDED);
    order.verify(generationRepository)
        .activateGeneration(
            eq(generationId),
            eq(RepositoryIndexGenerationStatus.BUILDING),
            eq(RepositoryIndexGenerationStatus.ACTIVE),
            any());
    order.verify(embeddingRepository).deleteByIndexGenerationIdIn(List.of("previous-generation"));
    order.verify(generationRepository).deleteAllByIdInBatch(List.of("previous-generation"));
  }

  @Test
  void doesNotReplaceActiveGenerationWhenStoredRecordValidationFails() {
    RepositoryIndexGenerationRepository generationRepository =
        mock(RepositoryIndexGenerationRepository.class);
    RepositoryEmbeddingRepository embeddingRepository = mock(RepositoryEmbeddingRepository.class);
    RepositoryEmbeddingVectorService vectorService = mock(RepositoryEmbeddingVectorService.class);
    List<RepositoryEmbedding> records = List.of(new RepositoryEmbedding());
    List<EmbeddingResult> embeddings = List.of(new EmbeddingResult(0, vector()));
    when(generationRepository.findAllByGitProviderAndRepoKeyAndStatus(any(), any(), any()))
        .thenReturn(List.of());
    when(generationRepository.saveAndFlush(any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    when(embeddingRepository.saveAll(any())).thenReturn(records);
    when(embeddingRepository.countByIndexGenerationId(anyString())).thenReturn(0L);
    RepositoryIndexGenerationService service =
        service(generationRepository, embeddingRepository, vectorService);

    assertThatThrownBy(
            () ->
                service.activateGeneration(
                    GitProvider.GITHUB,
                    repository(),
                    "commit",
                    "fingerprint",
                    records,
                    embeddings))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("record validation");
    verify(vectorService, never()).updateVectors(any(), any());
    verify(generationRepository, never())
        .supersedeActiveGenerations(any(), any(), any(), any());
    verify(generationRepository, never()).activateGeneration(any(), any(), any(), any());
  }

  private RepositoryIndexGenerationService service(
      RepositoryIndexGenerationRepository generationRepository,
      RepositoryEmbeddingRepository embeddingRepository,
      RepositoryEmbeddingVectorService vectorService) {
    return new RepositoryIndexGenerationService(
        new RepositoryIndexProperties(),
        generationRepository,
        embeddingRepository,
        vectorService,
        mock(JdbcTemplate.class));
  }

  private RepositoryConfig repository() {
    RepositoryConfig repository = new RepositoryConfig();
    repository.setKey("web");
    return repository;
  }

  private List<Double> vector() {
    return Collections.nCopies(RepositoryIndexProperties.DEFAULT_EMBEDDING_DIMENSIONS, 0.1);
  }
}
