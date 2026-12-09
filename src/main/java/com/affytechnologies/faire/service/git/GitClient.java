package com.affytechnologies.faire.service.git;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.dto.ChangeRequestMetadata;
import com.affytechnologies.faire.dataaccess.dto.GitCredentials;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import java.util.List;

public interface GitClient {

  GitProvider provider();

  List<RepositoryConfig> resolveRepositories();

  GitCredentials credentials();

  String createChangeRequest(
      String repositoryId,
      String sourceBranch,
      String targetBranch,
      ChangeRequestMetadata metadata);
}
