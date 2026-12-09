package com.affytechnologies.faire.config.properties;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "faire.git")
public class GitProperties {

  private GitProvider provider;
  private String repositoryUrl;
  private String repositoryId;
  private String targetBranch;
  private GitLab gitlab = new GitLab();
  private GitHub github = new GitHub();

  @PostConstruct
  void validate() {
    if (provider == null) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "FAIRE_GIT_PROVIDER must be configured as either gitlab or github.");
    }
    if (!isBlank(gitlab.getToken()) && !isBlank(github.getToken())) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Configure only one provider token: GITLAB_TOKEN or GITHUB_TOKEN.");
    }
    if (isBlank(selectedToken())) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          provider == GitProvider.GITLAB
              ? "GITLAB_TOKEN is required when FAIRE_GIT_PROVIDER=gitlab."
              : "GITHUB_TOKEN is required when FAIRE_GIT_PROVIDER=github.");
    }
  }

  public String selectedToken() {
    if (provider == null) {
      return null;
    }
    return provider == GitProvider.GITLAB ? gitlab.getToken() : github.getToken();
  }

  public String selectedUsername() {
    return provider == GitProvider.GITLAB ? "oauth2" : "x-access-token";
  }

  public String resolvedRepositoryUrl() {
    return firstNonBlank(
        repositoryUrl,
        provider == GitProvider.GITLAB ? gitlab.getLegacyRepositoryUrl() : null);
  }

  public String resolvedRepositoryId() {
    return firstNonBlank(
        repositoryId, provider == GitProvider.GITLAB ? gitlab.getLegacyProjectId() : null);
  }

  public String resolvedTargetBranch() {
    return firstNonBlank(
        targetBranch, provider == GitProvider.GITLAB ? gitlab.getLegacyTargetBranch() : null);
  }

  private String firstNonBlank(String primary, String fallback) {
    return isBlank(primary) ? fallback : primary;
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  @Getter
  @Setter
  public static class GitLab {
    private String token;
    private String apiBaseUrl = "https://gitlab.com/api/v4";
    private String legacyRepositoryUrl;
    private String legacyProjectId;
    private String legacyTargetBranch;
    private boolean membershipOnly = true;
  }

  @Getter
  @Setter
  public static class GitHub {
    private String token;
    private String apiBaseUrl = "https://api.github.com";
  }
}
