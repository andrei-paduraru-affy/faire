package com.affytechnologies.faire.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.affytechnologies.faire.config.properties.AgentRunnerProperties;
import com.affytechnologies.faire.config.properties.AiJobExecutionProperties;
import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import com.affytechnologies.faire.config.properties.GitProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.dto.ChangeRequestMetadata;
import com.affytechnologies.faire.dataaccess.dto.GitCredentials;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.service.external.ExternalProcessService;
import com.affytechnologies.faire.service.git.GitClient;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgentRunnerServiceTest {

  @Test
  void extractsResolvedTargetBranchFromRunnerOutput() {
    AgentRunnerProperties properties = codexProperties();
    properties.setBranchPrefix("ai/job-");

    AgentRunnerService service = service(properties);

    String output = "some log line\nTARGET_BRANCH=develop\nmore log";

    assertThat(service.extractTargetBranch(output)).isEqualTo("develop");
  }

  @Test
  void buildsMeaningfulBranchNameFromTask() {
    AgentRunnerProperties properties = codexProperties();
    properties.setBranchPrefix("ai/job-");

    AgentRunnerService service = service(properties);

    assertThat(
            service.buildBranchName(
                "Add a sentence to README.md saying Slack bot smoke test",
                "12345678-abcd-efgh-ijkl-987654321000"))
        .startsWith("ai/job-add-a-sentence-to-readme-md-saying-slack-bot-smoke-test-12345678")
        .hasSizeLessThanOrEqualTo(100);
  }

  @Test
  void credentialedRunnerPhasesForwardGitCredentials() {
    AgentRunnerProperties properties = codexProperties();
    AgentRunnerService service = service(properties);

    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.PREPARE, null, "faire-runner-123-prepare"))
        .containsSubsequence("run", "-T", "--rm", "--name", "faire-runner-123-prepare")
        .contains("GIT_PROVIDER", "GIT_TOKEN", "GIT_REPOSITORY_URL")
        .containsSubsequence("/scripts/run-agent.sh", "prepare")
        .doesNotContain("GITLAB_PROJECT_ID", "CODEX_MODEL", "GIT_TOKEN=");
  }

  @Test
  void codexRunnerPhaseClearsCredentialsAndPassesConfiguredModel() {
    AgentRunnerProperties properties = codexProperties();
    properties.setCodexModel("gpt-5.6-sol");
    AgentRunnerService service = service(properties);

    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.AGENT,
                "Update README.md",
                "faire-runner-123-agent"))
        .containsSubsequence("-e", "CODEX_MODEL")
        .contains(
            "GIT_TOKEN=",
            "GIT_USERNAME=",
            "GITLAB_TOKEN=",
            "GITHUB_TOKEN=",
            "CODEX_ACCESS_TOKEN=")
        .containsSubsequence("/scripts/run-agent.sh", "agent", "Update README.md")
        .doesNotContain("/root/.codex", "CODEX_ACCESS_TOKEN")
        .doesNotContain("GIT_TOKEN", "GIT_USERNAME");
  }

  @Test
  void codexAccessTokenModeAuthenticatesDuringPrepareAndHidesTheSharedCache() {
    AgentRunnerProperties properties = codexProperties();
    properties.setCodexAuthMode("access-token");
    properties.setCodexAccessToken("codex-access-token");
    properties.setOpenAiApiKey("indexing-api-key");
    AgentRunnerService service = service(properties);

    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.PREPARE, null, "faire-runner-123-prepare"))
        .containsSubsequence("--volume", "/root/.codex")
        .containsSubsequence("-e", "CODEX_ACCESS_TOKEN")
        .contains("OPENAI_API_KEY=")
        .doesNotContain("CODEX_ACCESS_TOKEN=", "codex-access-token");
    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.AGENT,
                "Update README.md",
                "faire-runner-123-agent"))
        .containsSubsequence("--volume", "/root/.codex")
        .contains(
            "GIT_TOKEN=", "GIT_USERNAME=", "CODEX_ACCESS_TOKEN=", "OPENAI_API_KEY=")
        .doesNotContain("CODEX_ACCESS_TOKEN", "codex-access-token");
  }

  @Test
  void openAiApiKeyModeAuthenticatesDuringPrepareAndHidesTheSharedCache() {
    AgentRunnerProperties properties = codexProperties();
    properties.setCodexAuthMode("api-key");
    properties.setOpenAiApiKey("openai-api-key");
    properties.setCodexAccessToken("unused-codex-access-token");
    AgentRunnerService service = service(properties);

    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.PREPARE, null, "faire-runner-123-prepare"))
        .containsSubsequence("--volume", "/root/.codex")
        .containsSubsequence("-e", "OPENAI_API_KEY")
        .contains("CODEX_ACCESS_TOKEN=")
        .doesNotContain("OPENAI_API_KEY=", "openai-api-key");
    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.AGENT,
                "Update README.md",
                "faire-runner-123-agent"))
        .containsSubsequence("--volume", "/root/.codex")
        .contains(
            "GIT_TOKEN=", "GIT_USERNAME=", "CODEX_ACCESS_TOKEN=", "OPENAI_API_KEY=")
        .doesNotContain("OPENAI_API_KEY", "openai-api-key");
  }

  @Test
  void cacheModeDoesNotForwardCredentialsUsedByOtherApplicationFeatures() {
    AgentRunnerProperties properties = codexProperties();
    properties.setCodexAccessToken("codex-access-token");
    properties.setOpenAiApiKey("openai-api-key");
    AgentRunnerService service = service(properties);

    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.PREPARE, null, "faire-runner-123-prepare"))
        .contains("CODEX_ACCESS_TOKEN=", "OPENAI_API_KEY=")
        .doesNotContain("CODEX_ACCESS_TOKEN", "OPENAI_API_KEY", "/root/.codex");
  }

  @Test
  void validationRunnerPhaseReceivesNoCredentials() {
    AgentRunnerProperties properties = codexProperties();
    AgentRunnerService service = service(properties);

    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.VALIDATE, null, "faire-runner-123-validate"))
        .contains("GIT_TOKEN=", "GIT_USERNAME=", "OPENAI_API_KEY=", "SLACK_BOT_TOKEN=")
        .contains("CODEX_ACCESS_TOKEN=")
        .containsSubsequence("/scripts/run-agent.sh", "validate")
        .doesNotContain("GIT_TOKEN", "GIT_USERNAME");
  }

  @Test
  void buildsStableRunnerContainerNameFromRunId() {
    AgentRunnerProperties properties = codexProperties();
    AgentRunnerService service = service(properties);

    assertThat(service.runnerContainerName("17084c34-868b-448f-8cd2-321385f9d6d2"))
        .isEqualTo("faire-runner-17084c34-868b-448f-8cd2-321385f9d6d2");
    assertThat(
            service.runnerContainerName(
                "17084c34-868b-448f-8cd2-321385f9d6d2",
                AgentRunnerService.RunnerPhase.PUBLISH))
        .isEqualTo("faire-runner-17084c34-868b-448f-8cd2-321385f9d6d2-publish");
  }

  @Test
  void rejectsPlaceholderRepositoryIdBeforeStartingRunner() {
    AgentRunnerProperties properties = codexProperties();
    properties.setBranchPrefix("ai/job-");

    AgentRunnerService service = service(properties);

    assertThatThrownBy(
            () ->
                service.runTask(
                    "Update README.md",
                    "https://gitlab.com/group/project.git",
                    "YOUR_GITLAB_PROJECT_ID"))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("placeholder value");
  }

  @Test
  void stopsRunnerProcessWhenExecutionDeadlineExpires() throws Exception {
    AgentRunnerService service = service(codexProperties());
    Process process = new ProcessBuilder("bash", "-c", "sleep 5").start();

    assertThatThrownBy(
            () -> service.awaitRunnerProcess(process, Instant.now().plusMillis(50)))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("execution deadline");
    assertThat(process.isAlive()).isFalse();
  }

  @Test
  void extractsOnlyTrustedDiagnosticsForTheFailedRunnerPhase() {
    AgentRunnerService service = service(codexProperties());
    String output =
        """
        untrusted raw process output
        [2026-08-15T02:29:52Z] [run-agent:codex] Codex execution finished
        [2026-08-15T02:29:52Z] [run-agent:validate] Validation rejected malformed diff
        token-looking untrusted output github_pat_abcdefghijklmnopqrstuvwxyz
        """;

    assertThat(service.trustedRunnerDiagnostics(AgentRunnerService.RunnerPhase.VALIDATE, output))
        .isEqualTo("Validation rejected malformed diff")
        .doesNotContain("github_pat_", "Codex execution finished");
  }

  @Test
  void claudeAccessTokenModeSuppliesTheTokenToTheAgentPhaseOnly() {
    AgentRunnerProperties properties = claudeProperties();
    properties.setClaudeAccessToken("claude-oauth-token");
    properties.setAnthropicApiKey("indexing-anthropic-key");
    AgentRunnerService service = service(properties);

    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.PREPARE, null, "faire-runner-123-prepare"))
        .containsSubsequence("-e", "FAIRE_AI_AGENT")
        .containsSubsequence("--volume", "/root/.claude")
        .contains("CLAUDE_CODE_OAUTH_TOKEN=", "ANTHROPIC_API_KEY=", "CODEX_ACCESS_TOKEN=")
        .doesNotContain("CLAUDE_CODE_OAUTH_TOKEN", "claude-oauth-token", "/root/.codex");
    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.AGENT,
                "Update README.md",
                "faire-runner-123-agent"))
        .containsSubsequence("--volume", "/root/.claude")
        .containsSubsequence("-e", "CLAUDE_CODE_OAUTH_TOKEN")
        .contains("GIT_TOKEN=", "GIT_USERNAME=", "ANTHROPIC_API_KEY=", "OPENAI_API_KEY=")
        .containsSubsequence("/scripts/run-agent.sh", "agent", "Update README.md")
        .doesNotContain(
            "CLAUDE_CODE_OAUTH_TOKEN=", "claude-oauth-token", "indexing-anthropic-key");
  }

  @Test
  void claudeApiKeyModeSuppliesTheKeyToTheAgentPhaseOnlyAndHidesTheSharedCache() {
    AgentRunnerProperties properties = claudeProperties();
    properties.setClaudeAuthMode("api-key");
    properties.setAnthropicApiKey("anthropic-api-key");
    properties.setClaudeModel("claude-sonnet-5");
    AgentRunnerService service = service(properties);

    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.PREPARE, null, "faire-runner-123-prepare"))
        .containsSubsequence("--volume", "/root/.claude")
        .containsSubsequence("-e", "FAIRE_CLAUDE_AUTH_MODE")
        .contains("ANTHROPIC_API_KEY=")
        .doesNotContain("ANTHROPIC_API_KEY", "anthropic-api-key", "/root/.codex");
    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.AGENT,
                "Update README.md",
                "faire-runner-123-agent"))
        .containsSubsequence("--volume", "/root/.claude")
        .containsSubsequence("-e", "ANTHROPIC_API_KEY")
        .containsSubsequence("-e", "CLAUDE_MODEL")
        .contains(
            "GIT_TOKEN=",
            "GIT_USERNAME=",
            "CODEX_ACCESS_TOKEN=",
            "OPENAI_API_KEY=",
            "CLAUDE_CODE_OAUTH_TOKEN=")
        .doesNotContain("ANTHROPIC_API_KEY=", "anthropic-api-key", "GIT_TOKEN", "GIT_USERNAME");
  }

  @Test
  void claudeValidationPhaseStillBlanksTheAnthropicApiKey() {
    AgentRunnerProperties properties = claudeProperties();
    properties.setClaudeAuthMode("api-key");
    properties.setAnthropicApiKey("anthropic-api-key");
    AgentRunnerService service = service(properties);

    assertThat(
            service.runnerCommand(
                AgentRunnerService.RunnerPhase.VALIDATE, null, "faire-runner-123-validate"))
        .contains("ANTHROPIC_API_KEY=", "GIT_TOKEN=", "SLACK_BOT_TOKEN=")
        .containsSubsequence("/scripts/run-agent.sh", "validate")
        .doesNotContain("ANTHROPIC_API_KEY", "anthropic-api-key");
  }

  private AgentRunnerProperties codexProperties() {
    AgentRunnerProperties properties = new AgentRunnerProperties();
    properties.setAiAgent("codex");
    return properties;
  }

  private AgentRunnerProperties claudeProperties() {
    AgentRunnerProperties properties = new AgentRunnerProperties();
    properties.setAiAgent("claude");
    return properties;
  }

  private AgentRunnerService service(AgentRunnerProperties properties) {
    GitProperties gitProperties = new GitProperties();
    gitProperties.setProvider(GitProvider.GITLAB);
    gitProperties.getGitlab().setToken("token");
    GitClient gitClient =
        new GitClient() {
          @Override
          public GitProvider provider() {
            return GitProvider.GITLAB;
          }

          @Override
          public List<RepositoryConfig> resolveRepositories() {
            return List.of();
          }

          @Override
          public GitCredentials credentials() {
            return new GitCredentials("oauth2", "token");
          }

          @Override
          public String createChangeRequest(
              String repositoryId,
              String sourceBranch,
              String targetBranch,
              ChangeRequestMetadata metadata) {
            throw new UnsupportedOperationException();
          }
        };
    ExternalOperationProperties externalProperties = new ExternalOperationProperties();
    return new AgentRunnerService(
        properties,
        new AiJobExecutionProperties(),
        gitProperties,
        gitClient,
        new ExternalProcessService(externalProperties));
  }
}
