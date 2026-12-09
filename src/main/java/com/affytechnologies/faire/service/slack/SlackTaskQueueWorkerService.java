package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.config.properties.AgentExecutionProperties;
import com.affytechnologies.faire.config.properties.AiJobExecutionProperties;
import com.affytechnologies.faire.config.properties.SlackProperties;
import com.affytechnologies.faire.config.properties.SlackTaskQueueProperties;
import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueClaimRepository;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import jakarta.annotation.PreDestroy;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class SlackTaskQueueWorkerService {

  private final SlackTaskQueueClaimRepository claimRepository;
  private final SlackTaskQueueRepository queueRepository;
  private final SlackTaskQueueProcessor processor;
  private final AiJobExecutionProperties executionProperties;
  private final SlackTaskQueueProperties queueProperties;
  private final SlackProperties slackProperties;
  private final int maxParallelJobs;
  private final AtomicInteger activeJobs = new AtomicInteger();
  private final ThreadPoolExecutor workerExecutor;

  public SlackTaskQueueWorkerService(
      SlackTaskQueueClaimRepository claimRepository,
      SlackTaskQueueRepository queueRepository,
      SlackTaskQueueProcessor processor,
      AiJobExecutionProperties executionProperties,
      SlackTaskQueueProperties queueProperties,
      SlackProperties slackProperties,
      AgentExecutionProperties agentExecutionProperties) {
    this.claimRepository = claimRepository;
    this.queueRepository = queueRepository;
    this.processor = processor;
    this.executionProperties = executionProperties;
    this.queueProperties = queueProperties;
    this.slackProperties = slackProperties;
    this.maxParallelJobs = Math.max(1, agentExecutionProperties.getMaxParallelJobs());
    AtomicInteger threadNumber = new AtomicInteger();
    this.workerExecutor =
        new ThreadPoolExecutor(
            maxParallelJobs,
            maxParallelJobs,
            0,
            TimeUnit.MILLISECONDS,
            new SynchronousQueue<>(),
            runnable -> {
              Thread thread =
                  new Thread(runnable, "slack-db-worker-" + threadNumber.incrementAndGet());
              thread.setDaemon(true);
              return thread;
            },
            new ThreadPoolExecutor.AbortPolicy());
  }

  @Scheduled(
      fixedDelayString = "${faire.agent.queue.poll-interval:PT1S}",
      initialDelayString = "${faire.agent.queue.poll-initial-delay:PT1S}")
  public synchronized void poll() {
    if (!slackProperties.isEnabled()) {
      return;
    }
    int availableWorkers = maxParallelJobs - activeJobs.get();
    for (int index = 0; index < availableWorkers; index++) {
      LocalDateTime now = now();
      String leaseOwner = executionProperties.getWorkerId() + ":" + UUID.randomUUID();
      var claimed =
          claimRepository.claimNext(
              leaseOwner, now.plus(executionProperties.getLeaseDuration()), now);
      if (claimed.isEmpty()) {
        return;
      }
      submit(claimed.get(), leaseOwner);
    }
  }

  private void submit(UUID queueId, String leaseOwner) {
    activeJobs.incrementAndGet();
    try {
      workerExecutor.execute(
          () -> {
            try {
              processor.process(queueId, leaseOwner);
            } catch (RuntimeException ex) {
              log.error(
                  "Unhandled Slack queue worker failure id={} errorType={}",
                  queueId,
                  ex.getClass().getSimpleName());
              releaseAfterWorkerFailure(queueId, leaseOwner);
            } finally {
              activeJobs.decrementAndGet();
            }
          });
    } catch (RuntimeException ex) {
      activeJobs.decrementAndGet();
      releaseAfterWorkerFailure(queueId, leaseOwner);
      throw ex;
    }
  }

  private void releaseAfterWorkerFailure(UUID queueId, String leaseOwner) {
    LocalDateTime now = now();
    queueRepository.releaseForRetry(
        queueId,
        SlackTaskQueueStatus.PROCESSING,
        SlackTaskQueueStatus.QUEUED,
        leaseOwner,
        now.plus(queueProperties.getRetryDelay()),
        "Slack queue worker stopped before completing the task.",
        now);
  }

  @PreDestroy
  void shutdown() {
    workerExecutor.shutdownNow();
  }

  int activeJobs() {
    return activeJobs.get();
  }

  private LocalDateTime now() {
    return LocalDateTime.now(ZoneOffset.UTC);
  }
}
