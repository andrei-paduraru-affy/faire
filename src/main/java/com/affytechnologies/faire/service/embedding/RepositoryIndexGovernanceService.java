package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

@Service
public class RepositoryIndexGovernanceService {

  private final Set<String> allowedIdentifiers;

  public RepositoryIndexGovernanceService(RepositoryIndexProperties properties) {
    this.allowedIdentifiers =
        Stream.concat(
                properties.getRepositoryAllowlist().stream(),
                properties.getRepositories().stream()
                    .flatMap(
                        repository ->
                            Stream.of(
                                repository.getKey(),
                                repository.getName(),
                                repository.getUrl(),
                                repository.getRepositoryId())))
            .filter(Objects::nonNull)
            .map(String::trim)
            .filter(value -> !value.isBlank())
            .map(value -> value.toLowerCase(Locale.ROOT))
            .collect(Collectors.toUnmodifiableSet());
  }

  public List<RepositoryConfig> filterAllowedRepositories(List<RepositoryConfig> repositories) {
    if (repositories == null || repositories.isEmpty()) {
      return List.of();
    }
    return repositories.stream().filter(this::isAllowed).toList();
  }

  boolean isAllowed(RepositoryConfig repository) {
    return repository != null
        && Stream.of(
                repository.getKey(),
                repository.getName(),
                repository.getUrl(),
                repository.getRepositoryId())
            .filter(Objects::nonNull)
            .map(String::trim)
            .map(value -> value.toLowerCase(Locale.ROOT))
            .anyMatch(allowedIdentifiers::contains);
  }
}
