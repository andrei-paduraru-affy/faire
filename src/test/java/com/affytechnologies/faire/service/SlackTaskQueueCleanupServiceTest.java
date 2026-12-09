package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.SlackTaskQueueProperties;
import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SlackTaskQueueCleanupServiceTest {

  @Test
  void deletesOnlyTerminalRowsOlderThanRetentionPeriod() {
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    SlackTaskQueueProperties queueProperties = new SlackTaskQueueProperties();
    queueProperties.setRetentionPeriod(Duration.ofDays(7));
    when(queueRepository.deleteTerminalItemsCompletedBefore(any(), any())).thenReturn(3);
    SlackTaskQueueCleanupService service =
        new SlackTaskQueueCleanupService(queueRepository, queueProperties);
    LocalDateTime earliestExpectedCutoff = LocalDateTime.now(ZoneOffset.UTC).minusDays(7);

    service.cleanup();

    LocalDateTime latestExpectedCutoff = LocalDateTime.now(ZoneOffset.UTC).minusDays(7);
    ArgumentCaptor<LocalDateTime> cutoffCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
    verify(queueRepository)
        .deleteTerminalItemsCompletedBefore(
            eq(List.of(SlackTaskQueueStatus.COMPLETED, SlackTaskQueueStatus.FAILED)),
            cutoffCaptor.capture());
    assertThat(cutoffCaptor.getValue())
        .isBetween(earliestExpectedCutoff, latestExpectedCutoff);
  }
}
