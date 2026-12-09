package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.config.properties.SlackTaskQueueProperties;
import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class SlackTaskQueueCleanupService {

  private static final List<SlackTaskQueueStatus> TERMINAL_STATUSES =
      List.of(SlackTaskQueueStatus.COMPLETED, SlackTaskQueueStatus.FAILED);

  private final SlackTaskQueueRepository queueRepository;
  private final SlackTaskQueueProperties queueProperties;

  @Scheduled(
      fixedDelayString = "${faire.agent.queue.cleanup-interval:PT6H}",
      initialDelayString = "${faire.agent.queue.cleanup-interval:PT6H}")
  public void cleanup() {
    LocalDateTime cutoff = now().minus(queueProperties.getRetentionPeriod());
    int deleted = queueRepository.deleteTerminalItemsCompletedBefore(TERMINAL_STATUSES, cutoff);
    if (deleted > 0) {
      log.info("Deleted expired Slack queue records count={} cutoff={}", deleted, cutoff);
    }
  }

  private LocalDateTime now() {
    return LocalDateTime.now(ZoneOffset.UTC);
  }
}
