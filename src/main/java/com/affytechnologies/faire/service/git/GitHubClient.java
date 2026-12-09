package com.affytechnologies.faire.service.git;

import com.affytechnologies.faire.config.properties.GitProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.dto.ChangeRequestMetadata;
import com.affytechnologies.faire.dataaccess.dto.GitCredentials;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.service.external.ExternalOperationRetryService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Service
@ConditionalOnProperty(prefix = "faire.git", name = "provider", havingValue = "github")
@Slf4j
public class GitHubClient implements GitClient {

  private static final String API_VERSION = "2022-11-28";
  private static final String API_VERSION_HEADER = "X-GitHub-Api-Version";
  private static final ParameterizedTypeReference<List<GitHubRepositoryResponse>>
      REPOSITORY_LIST_TYPE = new ParameterizedTypeReference<>() {};

  private final GitProperties gitProperties;
  private final RepositoryIndexProperties indexProperties;
  private final ExternalOperationRetryService retryService;
  private final RestClient restClient;

  public GitHubClient(
      GitProperties gitProperties,
      RepositoryIndexProperties indexProperties,
      ExternalOperationRetryService retryService,
      RestClient.Builder restClientBuilder) {
    this.gitProperties = gitProperties;
    this.indexProperties = indexProperties;
    this.retryService = retryService;
    this.restClient =
        restClientBuilder.clone().baseUrl(gitProperties.getGithub().getApiBaseUrl()).build();
  }

  @Override
  public GitProvider provider() {
    return GitProvider.GITHUB;
  }

  @Override
  public List<RepositoryConfig> resolveRepositories() {
    if (!indexProperties.isDiscoverRepositories()) {
      log.info(
          "GitHub repository discovery disabled; using configured repositories count={}",
          indexProperties.getRepositories().size());
      return indexProperties.getRepositories();
    }

    try {
      List<RepositoryConfig> repositories =
          retryService.executeHttp("github.repository-discovery", this::discoverRepositories);
      if (!repositories.isEmpty()) {
        log.info("GitHub repository discovery resolved repositories={}", repositories.size());
        return repositories;
      }
      log.warn(
          "GitHub repository discovery returned no repositories; using configured repositories count={}",
          indexProperties.getRepositories().size());
    } catch (RestClientException ex) {
      log.error(
          "GitHub repository discovery failed; using configured repositories count={}",
          indexProperties.getRepositories().size(),
          ex);
    }
    return indexProperties.getRepositories();
  }

  @Override
  public GitCredentials credentials() {
    return new GitCredentials(gitProperties.selectedUsername(), gitProperties.selectedToken());
  }

  @Override
  public String createChangeRequest(
      String repositoryId,
      String sourceBranch,
      String targetBranch,
      ChangeRequestMetadata metadata) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("title", metadata.title());
    body.put("body", metadata.description());
    body.put("head", sourceBranch);
    body.put("base", targetBranch);

