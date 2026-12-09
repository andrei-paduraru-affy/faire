package com.affytechnologies.faire.service.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import java.util.List;
import org.junit.jupiter.api.Test;

class RepositoryIndexGovernanceServiceTest {

  @Test
  void permitsExplicitlyConfiguredAndAllowlistedRepositoriesOnly() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setRepositories(List.of(repository("configured", "101")));
    properties.setRepositoryAllowlist(List.of("group/allowed"));
    RepositoryIndexGovernanceService service = new RepositoryIndexGovernanceService(properties);

    List<RepositoryConfig> allowed =
        service.filterAllowedRepositories(
            List.of(
                repository("configured-discovery-key", "101"),
                repository("group/allowed", "202"),
                repository("group/denied", "303")));

    assertThat(allowed)
        .extracting(RepositoryConfig::getRepositoryId)
        .containsExactly("101", "202");
  }

  @Test
  void deniesDiscoveredRepositoriesWhenNoAllowlistIsConfigured() {
    RepositoryIndexGovernanceService service =
        new RepositoryIndexGovernanceService(new RepositoryIndexProperties());

    assertThat(
            service.filterAllowedRepositories(
                List.of(repository("group/private", "101"))))
        .isEmpty();
  }

  private RepositoryConfig repository(String key, String repositoryId) {
    RepositoryConfig repository = new RepositoryConfig();
    repository.setKey(key);
    repository.setName(key);
    repository.setUrl("https://gitlab.example/" + key + ".git");
    repository.setRepositoryId(repositoryId);
    return repository;
  }
}
