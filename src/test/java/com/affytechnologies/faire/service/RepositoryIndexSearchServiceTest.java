package com.affytechnologies.faire.service.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.RepositoryResolutionProperties;
import com.affytechnologies.faire.dataaccess.dto.ChatAgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.ChatMessageDto;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.dataaccess.dto.RepositoryRoutingResult;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.repository.RepositoryEmbeddingRepository;
import com.affytechnologies.faire.dataaccess.repository.RepositoryMatchProjection;
import com.affytechnologies.faire.service.git.GitClient;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RepositoryIndexSearchServiceTest {

  @Mock private RepositoryEmbeddingBatchService embeddingBatchService;
  @Mock private RepositoryEmbeddingRepository repositoryEmbeddingRepository;
  @Mock private RepositoryEmbeddingVectorService repositoryEmbeddingVectorService;
  @Mock private GitClient gitClient;

  @Test
  void findsBestRepositoryMatchUsingTaskEmbedding() {
    when(gitClient.provider()).thenReturn(GitProvider.GITLAB);
    RepositoryResolutionProperties properties = new RepositoryResolutionProperties();
    RepositoryIndexSearchService service = service(properties);
    ChatAgentTaskRequestDto request =
        new ChatAgentTaskRequestDto(
            "slack",
            "alex",
            "C123",
            "T123",
            null,
            null,
            "Change Siemens Energy from Global to Germany",
            List.of(new ChatMessageDto("maria", "This is in the selected clients section", "1")));

    when(repositoryEmbeddingVectorService.isPgVectorColumnAvailable()).thenReturn(true);
    when(embeddingBatchService.createEmbeddings(any(), any()))
        .thenReturn(List.of(new EmbeddingResult(0, List.of(1.0, 2.0))));
    when(repositoryEmbeddingVectorService.toPgVectorLiteral(List.of(1.0, 2.0)))
        .thenReturn("[1.0,2.0]");
    when(repositoryEmbeddingRepository.findRepositoryMatchesByVector(
            "GITLAB", "[1.0,2.0]", 50, 5))
        .thenReturn(
            List.of(
                match("web", "web", "https://gitlab.com/acme/web.git", "101", 0.44, 0.35, 4),
                match("api", "api", "https://gitlab.com/acme/api.git", "102", 0.21, 0.19, 1)));

    Optional<RepositoryRoutingResult> result = service.findBestMatch(request);

    assertThat(result).isPresent();
    assertThat(result.get().repository().name()).isEqualTo("web");
    assertThat(result.get().bestScore()).isEqualTo(0.44);
    assertThat(result.get().nextBestScore()).isEqualTo(0.21);
    assertThat(service.isConfident(result.get())).isTrue();
  }

  @Test
  void skipsSearchWhenPgVectorColumnIsUnavailable() {
    RepositoryIndexSearchService service = service(new RepositoryResolutionProperties());
    when(repositoryEmbeddingVectorService.isPgVectorColumnAvailable()).thenReturn(false);

    Optional<RepositoryRoutingResult> result =
        service.findBestMatch(
            new ChatAgentTaskRequestDto(
                "slack", "alex", "C123", "T123", null, null, "Fix login", List.of()));

    assertThat(result).isEmpty();
    verify(embeddingBatchService, never()).createEmbeddings(any(), any());
  }

  @Test
  void marksCloseScoresAsNotConfident() {
    RepositoryResolutionProperties properties = new RepositoryResolutionProperties();
    properties.setMinRoutingScore(0.20);
    properties.setMinRoutingScoreMargin(0.05);
    RepositoryIndexSearchService service = service(properties);

    RepositoryRoutingResult result =
        new RepositoryRoutingResult(
            new com.affytechnologies.faire.dataaccess.dto.ResolvedRepository(
                "web", "https://gitlab.com/acme/web.git", "101"),
            "web",
            0.31,
            0.29,
            2,
            "index-vector");

    assertThat(service.isConfident(result)).isFalse();
  }

  @Test
  void findsRepositoryByHint() {
    when(gitClient.provider()).thenReturn(GitProvider.GITLAB);
    RepositoryIndexSearchService service = service(new RepositoryResolutionProperties());
    when(repositoryEmbeddingRepository.findRepositoryByHint("GITLAB", "web"))
        .thenReturn(
            List.of(match("web", "web", "https://gitlab.com/acme/web.git", "101", 1.0, 1.0, 4)));

    Optional<RepositoryRoutingResult> result = service.findByHint("web");

    assertThat(result).isPresent();
    assertThat(result.get().repository().repositoryId()).isEqualTo("101");
    verify(repositoryEmbeddingRepository).findRepositoryByHint(eq("GITLAB"), eq("web"));
  }

  private RepositoryIndexSearchService service(RepositoryResolutionProperties properties) {
    return new RepositoryIndexSearchService(
        properties,
        embeddingBatchService,
        repositoryEmbeddingRepository,
        repositoryEmbeddingVectorService,
        gitClient);
  }

  private RepositoryMatchProjection match(
      String repoKey,
      String repoName,
      String repositoryUrl,
      String repositoryId,
      double bestScore,
      double averageScore,
      long matchedChunks) {
    return new TestRepositoryMatch(
        repoKey, repoName, repositoryUrl, repositoryId, bestScore, averageScore, matchedChunks);
  }

  private record TestRepositoryMatch(
      String repoKey,
      String repoName,
      String repositoryUrl,
      String repositoryId,
      Double bestScore,
      Double averageScore,
      Long matchedChunks)
      implements RepositoryMatchProjection {

    @Override
    public String getRepoKey() {
      return repoKey;
    }

    @Override
    public String getRepoName() {
      return repoName;
    }

    @Override
    public String getRepositoryUrl() {
      return repositoryUrl;
    }

    @Override
    public String getRepositoryId() {
      return repositoryId;
    }

    @Override
    public Double getBestScore() {
      return bestScore;
    }

    @Override
    public Double getAverageScore() {
      return averageScore;
    }

    @Override
    public Long getMatchedChunks() {
      return matchedChunks;
    }
  }
}
