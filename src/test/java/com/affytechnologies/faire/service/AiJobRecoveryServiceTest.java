package com.affytechnologies.faire.service.ai;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import com.affytechnologies.faire.dataaccess.repository.AiJobRepository;
import com.affytechnologies.faire.service.ai.AiJobRecoveryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AiJobRecoveryServiceTest {

  @Mock private AiJobRepository aiJobRepository;

  @Test
  void recoveryOnlyDelegatesToTheExpiredLeaseTransition() {
    when(aiJobRepository.failExpiredExecutions(
            eq(AiJobStatus.RUNNING), eq(AiJobStatus.FAILED), any(), any()))
        .thenReturn(1);
    AiJobRecoveryService service = new AiJobRecoveryService(aiJobRepository);

    service.recoverExpiredJobs();

    verify(aiJobRepository)
        .failExpiredExecutions(
            eq(AiJobStatus.RUNNING), eq(AiJobStatus.FAILED), any(), any());
  }
}