    GitHubPullRequestResponse response =
        restClient
            .post()
            .uri(uriBuilder -> {
              String[] repository = splitRepositoryId(repositoryId);
              return uriBuilder.pathSegment("repos", repository[0], repository[1], "pulls").build();
            })
            .headers(this::setGitHubHeaders)
            .contentType(MediaType.APPLICATION_JSON)
            .body(body)
            .retrieve()
            .body(GitHubPullRequestResponse.class);
    if (response == null || isBlank(response.htmlUrl())) {
      throw new BusinessException(
          HttpStatus.BAD_GATEWAY, "GitHub did not return a pull request URL.");
    }
    return response.htmlUrl();
  }

  private List<RepositoryConfig> discoverRepositories() {
    List<RepositoryConfig> repositories = new ArrayList<>();
    int page = 1;
    int perPage = Math.max(1, Math.min(indexProperties.getRepositoriesPerPage(), 100));
    int maxRepositories = Math.max(1, indexProperties.getMaxDiscoveredRepositories());

    while (repositories.size() < maxRepositories) {
      int currentPage = page;
      ResponseEntity<List<GitHubRepositoryResponse>> response =
          restClient
              .get()
              .uri(
                  uriBuilder ->
                      uriBuilder
                          .pathSegment("user", "repos")
                          .queryParam("visibility", "all")
                          .queryParam("affiliation", "owner,collaborator,organization_member")
                          .queryParam("sort", "pushed")
                          .queryParam("direction", "desc")
                          .queryParam("per_page", perPage)
                          .queryParam("page", currentPage)
                          .build())
              .headers(this::setGitHubHeaders)
              .retrieve()
              .toEntity(REPOSITORY_LIST_TYPE);
      List<GitHubRepositoryResponse> pageRepositories = response.getBody();
      if (pageRepositories == null || pageRepositories.isEmpty()) {
        break;
      }
      repositories.addAll(
          pageRepositories.stream()
              .filter(this::isIndexableRepository)
              .map(this::toRepositoryConfig)
              .toList());
      if (repositories.size() >= maxRepositories || !hasNextPage(response.getHeaders())) {
        break;
      }
      page++;
    }

    return deduplicateByKey(repositories).stream().limit(maxRepositories).toList();
  }

  private void setGitHubHeaders(HttpHeaders headers) {
    headers.setBearerAuth(gitProperties.getGithub().getToken());
    headers.setAccept(List.of(MediaType.parseMediaType("application/vnd.github+json")));
    headers.set(API_VERSION_HEADER, API_VERSION);
  }

  private boolean hasNextPage(HttpHeaders headers) {
    String link = headers.getFirst(HttpHeaders.LINK);
    return link != null && link.contains("rel=\"next\"");
  }

  private boolean isIndexableRepository(GitHubRepositoryResponse repository) {
    return !isBlank(repository.cloneUrl())
        && !isBlank(repository.fullName())
        && (indexProperties.isIncludeArchivedRepositories()
            || !Boolean.TRUE.equals(repository.archived()));
  }

  RepositoryConfig toRepositoryConfig(GitHubRepositoryResponse response) {
    RepositoryConfig repository = new RepositoryConfig();
    repository.setKey(repositoryKey(response.fullName(), response.id()));
    repository.setName(firstNonBlank(response.fullName(), response.name()));
    repository.setUrl(response.cloneUrl());
    repository.setRepositoryId(response.fullName());
    repository.setDescription(response.description());
    return repository;
  }

  private String repositoryKey(String fullName, long id) {
    if (isBlank(fullName)) {
      return "github-repository-" + id;
    }
    String key =
        fullName.toLowerCase().replaceAll("[^a-z0-9._-]+", "-").replaceAll("^-|-$", "");
    return isBlank(key) ? "github-repository-" + id : key;
  }

  private List<RepositoryConfig> deduplicateByKey(List<RepositoryConfig> repositories) {
    Map<String, RepositoryConfig> deduplicated = new LinkedHashMap<>();
    for (RepositoryConfig repository : repositories) {
      deduplicated.putIfAbsent(repository.getKey(), repository);
    }
    return new ArrayList<>(deduplicated.values());
  }

  private String[] splitRepositoryId(String repositoryId) {
    if (isBlank(repositoryId)) {
      throw new BusinessException(
          HttpStatus.BAD_REQUEST,
          "GitHub repositoryId must use the owner/repository format.");
    }
    String[] parts = repositoryId.split("/", -1);
    if (parts.length != 2 || isBlank(parts[0]) || isBlank(parts[1])) {
      throw new BusinessException(
          HttpStatus.BAD_REQUEST,
          "GitHub repositoryId must use the owner/repository format.");
    }
    return parts;
  }

  private String firstNonBlank(String primary, String fallback) {
    return isBlank(primary) ? fallback : primary;
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  record GitHubRepositoryResponse(
      long id,
      String name,
      String description,
      Boolean archived,
      @JsonProperty("full_name") String fullName,
      @JsonProperty("clone_url") String cloneUrl) {}

  record GitHubPullRequestResponse(@JsonProperty("html_url") String htmlUrl) {}
}
