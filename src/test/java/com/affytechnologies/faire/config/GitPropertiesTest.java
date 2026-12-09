package com.affytechnologies.faire.config.properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.affytechnologies.faire.config.properties.GitProperties;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import org.junit.jupiter.api.Test;

class GitPropertiesTest {

  @Test
  void rejectsMissingProvider() {
    GitProperties properties = new GitProperties();

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FAIRE_GIT_PROVIDER");
  }

  @Test
  void rejectsBothProviderTokens() {
    GitProperties properties = new GitProperties();
    properties.setProvider(GitProvider.GITLAB);
    properties.getGitlab().setToken("gitlab-token");
    properties.getGithub().setToken("github-token");

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("only one provider token");
  }

  @Test
  void rejectsMissingSelectedProviderToken() {
    GitProperties properties = new GitProperties();
    properties.setProvider(GitProvider.GITHUB);

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("GITHUB_TOKEN");
  }

  @Test
  void resolvesLegacyGitLabRepositorySettings() {
    GitProperties properties = new GitProperties();
    properties.setProvider(GitProvider.GITLAB);
    properties.getGitlab().setToken("token");
    properties.getGitlab().setLegacyRepositoryUrl("https://gitlab.com/acme/web.git");
    properties.getGitlab().setLegacyProjectId("101");
    properties.getGitlab().setLegacyTargetBranch("develop");

    properties.validate();

    assertThat(properties.resolvedRepositoryUrl())
        .isEqualTo("https://gitlab.com/acme/web.git");
    assertThat(properties.resolvedRepositoryId()).isEqualTo("101");
    assertThat(properties.resolvedTargetBranch()).isEqualTo("develop");
  }

  @Test
  void doesNotApplyLegacyGitLabSettingsToGitHub() {
    GitProperties properties = new GitProperties();
    properties.setProvider(GitProvider.GITHUB);
    properties.getGithub().setToken("token");
    properties.getGitlab().setLegacyRepositoryUrl("https://gitlab.com/acme/web.git");
    properties.getGitlab().setLegacyProjectId("101");

    properties.validate();

    assertThat(properties.resolvedRepositoryUrl()).isNull();
    assertThat(properties.resolvedRepositoryId()).isNull();
  }
}
