package com.affytechnologies.faire.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.AiJobExecutionProperties;
import com.affytechnologies.faire.dataaccess.dto.AgentRunResponseDto;
import com.affytechnologies.faire.dataaccess.dto.AgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.AiJobDto;
import com.affytechnologies.faire.dataaccess.dto.ChangeRequestMetadata;
import com.affytechnologies.faire.dataaccess.entity.AiJob;
import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.repository.AiJobRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.affytechnologies.faire.service.ai.AgentRunnerService;
import com.affytechnologies.faire.service.ai.AiJobLeaseService;
import com.affytechnologies.faire.service.ai.AiJobService;
import com.affytechnologies.faire.service.git.GitClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AiJobServiceTest {

  @Mock private AiJobRepository aiJobRepository;
  @Mock private AgentRunnerService agentRunnerService;
  @Mock private GitClient gitClient;
  @Mock private AiJobExecutionProperties executionProperties;
  @Mock private AiJobLeaseService aiJobLeaseService;
  @Mock private AiJobLeaseService.LeaseHeartbeat leaseHeartbeat;

  @InjectMocks private AiJobService aiJobService;

  @BeforeEach
  void setUpExecutionControl() {
    lenient().when(executionProperties.getWorkerId()).thenReturn("test-worker");
    lenient().when(executionProperties.getLeaseDuration()).thenReturn(Duration.ofMinutes(2));
    lenient().when(executionProperties.getExecutionTimeout()).thenReturn(Duration.ofMinutes(30));
    lenient()
        .when(aiJobLeaseService.startHeartbeat(any(), any(), any()))
        .thenReturn(leaseHeartbeat);
    lenient()
        .when(
            aiJobRepository.claimForExecution(
                any(), anyList(), eq(AiJobStatus.RUNNING), any(), any(), any(), any()))
        .thenReturn(1);
    lenient()
        .when(
            aiJobRepository.completeExecution(
                any(), eq(AiJobStatus.RUNNING), any(), any(), any(), any(), any(), any()))
        .thenReturn(1);
    lenient()
        .when(
            aiJobRepository.failExecution(
                any(),
                eq(AiJobStatus.RUNNING),
                eq(AiJobStatus.FAILED),
                any(),
                any(),
                any()))
        .thenReturn(1);
    lenient()
        .when(aiJobRepository.saveAndFlush(any(AiJob.class)))
        .thenAnswer(
            invocation -> {
              AiJob job = invocation.getArgument(0);
              if (job.getAiJobId() == null) {
                job.setAiJobId(UUID.randomUUID());
              }
              return job;
            });
  }

  @Test
  void runCreatesJobAndReturnsMergeRequestResult() throws Exception {
    when(gitClient.provider()).thenReturn(GitProvider.GITLAB);
    when(agentRunnerService.buildBranchName(any(), any()))
        .thenReturn("ai/job-fix-login-button-123456789a");
    when(agentRunnerService.runTask(any(), any(), any(), any(), any(), any(), any(Duration.class)))
        .thenReturn(
            new AgentRunResponseDto(
                "https://gitlab.com/group/project/-/merge_requests/42",
                "ai/job-fix-login-button-123456789a",
                "main"));
    AgentTaskRequestDto request =
        new AgentTaskRequestDto(
            "slack",
            "C123",
            "T456",
            "alex",
            "web",
            "https://gitlab.com/affytechnologies/affy-technologies-web.git",
            "123",
            null,
            "Fix the login button alignment on mobile",
            List.of("The button overlaps the keyboard.", "Keep it visible above the fold."));

    AiJobDto response = aiJobService.run(request);

    assertThat(response.status()).isEqualTo(AiJobStatus.MR_CREATED);
    assertThat(response.branchName()).isEqualTo("ai/job-fix-login-button-123456789a");
    assertThat(response.targetBranch()).isEqualTo("main");
    assertThat(response.changeRequestUrl())
        .isEqualTo("https://gitlab.com/group/project/-/merge_requests/42");

    ArgumentCaptor<ChangeRequestMetadata> metadataCaptor =
        ArgumentCaptor.forClass(ChangeRequestMetadata.class);
    verify(agentRunnerService)
        .runTask(
            any(),
            eq("https://gitlab.com/affytechnologies/affy-technologies-web.git"),
            eq("123"),
            eq("ai/job-fix-login-button-123456789a"),
            eq(null),
            metadataCaptor.capture(),
            any(Duration.class));

    ChangeRequestMetadata metadata = metadataCaptor.getValue();
    assertThat(metadata.title()).isEqualTo("fAIre: Fix the login button alignment on mobile");
    assertThat(metadata.description())
        .contains("Generated by fAIre. Review manually before merge.")
        .contains("## Task")
        .contains("Fix the login button alignment on mobile")
        .contains("## Chat context")
        .contains("The button overlaps the keyboard.")
        .contains("- Repository: web")
        .contains("- Requested by: alex")
        .contains("- Source: slack")
        .contains("- Source thread: slack channel C123 thread T456")
        .contains("- Branch: ai/job-fix-login-button-123456789a");
  }

  @Test
  void extractsTargetBranchDirectiveFromTask() throws Exception {
    when(gitClient.provider()).thenReturn(GitProvider.GITLAB);
    when(agentRunnerService.buildBranchName(any(), any()))
        .thenReturn("ai/job-update-readme-123456789a");
    when(agentRunnerService.runTask(any(), any(), any(), any(), any(), any(), any(Duration.class)))
        .thenReturn(
            new AgentRunResponseDto(
                "https://gitlab.com/group/project/-/merge_requests/43",
                "ai/job-update-readme-123456789a",
                "develop"));
    AgentTaskRequestDto request =
        new AgentTaskRequestDto(
            "slack",
            "C123",
            "T456",
            "alex",
            "web",
            "https://gitlab.com/affytechnologies/affy-technologies-web.git",
            "123",
            null,
            "Add a sentence to README.md saying Slack bot smoke test. Create the MR against develop",
            List.of());

    AiJobDto response = aiJobService.run(request);

    assertThat(response.targetBranch()).isEqualTo("develop");
    verify(agentRunnerService)
        .runTask(
            any(),
            eq("https://gitlab.com/affytechnologies/affy-technologies-web.git"),
            eq("123"),
            eq("ai/job-update-readme-123456789a"),
            eq("develop"),
            any(ChangeRequestMetadata.class),
            any(Duration.class));
  }

  @Test
  void githubJobCreatesPullRequestStatus() throws Exception {
    when(gitClient.provider()).thenReturn(GitProvider.GITHUB);
    when(agentRunnerService.buildBranchName(any(), any()))
        .thenReturn("ai/job-update-readme-123456789a");
    when(agentRunnerService.runTask(any(), any(), any(), any(), any(), any(), any(Duration.class)))
        .thenReturn(
            new AgentRunResponseDto(
                "https://github.com/acme/web/pull/7",
                "ai/job-update-readme-123456789a",
                "main"));
    AiJobDto response =
        aiJobService.run(
            new AgentTaskRequestDto(
                "slack",
                "C123",
                "T456",
                "alex",
                "web",
                "https://github.com/acme/web.git",
                "acme/web",
                null,
                "Update README",
                List.of()));

    assertThat(response.gitProvider()).isEqualTo(GitProvider.GITHUB);
    assertThat(response.status()).isEqualTo(AiJobStatus.PR_CREATED);
    assertThat(response.changeRequestUrl()).isEqualTo("https://github.com/acme/web/pull/7");
  }

  @Test
  void storesPublicReferenceInsteadOfRawRunnerError() throws Exception {
    when(gitClient.provider()).thenReturn(GitProvider.GITHUB);
    when(agentRunnerService.buildBranchName(any(), any()))
        .thenReturn("ai/job-update-readme-123456789a");
    when(agentRunnerService.runTask(any(), any(), any(), any(), any(), any(), any(Duration.class)))
        .thenThrow(new IllegalStateException("GIT_TOKEN=do-not-publish-this"));

    AiJobDto response =
        aiJobService.run(
            new AgentTaskRequestDto(
                "slack",
                "C123",
                "T456",
                "alex",
                "web",
                "https://github.com/acme/web.git",
                "acme/web",
                null,
                "Update README",
                List.of()));

    ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
    verify(aiJobRepository)
        .failExecution(
            eq(response.aiJobId()),
            eq(AiJobStatus.RUNNING),
            eq(AiJobStatus.FAILED),
            any(),
            errorCaptor.capture(),
            any());
    assertThat(response.status()).isEqualTo(AiJobStatus.FAILED);
    assertThat(errorCaptor.getValue())
        .isEqualTo("Agent execution failed. Reference: " + response.aiJobId())
        .doesNotContain("GIT_TOKEN")
        .doesNotContain("do-not-publish-this");
  }

  @Test
  void returnsExistingJobForAnIdempotentRequestWithoutExecutingAgain() throws Exception {
    UUID jobId = UUID.randomUUID();
    AiJob existingJob =
        AiJob.builder()
            .aiJobId(jobId)
            .gitProvider(GitProvider.GITHUB)
            .status(AiJobStatus.PR_CREATED)
            .branchName("ai/job-existing")
            .targetBranch("main")
            .changeRequestUrl("https://github.com/acme/web/pull/7")
            .build();
    when(aiJobRepository.findByIdempotencyKey("slack:C123:1:U123"))
        .thenReturn(Optional.of(existingJob));

    AiJobDto response =
        aiJobService.run(
            new AgentTaskRequestDto(
                "slack",
                "C123",
                "T456",
                "alex",
                "web",
                "https://github.com/acme/web.git",
                "acme/web",
                null,
                "Update README",
                List.of(),
                "slack:C123:1:U123"));

    assertThat(response.aiJobId()).isEqualTo(jobId);
    assertThat(response.status()).isEqualTo(AiJobStatus.PR_CREATED);
    verify(aiJobRepository, never()).saveAndFlush(any());
    verify(agentRunnerService, never()).runTask(any(), any(), any());
  }

  @Test
  void doesNotExecuteWhenAnotherWorkerWinsTheAtomicClaim() throws Exception {
    when(gitClient.provider()).thenReturn(GitProvider.GITHUB);
    when(agentRunnerService.buildBranchName(any(), any())).thenReturn("ai/job-update-readme");
    when(
            aiJobRepository.claimForExecution(
                any(), anyList(), eq(AiJobStatus.RUNNING), any(), any(), any(), any()))
        .thenReturn(0);
    when(aiJobRepository.findById(any()))
        .thenAnswer(
            invocation ->
                Optional.of(
                    AiJob.builder()
                        .aiJobId(invocation.getArgument(0))
                        .gitProvider(GitProvider.GITHUB)
                        .status(AiJobStatus.RUNNING)
                        .branchName("ai/job-update-readme")
                        .build()));

    AiJobDto response =
        aiJobService.run(
            new AgentTaskRequestDto(
                "slack",
                "C123",
                "T456",
                "alex",
                "web",
                "https://github.com/acme/web.git",
                "acme/web",
                null,
                "Update README",
                List.of()));

    assertThat(response.status()).isEqualTo(AiJobStatus.RUNNING);
    verify(agentRunnerService, never())
        .runTask(any(), any(), any(), any(), any(), any(), any());
  }
}
