package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryResolutionProperties;
import com.affytechnologies.faire.dataaccess.dto.ChatAgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.ChatMessageDto;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.dataaccess.dto.RepositoryRoutingResult;
import com.affytechnologies.faire.dataaccess.dto.ResolvedRepository;
import com.affytechnologies.faire.dataaccess.repository.RepositoryEmbeddingRepository;
import com.affytechnologies.faire.dataaccess.repository.RepositoryMatchProjection;
import com.affytechnologies.faire.service.git.GitClient;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class RepositoryIndexSearchService {

  private static final String STRATEGY_HINT = "index-hint";
  private static final String STRATEGY_VECTOR = "index-vector";

  private final RepositoryResolutionProperties properties;
  private final RepositoryEmbeddingBatchService embeddingBatchService;
  private final RepositoryEmbeddingRepository repositoryEmbeddingRepository;
  private final RepositoryEmbeddingVectorService repositoryEmbeddingVectorService;
  private final GitClient gitClient;

  public Optional<RepositoryRoutingResult> findByHint(String repositoryHint) {
    if (isBlank(repositoryHint)) {
      return Optional.empty();
    }

    try {
      return repositoryEmbeddingRepository
          .findRepositoryByHint(gitClient.provider().name(), repositoryHint)
          .stream()
          .findFirst()
          .map(match -> toResult(match, 0, STRATEGY_HINT));
    } catch (DataAccessException ex) {
      log.warn("Repository hint lookup failed repositoryHint={}", repositoryHint, ex);
      return Optional.empty();
    }
  }

  public Optional<RepositoryRoutingResult> findBestMatch(ChatAgentTaskRequestDto request) {
    if (!repositoryEmbeddingVectorService.isPgVectorColumnAvailable()) {
      log.warn("Repository index search skipped because pgvector column is unavailable");
      return Optional.empty();
    }

    String routingText = buildRoutingText(request);
    if (routingText.isBlank()) {
      return Optional.empty();
    }

    List<EmbeddingResult> embeddings =
        embeddingBatchService.createEmbeddings(
            List.of(routingText), com.affytechnologies.faire.dataaccess.dto.EmbeddingInputType.QUERY);
    if (embeddings.isEmpty()) {
      log.warn("Repository index search skipped because task embedding was empty");
      return Optional.empty();
    }

    String embeddingVector =
        repositoryEmbeddingVectorService.toPgVectorLiteral(embeddings.getFirst().embedding());
    List<RepositoryMatchProjection> matches;
    try {
      matches =
          repositoryEmbeddingRepository.findRepositoryMatchesByVector(
              gitClient.provider().name(),
              embeddingVector,
              Math.max(1, properties.getRoutingCandidateChunks()),
              Math.max(1, properties.getRoutingMaxMatches()));
    } catch (DataAccessException ex) {
      log.warn("Repository vector search failed", ex);
      return Optional.empty();
    }
    if (matches.isEmpty()) {
      log.warn("Repository index search returned no repository matches");
      return Optional.empty();
    }

    List<RepositoryMatchProjection> rankedMatches = rank(matches);
    RepositoryMatchProjection bestMatch = rankedMatches.getFirst();
    double nextBestScore = rankedMatches.size() > 1 ? score(rankedMatches.get(1)) : 0;
    RepositoryRoutingResult result = toResult(bestMatch, nextBestScore, STRATEGY_VECTOR);
    log.info(
        "Repository index search bestMatch repoKey={} repoName={} score={} nextBestScore={} matchedChunks={}",
        result.repoKey(),
        result.repository().name(),
        result.bestScore(),
        result.nextBestScore(),
        result.matchedChunks());
    return Optional.of(result);
  }

  public boolean isConfident(RepositoryRoutingResult result) {
    if (result.bestScore() < properties.getMinRoutingScore()) {
      return false;
    }
    if (result.nextBestScore() <= 0) {
      return true;
    }
    return result.bestScore() - result.nextBestScore() >= properties.getMinRoutingScoreMargin();
  }

  private RepositoryRoutingResult toResult(
      RepositoryMatchProjection match, double nextBestScore, String strategy) {
    return new RepositoryRoutingResult(
        new ResolvedRepository(
            match.getRepoName(), match.getRepositoryUrl(), match.getRepositoryId()),
        match.getRepoKey(),
        score(match),
        nextBestScore,
        match.getMatchedChunks() == null ? 0 : match.getMatchedChunks(),
        strategy);
  }

  private List<RepositoryMatchProjection> rank(List<RepositoryMatchProjection> matches) {
    return matches.stream()
        .sorted(
            Comparator.comparingDouble(this::score)
                .thenComparingDouble(this::averageScore)
                .reversed())
        .toList();
  }

  private double score(RepositoryMatchProjection match) {
    return match.getBestScore() == null ? 0 : match.getBestScore();
  }

  private double averageScore(RepositoryMatchProjection match) {
    return match.getAverageScore() == null ? 0 : match.getAverageScore();
  }

  private String buildRoutingText(ChatAgentTaskRequestDto request) {
    StringBuilder text = new StringBuilder();
    text.append("Task:\n").append(request.task()).append('\n');
    if (!isBlank(request.repositoryHint())) {
      text.append("Repository hint:\n").append(request.repositoryHint()).append('\n');
    }
    if (request.contextMessages() != null && !request.contextMessages().isEmpty()) {
      text.append("Conversation context:\n");
      request.contextMessages().stream()
          .map(this::formatContextMessage)
          .forEach(message -> text.append(message).append('\n'));
    }

    String routingText = text.toString().trim();
    if (routingText.length() <= properties.getRoutingQueryMaxChars()) {
      return routingText;
    }
    return routingText.substring(0, properties.getRoutingQueryMaxChars());
  }

  private String formatContextMessage(ChatMessageDto message) {
    String author = isBlank(message.author()) ? "unknown" : message.author();
    if (isBlank(message.sentAt())) {
      return author + ": " + message.text();
    }
    return "[" + message.sentAt() + "] " + author + ": " + message.text();
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
