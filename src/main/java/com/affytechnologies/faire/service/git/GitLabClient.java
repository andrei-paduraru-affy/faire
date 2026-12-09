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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;

@Service
@ConditionalOnProperty(prefix = "faire.git", name = "provider", havingValue = "gitlab")
@Slf4j
public class GitLabClient implements GitClient {

  private static final String NEXT_PAGE_HEADER = "X-Next-Page";
  private static final String PRIVATE_TOKEN_HEADER = "PRIVATE-TOKEN";
  private static final ParameterizedTypeReference<List<GitLabProjectResponse>> PROJECT_LIST_TYPE =
      new ParameterizedTypeReference<>() {};

  private final GitProperties gitProperties;
  private final RepositoryIndexProperties indexProperties;
  private final ExternalOperationRetryService retryService;
  private final RestClient restClient;

  public GitLabClient(
      GitProperties gitProperties,
      RepositoryIndexProperties indexProperties,
      ExternalOperationRetryService retryService,
      RestClient.Builder restClientBuilder) {
    this.gitProperties = gitProperties;
    this.indexProperties = indexProperties;
    this.retryService = retryService;
    this.restClient =
        restClientBuilder.clone().baseUrl(gitProperties.getGitlab().getApiBaseUrl()).build();
  }

  @Override
  public GitProvider provider() {
    return GitProvider.GITLAB;
  }

  @Override
  public List<RepositoryConfig> resolveRepositories() {
    if (!indexProperties.isDiscoverRepositories()) {
      log.info(
          "GitLab repository discovery disabled; using configured repositories count={}",
          indexProperties.getRepositories().size());
      return indexProperties.getRepositories();
    }

    try {
      List<RepositoryConfig> repositories =
          retryService.executeHttp("gitlab.repository-discovery", this::discoverRepositories);
      if (!repositories.isEmpty()) {
        log.info("GitLab repository discovery resolved repositories={}", repositories.size());
        return repositories;
      }
      log.warn(
          "GitLab repository discovery returned no repositories; using configured repositories count={}",
          indexProperties.getRepositories().size());
    } catch (RestClientException ex) {
      log.error(
          "GitLab repository discovery failed; using configured repositories count={}",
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
    LinkedMultiValueMap<String, String> body = new LinkedMultiValueMap<>();
    body.add("source_branch", sourceBranch);
    body.add("target_branch", targetBranch);
    body.add("title", metadata.title());
    body.add("description", metadata.description());
    body.add("remove_source_branch", "false");

    GitLabMergeRequestResponse response =
        restClient
            .post()
            .uri(
                uriBuilder ->
                    uriBuilder.pathSegment("projects", repositoryId, "merge_requests").build())
            .header(PRIVATE_TOKEN_HEADER, gitProperties.getGitlab().getToken())
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(body)
            .retrieve()
            .body(GitLabMergeRequestResponse.class);
    if (response == null || isBlank(response.webUrl())) {
      throw new BusinessException(
          HttpStatus.BAD_GATEWAY, "GitLab did not return a merge request URL.");
    }
    return response.webUrl();
  }

  private List<RepositoryConfig> discoverRepositories() {
    List<RepositoryConfig> repositories = new ArrayList<>();
    int page = 1;
    int perPage = Math.max(1, Math.min(indexProperties.getRepositoriesPerPage(), 100));
    int maxRepositories = Math.max(1, indexProperties.getMaxDiscoveredRepositories());

    while (repositories.size() < maxRepositories) {
      int currentPage = page;
      ResponseEntity<List<GitLabProjectResponse>> response =
          restClient
              .get()
              .uri(uriBuilder -> buildProjectsUri(uriBuilder, currentPage, perPage))
              .header(PRIVATE_TOKEN_HEADER, gitProperties.getGitlab().getToken())
              .retrieve()
              .toEntity(PROJECT_LIST_TYPE);
      List<GitLabProjectResponse> projects = response.getBody();
      if (projects == null || projects.isEmpty()) {
        break;
      }
      repositories.addAll(
          projects.stream().filter(this::isIndexableProject).map(this::toRepositoryConfig).toList());
      if (repositories.size() >= maxRepositories
          || isBlank(response.getHeaders().getFirst(NEXT_PAGE_HEADER))) {
        break;
      }
      page++;
    }

    return deduplicateByKey(repositories).stream().limit(maxRepositories).toList();
  }

  private java.net.URI buildProjectsUri(UriBuilder uriBuilder, int page, int perPage) {
    UriBuilder builder =
        uriBuilder
            .path("/projects")
            .queryParam("simple", true)
            .queryParam("per_page", perPage)
            .queryParam("page", page)
            .queryParam("order_by", "last_activity_at")
            .queryParam("sort", "desc");
    if (!indexProperties.isIncludeArchivedRepositories()) {
      builder.queryParam("archived", false);
    }
    if (gitProperties.getGitlab().isMembershipOnly()) {
      builder.queryParam("membership", true);
    }
    return builder.build();
  }

  private boolean isIndexableProject(GitLabProjectResponse project) {
    return !isBlank(project.httpUrlToRepo())
        && (indexProperties.isIncludeArchivedRepositories()
            || !Boolean.TRUE.equals(project.archived()));
  }

  RepositoryConfig toRepositoryConfig(GitLabProjectResponse project) {
    RepositoryConfig repository = new RepositoryConfig();
    repository.setKey(repositoryKey(project));
    repository.setName(firstNonBlank(project.pathWithNamespace(), project.name()));
    repository.setUrl(project.httpUrlToRepo());
    repository.setRepositoryId(String.valueOf(project.id()));
    repository.setDescription(project.description());
    return repository;
  }

  private String repositoryKey(GitLabProjectResponse project) {
    String source = firstNonBlank(project.pathWithNamespace(), project.name());
    if (isBlank(source)) {
      return "gitlab-project-" + project.id();
    }
    String key =
        source.toLowerCase().replaceAll("[^a-z0-9._-]+", "-").replaceAll("^-|-$", "");
    return isBlank(key) ? "gitlab-project-" + project.id() : key;
  }

  private List<RepositoryConfig> deduplicateByKey(List<RepositoryConfig> repositories) {
    Map<String, RepositoryConfig> deduplicated = new LinkedHashMap<>();
    for (RepositoryConfig repository : repositories) {
      String key = repository.getKey();
      if (deduplicated.containsKey(key)) {
        key = key + "-" + repository.getRepositoryId();
        repository.setKey(key);
      }
      deduplicated.put(key, repository);
    }
    return new ArrayList<>(deduplicated.values());
  }

  private String firstNonBlank(String primary, String fallback) {
    return isBlank(primary) ? fallback : primary;
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  record GitLabProjectResponse(
      long id,
      String name,
      String description,
      Boolean archived,
      @JsonProperty("path_with_namespace") String pathWithNamespace,
      @JsonProperty("http_url_to_repo") String httpUrlToRepo) {}

  record GitLabMergeRequestResponse(@JsonProperty("web_url") String webUrl) {}
}
