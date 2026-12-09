package com.affytechnologies.faire.service.ai;

import com.affytechnologies.faire.config.properties.AgentExecutionProperties;
import com.affytechnologies.faire.config.properties.AiJobExecutionProperties;
import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import com.affytechnologies.faire.dataaccess.repository.AiJobRepository;
import jakarta.annotation.PreDestroy;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class AiJobLeaseService {

  private final AiJobRepository aiJobRepository;
  private final AiJobExecutionProperties properties;
  private final ScheduledExecutorService heartbeatExecutor;

  public AiJobLeaseService(
      AiJobRepository aiJobRepository,
      AiJobExecutionProperties properties,
      AgentExecutionProperties agentExecutionProperties) {
    this.aiJobRepository = aiJobRepository;
    this.properties = properties;
    AtomicInteger threadNumber = new AtomicInteger();
    this.heartbeatExecutor =
        Executors.newScheduledThreadPool(
            Math.max(1, agentExecutionProperties.getMaxParallelJobs()),
            runnable -> {
              Thread thread =
                  new Thread(runnable, "ai-job-heartbeat-" + threadNumber.incrementAndGet());
              thread.setDaemon(true);
              return thread;
            });
  }

  public LeaseHeartbeat startHeartbeat(
      UUID jobId, String leaseOwner, LocalDateTime executionDeadlineAt) {
    AtomicReference<ScheduledFuture<?>> scheduledFuture = new AtomicReference<>();
    Runnable heartbeat =
        () -> {
          try {
            LocalDateTime now = now();
            LocalDateTime leaseExpiresAt =
                earliest(now.plus(properties.getLeaseDuration()), executionDeadlineAt);
            int renewed =
                aiJobRepository.renewExecutionLease(
                    jobId, AiJobStatus.RUNNING, leaseOwner, leaseExpiresAt, now);
            if (renewed == 0) {
              log.warn("AI job execution lease was lost id={} leaseOwner={}", jobId, leaseOwner);
              ScheduledFuture<?> future = scheduledFuture.get();
              if (future != null) {
                future.cancel(false);
              }
            }
          } catch (RuntimeException ex) {
            log.warn(
                "AI job execution heartbeat failed id={} leaseOwner={} errorType={}",
                jobId,
                leaseOwner,
                ex.getClass().getSimpleName());
          }
        };
    ScheduledFuture<?> future =
        heartbeatExecutor.scheduleAtFixedRate(
            heartbeat,
            properties.getHeartbeatInterval().toMillis(),
            properties.getHeartbeatInterval().toMillis(),
            TimeUnit.MILLISECONDS);
    scheduledFuture.set(future);
    return () -> future.cancel(false);
  }

  @PreDestroy
  void shutdown() {
    heartbeatExecutor.shutdownNow();
  }

  private LocalDateTime earliest(LocalDateTime left, LocalDateTime right) {
    return left.isBefore(right) ? left : right;
  }

  private LocalDateTime now() {
    return LocalDateTime.now(ZoneOffset.UTC);
  }

  @FunctionalInterface
  public interface LeaseHeartbeat extends AutoCloseable {
    @Override
    void close();
  }
}
