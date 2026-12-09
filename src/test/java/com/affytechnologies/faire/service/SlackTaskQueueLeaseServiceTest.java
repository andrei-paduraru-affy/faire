package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.AgentExecutionProperties;
import com.affytechnologies.faire.config.properties.AiJobExecutionProperties;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.affytechnologies.faire.service.slack.SlackTaskQueueLeaseService;
import org.junit.jupiter.api.Test;

class SlackTaskQueueLeaseServiceTest {

  @Test
  void heartbeatRenewsClaimedQueueLease() throws Exception {
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    AiJobExecutionProperties executionProperties = new AiJobExecutionProperties();
    executionProperties.setHeartbeatInterval(Duration.ofMillis(5));
    executionProperties.setLeaseDuration(Duration.ofSeconds(1));
    CountDownLatch renewed = new CountDownLatch(1);
    when(queueRepository.renewLease(any(), any(), any(), any(), any()))
        .thenAnswer(
            invocation -> {
              renewed.countDown();
              return 1;
            });
    SlackTaskQueueLeaseService service =
        new SlackTaskQueueLeaseService(
            queueRepository, executionProperties, new AgentExecutionProperties());

    var heartbeat = service.startHeartbeat(UUID.randomUUID(), "worker:run");

    assertThat(renewed.await(1, TimeUnit.SECONDS)).isTrue();
    heartbeat.close();
    service.shutdown();
  }
}
