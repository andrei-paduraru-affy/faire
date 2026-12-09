package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import java.util.concurrent.Executor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class RepositoryIndexStartupService {

  private final RepositoryIndexProperties properties;
  private final RepositoryIndexService repositoryIndexService;

  @Qualifier("repositoryIndexExecutor")
  private final Executor repositoryIndexExecutor;

  @EventListener(ApplicationReadyEvent.class)
  public void startIndexing() {
    if (!properties.isEnabled() || !properties.isIndexOnStartup()) {
      log.info(
          "Repository startup indexing disabled enabled={} indexOnStartup={}",
          properties.isEnabled(),
          properties.isIndexOnStartup());
      return;
    }

    log.info(
        "Scheduling repository embedding rebuild on startup repositories={} workspaceRoot={}",
        properties.getRepositories().size(),
        properties.getWorkspaceRoot());
    repositoryIndexExecutor.execute(repositoryIndexService::rebuildAll);
  }
}
