package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.GitProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryResolutionProperties;
import com.affytechnologies.faire.config.properties.RepositoryResolutionProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.dto.ChatAgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.ChatMessageDto;
import com.affytechnologies.faire.dataaccess.dto.RepositoryRoutingResult;
import com.affytechnologies.faire.dataaccess.dto.ResolvedRepository;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.service.git.GitClient;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class RepositoryResolverService {

  private static final Pattern REPOSITORY_HINT_AFTER_REPOSITORY_WORD_PATTERN =
      Pattern.compile(
          "(?i)\\b(?:repo|repository)\\s+(?:called|named)\\s+([a-zA-Z0-9._/-]+)");
  private static final Pattern REPOSITORY_HINT_BEFORE_REPOSITORY_WORD_PATTERN =
      Pattern.compile("(?i)\\b([a-zA-Z0-9._/-]+)\\s+(?:repo|repository)\\b");
  private static final Pattern REPOSITORY_HINT_AFTER_PREPOSITION_PATTERN =
      Pattern.compile(
          "(?i)\\b(?:in|inside|within|for)\\s+(?:the\\s+)?(?:repo|repository)\\s+([a-zA-Z0-9._/-]+)");
  private static final Set<String> IGNORED_HINTS =
      Set.of("a", "an", "the", "this", "that", "called", "named", "repo", "repository");

  private final RepositoryResolutionProperties properties;
  private final RepositoryIndexProperties repositoryIndexProperties;
  private final GitProperties gitProperties;
  private final RepositoryIndexSearchService repositoryIndexSearchService;
  private final GitClient gitClient;

  public ResolvedRepository resolve(ChatAgentTaskRequestDto request) {
    if (!repositoryIndexProperties.isEnabled()) {
      return resolveExplicitRepository(request);
    }

    Optional<RepositoryRoutingResult> hintMatch =
        repositoryIndexSearchService.findByHint(request.repositoryHint());
    if (hintMatch.isPresent()) {
      return resolveIndexedRepository(request, hintMatch.get());
    }

    if (!isBlank(request.repositoryHint())) {
      return fallbackOrFail(
          request, "Repository hint did not match an indexed repository: " + request.repositoryHint());
    }

    Optional<RepositoryRoutingResult> naturalLanguageHintMatch = findByNaturalLanguageHint(request);
    if (naturalLanguageHintMatch.isPresent()) {
      return resolveIndexedRepository(request, naturalLanguageHintMatch.get());
    }

    Optional<RepositoryRoutingResult> bestMatch = repositoryIndexSearchService.findBestMatch(request);
    if (bestMatch.isPresent() && repositoryIndexSearchService.isConfident(bestMatch.get())) {
      return resolveIndexedRepository(request, bestMatch.get());
    }

    if (bestMatch.isPresent()) {
      RepositoryRoutingResult result = bestMatch.get();
      return fallbackOrFail(
          request,
          "Repository match was not confident enough. bestRepo="
              + result.repository().name()
              + " score="
              + result.bestScore()
              + " nextBestScore="
              + result.nextBestScore());
    }

    return fallbackOrFail(request, "Unable to determine repository from indexed repositories.");
  }

  private ResolvedRepository resolveExplicitRepository(ChatAgentTaskRequestDto request) {
    List<String> repositoryNames = explicitRepositoryNames(request);
    if (repositoryNames.isEmpty()) {
      throw new BusinessException(
          HttpStatus.BAD_REQUEST,
          "Repository name is required when repository indexing is disabled. "
              + "Use repo:<name> or mention '<name> repo' in the task.");
    }

    String defaultRepositoryName = properties.getDefaultRepository().getName();
    if (!isBlank(defaultRepositoryName)
        && repositoryNames.stream()
            .anyMatch(name -> name.equalsIgnoreCase(defaultRepositoryName))) {
      return resolveDefaultRepository(request, "explicit-name-without-index");
    }

    List<RepositoryIndexProperties.RepositoryConfig> matches =
        gitClient.resolveRepositories().stream()
            .filter(
                repository ->
                    repositoryNames.stream()
                        .anyMatch(name -> matchesRepositoryName(repository, name)))
            .toList();
    if (matches.isEmpty()) {
      throw new BusinessException(
          HttpStatus.BAD_REQUEST,
          "Explicit repository name did not match a configured or provider-accessible repository: "
              + String.join(", ", repositoryNames));
    }
    if (matches.size() > 1) {
      throw new BusinessException(
          HttpStatus.BAD_REQUEST,
          "Explicit repository name is ambiguous. Use the full repository key: "
              + String.join(", ", repositoryNames));
    }

    RepositoryIndexProperties.RepositoryConfig match = matches.getFirst();
    ResolvedRepository repository =
        requireResolvedRepository(
            new ResolvedRepository(
                firstNonBlank(match.getName(), match.getKey()),
                match.getUrl(),
                match.getRepositoryId()));
    log.info(
        "Resolved repository strategy=explicit-name-without-index source={} channel={} repository={} repositoryId={}",
        request.source(),
        request.channelId(),
        repository.name(),
        repository.repositoryId());
    return repository;
  }

  private List<String> explicitRepositoryNames(ChatAgentTaskRequestDto request) {
    if (!isBlank(request.repositoryHint())) {
      return List.of(request.repositoryHint().trim());
    }
    return naturalLanguageHintCandidates(request);
  }

  private boolean matchesRepositoryName(
      RepositoryIndexProperties.RepositoryConfig repository, String requestedName) {
    return equalsIgnoreCase(requestedName, repository.getKey())
        || equalsIgnoreCase(requestedName, repository.getName())
        || equalsIgnoreCase(requestedName, repositoryLeafName(repository.getName()))
        || equalsIgnoreCase(requestedName, repositoryLeafName(repository.getRepositoryId()))
        || equalsIgnoreCase(requestedName, repositoryLeafName(repository.getUrl()));
  }

  private String repositoryLeafName(String value) {
    if (isBlank(value)) {
      return null;
    }
    String normalized = value.trim().replace('\\', '/');
    int lastSlash = normalized.lastIndexOf('/');
    String leaf = lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;
    return leaf.endsWith(".git") ? leaf.substring(0, leaf.length() - 4) : leaf;
  }

  private boolean equalsIgnoreCase(String first, String second) {
    return !isBlank(first) && !isBlank(second) && first.trim().equalsIgnoreCase(second.trim());
  }

  private ResolvedRepository resolveIndexedRepository(
      ChatAgentTaskRequestDto request, RepositoryRoutingResult result) {
    ResolvedRepository repository = requireResolvedRepository(result.repository());
    log.info(
        "Resolved repository strategy={} source={} channel={} repository={} repoKey={} repositoryId={} score={} matchedChunks={}",
        result.strategy(),
        request.source(),
        request.channelId(),
        repository.name(),
        result.repoKey(),
        repository.repositoryId(),
        result.bestScore(),
        result.matchedChunks());
    return repository;
  }

  private Optional<RepositoryRoutingResult> findByNaturalLanguageHint(ChatAgentTaskRequestDto request) {
    List<String> candidates = naturalLanguageHintCandidates(request);
    for (String candidate : candidates) {
      Optional<RepositoryRoutingResult> result = repositoryIndexSearchService.findByHint(candidate);
      if (result.isPresent()) {
        log.info(
            "Repository natural-language hint matched hint={} source={} channel={} thread={}",
            candidate,
            request.source(),
            request.channelId(),
            request.threadId());
        return result;
      }
    }
    return Optional.empty();
  }

  private List<String> naturalLanguageHintCandidates(ChatAgentTaskRequestDto request) {
    StringBuilder text = new StringBuilder();
    appendText(text, request.task());
    if (request.contextMessages() != null) {
      request.contextMessages().stream().map(ChatMessageDto::text).forEach(message -> appendText(text, message));
    }

    String searchableText = text.toString();
    return List.of(
            REPOSITORY_HINT_AFTER_REPOSITORY_WORD_PATTERN,
            REPOSITORY_HINT_AFTER_PREPOSITION_PATTERN,
            REPOSITORY_HINT_BEFORE_REPOSITORY_WORD_PATTERN)
        .stream()
        .flatMap(pattern -> pattern.matcher(searchableText).results())
        .map(MatchResult::group)
        .map(this::extractHintFromMatch)
        .filter(candidate -> !isBlank(candidate))
        .distinct()
        .toList();
  }

  private String extractHintFromMatch(String match) {
    if (isBlank(match)) {
      return null;
    }
    String normalized = match.replaceAll("(?i)\\b(?:repo|repository|called|named|in|inside|within|for|the)\\b", " ");
    normalized = normalized.replaceAll("[`'\".,;:!?]+", " ").replaceAll("\\s+", " ").trim();
    if (normalized.contains(" ")) {
      String[] parts = normalized.split("\\s+");
      normalized = parts[parts.length - 1];
    }
    String candidate = normalized.replaceAll("[^a-zA-Z0-9._/-]", "").trim();
    if (isBlank(candidate) || IGNORED_HINTS.contains(candidate.toLowerCase())) {
      return null;
    }
    return candidate;
  }

  private void appendText(StringBuilder text, String value) {
    if (!isBlank(value)) {
      text.append(value).append('\n');
    }
  }

  private ResolvedRepository fallbackOrFail(ChatAgentTaskRequestDto request, String reason) {
    if (properties.isFallbackToDefaultRepository()) {
      log.warn(
          "Repository index routing fallback to default reason={} source={} channel={}",
          reason,
          request.source(),
          request.channelId());
      return resolveDefaultRepository(request, "default_fallback");
    }

    log.warn(
        "Repository index routing failed reason={} source={} channel={} thread={}",
        reason,
        request.source(),
        request.channelId(),
        request.threadId());
    throw new BusinessException(HttpStatus.BAD_REQUEST, reason);
  }

  private ResolvedRepository resolveDefaultRepository(ChatAgentTaskRequestDto request, String strategy) {
    ResolvedRepository repository = toResolvedRepository(properties.getDefaultRepository());
    log.info(
        "Resolved repository strategy={} source={} channel={} repository={} repositoryId={}",
        strategy,
        request.source(),
        request.channelId(),
        repository.name(),
        repository.repositoryId());
    return repository;
  }

  private ResolvedRepository toResolvedRepository(RepositoryConfig repository) {
    String name = firstNonBlank(repository.getName(), properties.getDefaultRepository().getName());
    String url = firstNonBlank(repository.getUrl(), gitProperties.resolvedRepositoryUrl());
    String repositoryId =
        firstNonBlank(repository.getRepositoryId(), gitProperties.resolvedRepositoryId());

    return requireResolvedRepository(new ResolvedRepository(name, url, repositoryId));
  }

  private ResolvedRepository requireResolvedRepository(ResolvedRepository repository) {
    if (isBlank(repository.name())
        || isBlank(repository.url())
        || isBlank(repository.repositoryId())) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Unable to resolve repository name, URL, and repository ID.");
    }
    return repository;
  }

  private String firstNonBlank(String primary, String fallback) {
    return isBlank(primary) ? fallback : primary;
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
