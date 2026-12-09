package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class RepositoryIndexFingerprintService {

  private static final String FINGERPRINT_VERSION = "1";

  private final RepositoryIndexProperties properties;

  public RepositoryIndexFingerprintService(RepositoryIndexProperties properties) {
    this.properties = properties;
  }

  public String createFingerprint(RepositoryConfig repository, String commitSha) {
    String canonicalConfiguration =
        String.join(
            "\n",
            "fingerprintVersion=" + FINGERPRINT_VERSION,
            "chunkerVersion=" + RepositoryIndexChunkerService.CHUNKER_VERSION,
            "secretScannerVersion=" + RepositorySecretScannerService.SCANNER_VERSION,
            "repositoryKey=" + value(repository.getKey()),
            "repositoryName=" + value(repository.getName()),
            "repositoryId=" + value(repository.getRepositoryId()),
            "repositoryUrl=" + value(repository.getUrl()),
            "repositoryDescription=" + value(repository.getDescription()),
            "commitSha=" + value(commitSha),
            "embeddingProvider=" + properties.resolvedEmbeddingProvider().value(),
            "embeddingApiBaseUrl=" + value(embeddingBaseUrl()),
            "embeddingModel=" + value(properties.getEmbeddingModel()),
            "embeddingDimensions=" + properties.getEmbeddingDimensions(),
            "maxFileBytes=" + properties.getMaxFileBytes(),
            "maxChunkChars=" + properties.getMaxChunkChars(),
            "maxChunksPerRepository=" + properties.getMaxChunksPerRepository(),
            "maxSourceFilesPerRepository=" + properties.getMaxSourceFilesPerRepository(),
            "fileAllowlist=" + canonicalList(properties.getFileAllowlist()),
            "fileDenylist=" + canonicalList(properties.getFileDenylist()));
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of()
          .formatHex(digest.digest(canonicalConfiguration.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException ex) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR, "SHA-256 is unavailable.", ex);
    }
  }

  private String embeddingBaseUrl() {
    return switch (properties.resolvedEmbeddingProvider()) {
      case OPENAI -> properties.getOpenaiApiBaseUrl();
      case VOYAGE -> properties.getVoyageApiBaseUrl();
    };
  }

  private String canonicalList(List<String> values) {
    if (values == null) {
      return "";
    }
    return values.stream()
        .filter(value -> value != null && !value.isBlank())
        .sorted()
        .toList()
        .toString();
  }

  private String value(String value) {
    return value == null ? "" : value;
  }
}
