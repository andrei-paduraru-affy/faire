package com.affytechnologies.faire.service.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RepositorySecretScannerServiceTest {

  private final RepositorySecretScannerService service = new RepositorySecretScannerService();

  @Test
  void detectsKnownTokensAndLiteralSensitiveAssignments() {
    assertThat(
            service.containsPotentialSecret(
                "token=github_pat_abcdefghijklmnopqrstuvwxyz123456"))
        .isTrue();
    assertThat(
            service.containsPotentialSecret(
                "client_secret: 'abcdefghijklmnopqrstuvwxyz123456'"))
        .isTrue();
  }

  @Test
  void permitsEnvironmentReferencesAndOrdinarySource() {
    assertThat(service.containsPotentialSecret("api_key: ${OPENAI_API_KEY:}"))
        .isFalse();
    assertThat(service.containsPotentialSecret("String token = properties.getToken();"))
        .isFalse();
  }
}
