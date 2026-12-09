package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class RepositoryIndexSchedulerService {

  private final RepositoryIndexProperties properties;
  private final RepositoryIndexService repositoryIndexService;

  @Scheduled(
      fixedDelayString = "${faire.repository-index.refresh-interval-ms:21600000}",
      initialDelayString = "${faire.repository-index.refresh-initial-delay-ms:1800000}")
  public void refreshIndex() {
    if (!properties.isEnabled() || !properties.isRefreshEnabled()) {
      log.info(
          "Scheduled repository indexing disabled enabled={} refreshEnabled={}",
          properties.isEnabled(),
          properties.isRefreshEnabled());
      return;
    }

    log.info(
        "Scheduled repository embedding refresh triggered refreshIntervalMs={} refreshInitialDelayMs={}",
        properties.getRefreshIntervalMs(),
        properties.getRefreshInitialDelayMs());
    repositoryIndexService.rebuildAll();
  }
}
