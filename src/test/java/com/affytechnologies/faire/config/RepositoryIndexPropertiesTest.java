package com.affytechnologies.faire.config.properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import org.junit.jupiter.api.Test;

class RepositoryIndexPropertiesTest {

  @Test
  void acceptsTheDefaultEmbeddingDimensions() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();

    assertThatCode(properties::validate).doesNotThrowAnyException();
  }

  @Test
  void acceptsAProviderSpecificEmbeddingWidth() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setEmbeddingProvider("voyage");
    properties.setEmbeddingDimensions(1024);

    assertThatCode(properties::validate).doesNotThrowAnyException();
    assertThat(properties.resolvedEmbeddingProvider())
        .isEqualTo(RepositoryIndexProperties.EmbeddingProvider.VOYAGE);
  }

  @Test
  void rejectsNonPositiveEmbeddingDimensions() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setEmbeddingDimensions(0);

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("must be positive");
  }

  @Test
  void rejectsAnUnknownEmbeddingProvider() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setEmbeddingProvider("cohere");

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("must be openai or voyage");
  }

  @Test
  void rejectsAnEmptyFileAllowlistWhileIndexingIsEnabled() {
    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.getFileAllowlist().clear();

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FAIRE_REPOSITORY_INDEX_FILE_ALLOWLIST");
  }
}
