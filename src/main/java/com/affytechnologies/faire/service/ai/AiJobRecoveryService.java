package com.affytechnologies.faire.service.ai;

import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import com.affytechnologies.faire.dataaccess.repository.AiJobRepository;
import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class AiJobRecoveryService {

  private static final String EXPIRED_EXECUTION_MESSAGE =
      "Agent execution did not complete before its lease or deadline expired.";

  private final AiJobRepository aiJobRepository;

  @PostConstruct
  public void recoverExpiredJobsAtStartup() {
    recoverExpiredJobs();
  }

  @Scheduled(fixedDelayString = "${faire.agent.job.recovery-interval:PT1M}")
  public void recoverExpiredJobs() {
    int recovered =
        aiJobRepository.failExpiredExecutions(
            AiJobStatus.RUNNING, AiJobStatus.FAILED, EXPIRED_EXECUTION_MESSAGE, now());
    if (recovered > 0) {
      log.warn("Marked expired AI job executions as failed count={}", recovered);
    }
  }

  private LocalDateTime now() {
    return LocalDateTime.now(ZoneOffset.UTC);
  }
}
