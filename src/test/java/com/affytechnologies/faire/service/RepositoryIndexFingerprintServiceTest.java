package com.affytechnologies.faire.service.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import java.util.List;
import org.junit.jupiter.api.Test;

class RepositoryIndexFingerprintServiceTest {

  @Test
  void fingerprintChangesWithCommitModelOrChunkingConfiguration() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    RepositoryIndexFingerprintService service = new RepositoryIndexFingerprintService(properties);
    String original = service.createFingerprint(repository(), "commit-one");

    String changedCommit = service.createFingerprint(repository(), "commit-two");
    properties.setEmbeddingModel("replacement-model");
    String changedModel = service.createFingerprint(repository(), "commit-one");
    properties.setEmbeddingModel("text-embedding-3-small");
    properties.setFileAllowlist(List.of("src/**"));
    String changedFileRules = service.createFingerprint(repository(), "commit-one");

    assertThat(original)
        .isNotEqualTo(changedCommit)
        .isNotEqualTo(changedModel)
        .isNotEqualTo(changedFileRules);
  }

  @Test
  void equivalentPatternOrderingProducesTheSameFingerprint() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setFileAllowlist(List.of("src/**", "docs/**"));
    RepositoryIndexFingerprintService service = new RepositoryIndexFingerprintService(properties);
    String first = service.createFingerprint(repository(), "commit");
    properties.setFileAllowlist(List.of("docs/**", "src/**"));

    assertThat(service.createFingerprint(repository(), "commit")).isEqualTo(first);
  }

  private RepositoryConfig repository() {
    RepositoryConfig repository = new RepositoryConfig();
    repository.setKey("web");
    repository.setName("web");
    repository.setUrl("https://gitlab.example/acme/web.git");
    repository.setRepositoryId("101");
    repository.setDescription("Web application");
    return repository;
  }
}
