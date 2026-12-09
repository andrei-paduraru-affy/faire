package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.config.properties.AgentExecutionProperties;
import com.affytechnologies.faire.config.properties.AiJobExecutionProperties;
import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import jakarta.annotation.PreDestroy;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class SlackTaskQueueLeaseService {

  private final SlackTaskQueueRepository queueRepository;
  private final AiJobExecutionProperties executionProperties;
  private final ScheduledExecutorService heartbeatExecutor;

  public SlackTaskQueueLeaseService(
      SlackTaskQueueRepository queueRepository,
      AiJobExecutionProperties executionProperties,
      AgentExecutionProperties agentExecutionProperties) {
    this.queueRepository = queueRepository;
    this.executionProperties = executionProperties;
    AtomicInteger threadNumber = new AtomicInteger();
    this.heartbeatExecutor =
        Executors.newScheduledThreadPool(
            Math.max(1, agentExecutionProperties.getMaxParallelJobs()),
            runnable -> {
              Thread thread =
                  new Thread(
                      runnable, "slack-queue-heartbeat-" + threadNumber.incrementAndGet());
              thread.setDaemon(true);
              return thread;
            });
  }

  public QueueLeaseHeartbeat startHeartbeat(UUID queueId, String leaseOwner) {
    AtomicBoolean owned = new AtomicBoolean(true);
    AtomicReference<ScheduledFuture<?>> scheduledFuture = new AtomicReference<>();
    QueueLeaseHeartbeat heartbeat =
        new QueueLeaseHeartbeat() {
          @Override
          public boolean renew() {
            if (!owned.get()) {
              return false;
            }
            try {
              LocalDateTime now = now();
              int renewed =
                  queueRepository.renewLease(
                      queueId,
                      SlackTaskQueueStatus.PROCESSING,
                      leaseOwner,
                      now.plus(executionProperties.getLeaseDuration()),
                      now);
              if (renewed == 1) {
                return true;
              }
              owned.set(false);
              cancel(scheduledFuture.get());
              log.warn("Slack queue lease was lost id={} leaseOwner={}", queueId, leaseOwner);
              return false;
            } catch (RuntimeException ex) {
              log.warn(
                  "Slack queue heartbeat failed id={} leaseOwner={} errorType={}",
                  queueId,
                  leaseOwner,
                  ex.getClass().getSimpleName());
              return false;
            }
          }

          @Override
          public void close() {
            owned.set(false);
            cancel(scheduledFuture.get());
          }
        };
    ScheduledFuture<?> future =
        heartbeatExecutor.scheduleAtFixedRate(
            heartbeat::renew,
            executionProperties.getHeartbeatInterval().toMillis(),
            executionProperties.getHeartbeatInterval().toMillis(),
            TimeUnit.MILLISECONDS);
    scheduledFuture.set(future);
    return heartbeat;
  }

  private void cancel(ScheduledFuture<?> future) {
    if (future != null) {
      future.cancel(false);
    }
  }

  @PreDestroy
  void shutdown() {
    heartbeatExecutor.shutdownNow();
  }

  private LocalDateTime now() {
    return LocalDateTime.now(ZoneOffset.UTC);
  }

  public interface QueueLeaseHeartbeat extends AutoCloseable {
    boolean renew();

    @Override
    void close();
  }
}
