package com.affytechnologies.faire.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgentRunnerScriptTest {

  private static final String RUN_ID = "test-run";
  private static final Duration PROCESS_TIMEOUT = Duration.ofSeconds(10);

  @TempDir Path workspaceRoot;

  private Path repository;

  @BeforeEach
  void prepareRepository() throws Exception {
    repository = workspaceRoot.resolve(RUN_ID).resolve("repo");
    Files.createDirectories(repository);
    runCommand(repository, Map.of(), "git", "init", "-q");
    runCommand(repository, Map.of(), "git", "config", "user.name", "Test");
    runCommand(repository, Map.of(), "git", "config", "user.email", "test@example.com");
    Files.writeString(repository.resolve("README.md"), "Initial\n");
    runCommand(repository, Map.of(), "git", "add", "README.md");
    runCommand(repository, Map.of(), "git", "commit", "-q", "-m", "Initial");
    Path runWorkspace = workspaceRoot.resolve(RUN_ID);
    Files.writeString(
        runWorkspace.resolve("base-commit"),
        runCommand(repository, Map.of(), "git", "rev-parse", "HEAD").output().trim() + "\n");
    Files.writeString(
        runWorkspace.resolve("git-config.sha256"),
        runCommand(repository, Map.of(), "git", "hash-object", ".git/config").output().trim()
            + "\n");
    Files.writeString(runWorkspace.resolve("target-branch"), "main\n");
  }

  @Test
  void validatesOrdinaryTextChangesAndWritesFingerprint() throws Exception {
    Files.writeString(repository.resolve("README.md"), "Initial\nSafe change\n");

    ProcessResult result = runRunner("validate", Map.of());

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(workspaceRoot.resolve(RUN_ID).resolve("validated-changes.sha256"))
        .isRegularFile();
  }

  @Test
  void rejectsPotentialSecretWithoutPrintingIt() throws Exception {
    String fakeSecret = "ghp_" + "abcdefghijklmnopqrstuvwxyz123456";
    Files.writeString(repository.resolve("leak.txt"), "token=" + fakeSecret + "\n");

    ProcessResult result = runRunner("validate", Map.of());

    assertThat(result.exitCode()).isEqualTo(32);
    assertThat(result.output()).contains("potential secret").doesNotContain(fakeSecret);
  }

  @Test
  void rejectsGitConfigurationChanges() throws Exception {
    runCommand(repository, Map.of(), "git", "config", "filter.unsafe.clean", "malicious-command");
    Files.writeString(repository.resolve("README.md"), "Initial\nChanged\n");

    ProcessResult result = runRunner("validate", Map.of());

    assertThat(result.exitCode()).isEqualTo(30);
    assertThat(result.output()).contains("Git configuration change");
  }

  @Test
  void publishRejectsChangesMadeAfterValidation() throws Exception {
    Files.writeString(repository.resolve("README.md"), "Initial\nValidated change\n");
    assertThat(runRunner("validate", Map.of()).exitCode()).isZero();
    Files.writeString(repository.resolve("README.md"), "Initial\nTampered change\n");
    Files.writeString(workspaceRoot.resolve(RUN_ID).resolve("target-branch"), "main\n");

    ProcessResult result =
        runRunner(
            "publish",
            Map.of(
                "GIT_PROVIDER", "github",
                "GIT_TOKEN", "test-token",
                "GIT_USERNAME", "test-user",
                "GIT_BRANCH_NAME", "test-branch"));

    assertThat(result.exitCode()).isEqualTo(33);
    assertThat(result.output()).contains("changed after validation");
  }

  @Test
  void prepareRejectsRepositoryUrlWithEmbeddedCredentialsWithoutPrintingThem() throws Exception {
    String embeddedPassword = "do-not-print-this-password";

    ProcessResult result =
        runRunner(
            "prepare",
            Map.of(
                "GIT_PROVIDER", "github",
                "GIT_TOKEN", "test-token",
                "GIT_USERNAME", "test-user",
                "GIT_REPOSITORY_URL",
                    "https://user:" + embeddedPassword + "@example.com/repository.git",
                "GIT_BRANCH_NAME", "test-branch"));

    assertThat(result.exitCode()).isEqualTo(22);
    assertThat(result.output())
        .contains("embedded credentials are not allowed")
        .doesNotContain(embeddedPassword);
  }

  @Test
  void accessTokenModeDoesNotUseSharedCacheAndClearsTokenBeforeExecution() throws Exception {
    Path sharedCodexHome = workspaceRoot.resolve("shared-codex-home");
    Path marker = workspaceRoot.resolve("codex-exec-environment");
    Path fakeBin = createFakeCodex();
    Path sourceRepository = cloneSourceRepository();
    Files.createDirectories(sharedCodexHome);

    ProcessResult prepareResult =
        runRunner(
            "prepare",
            Map.of(
                "GIT_PROVIDER", "github",
                "GIT_TOKEN", "test-token",
                "GIT_USERNAME", "test-user",
                "GIT_REPOSITORY_URL", sourceRepository.toString(),
                "GIT_TARGET_BRANCH", currentBranch(sourceRepository),
                "GIT_BRANCH_NAME", "test-branch",
                "CODEX_ACCESS_TOKEN", "test-codex-access-token",
                "EXPECTED_CODEX_ACCESS_TOKEN", "test-codex-access-token",
                "PATH", fakeBin + ":" + System.getenv("PATH")));
    assertThat(prepareResult.exitCode()).as(prepareResult.output()).isZero();

    ProcessResult result =
        runRunner(
            "agent",
            Map.of(
                "CODEX_HOST_HOME", sharedCodexHome.toString(),
                "CODEX_TEST_MARKER", marker.toString(),
                "PATH", fakeBin + ":" + System.getenv("PATH")));

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(marker).hasContent("unset\n");
    assertThat(sharedCodexHome.resolve("auth.json")).doesNotExist();
    assertThat(workspaceRoot.resolve(RUN_ID).resolve("home/.codex")).doesNotExist();
  }

  @Test
  void apiKeyModeDoesNotUseSharedCacheAndClearsKeyBeforeExecution() throws Exception {
    Path sharedCodexHome = workspaceRoot.resolve("shared-codex-home");
    Path marker = workspaceRoot.resolve("codex-exec-environment");
    Path fakeBin = createFakeCodex();
    Path sourceRepository = cloneSourceRepository();
    Files.createDirectories(sharedCodexHome);

    ProcessResult prepareResult =
        runRunner(
            "prepare",
            Map.of(
                "GIT_PROVIDER", "github",
                "GIT_TOKEN", "test-token",
                "GIT_USERNAME", "test-user",
                "GIT_REPOSITORY_URL", sourceRepository.toString(),
                "GIT_TARGET_BRANCH", currentBranch(sourceRepository),
                "GIT_BRANCH_NAME", "test-branch",
                "OPENAI_API_KEY", "test-openai-api-key",
                "EXPECTED_OPENAI_API_KEY", "test-openai-api-key",
                "PATH", fakeBin + ":" + System.getenv("PATH")));
    assertThat(prepareResult.exitCode()).as(prepareResult.output()).isZero();

    ProcessResult result =
        runRunner(
            "agent",
            Map.of(
                "CODEX_HOST_HOME", sharedCodexHome.toString(),
                "CODEX_TEST_MARKER", marker.toString(),
                "PATH", fakeBin + ":" + System.getenv("PATH")));

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(marker).hasContent("unset\n");
    assertThat(sharedCodexHome.resolve("auth.json")).doesNotExist();
    assertThat(workspaceRoot.resolve(RUN_ID).resolve("home/.codex")).doesNotExist();
  }

  @Test
  void cacheModeIsTheDefaultAndPersistsRefreshedLogin() throws Exception {
    Path sharedCodexHome = workspaceRoot.resolve("shared-codex-home");
    Path marker = workspaceRoot.resolve("codex-exec-environment");
    Path fakeBin = createFakeCodex();
    Files.createDirectories(sharedCodexHome);
    Files.writeString(sharedCodexHome.resolve("auth.json"), "cached\n");

    ProcessResult result =
        runRunner(
            "agent",
            Map.of(
                "CODEX_HOST_HOME", sharedCodexHome.toString(),
                "CODEX_TEST_MARKER", marker.toString(),
                "PATH", fakeBin + ":" + System.getenv("PATH")));

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(marker).hasContent("unset\n");
    assertThat(sharedCodexHome.resolve("auth.json")).hasContent("refreshed\n");
    assertThat(workspaceRoot.resolve(RUN_ID).resolve("home/.codex")).doesNotExist();
  }

  @Test
  void accessTokenModeRejectsMountedSharedLoginCache() throws Exception {
    Path sharedCodexHome = workspaceRoot.resolve("shared-codex-home");
    Path runWorkspace = workspaceRoot.resolve(RUN_ID);
    Files.createDirectories(sharedCodexHome);
    Files.writeString(sharedCodexHome.resolve("auth.json"), "cached\n");
    Files.writeString(runWorkspace.resolve("agent-auth-mode"), "access-token\n");
    Files.createDirectories(runWorkspace.resolve("home/.codex"));
    Files.writeString(runWorkspace.resolve("home/.codex/auth.json"), "token-login\n");

    ProcessResult result =
        runRunner(
            "agent",
            Map.of("CODEX_HOST_HOME", sharedCodexHome.toString()));

    assertThat(result.exitCode()).as(result.output()).isEqualTo(28);
    assertThat(result.output())
        .contains("cannot run while the shared login cache is mounted")
        .doesNotContain("test-codex-access-token");
  }

  @Test
  void claudeAccessTokenModeSuppliesTheTokenToTheAgent() throws Exception {
    Path sharedClaudeHome = workspaceRoot.resolve("shared-claude-home");
    Path marker = workspaceRoot.resolve("claude-exec-environment");
    Path fakeBin = createFakeClaude();
    Path sourceRepository = cloneSourceRepository();
    Files.createDirectories(sharedClaudeHome);

    ProcessResult prepareResult =
        runRunner(
            "prepare",
            Map.of(
                "FAIRE_AI_AGENT", "claude",
                "GIT_PROVIDER", "github",
                "GIT_TOKEN", "test-token",
                "GIT_USERNAME", "test-user",
                "GIT_REPOSITORY_URL", sourceRepository.toString(),
                "GIT_TARGET_BRANCH", currentBranch(sourceRepository),
                "GIT_BRANCH_NAME", "test-branch",
                "FAIRE_CLAUDE_AUTH_MODE", "access-token",
                "PATH", fakeBin + ":" + System.getenv("PATH")));
    assertThat(prepareResult.exitCode()).as(prepareResult.output()).isZero();
    assertThat(workspaceRoot.resolve(RUN_ID).resolve("agent-auth-mode"))
        .hasContent("access-token\n");

    ProcessResult result =
        runRunner(
            "agent",
            Map.of(
                "FAIRE_AI_AGENT", "claude",
                "CLAUDE_CODE_OAUTH_TOKEN", "test-claude-oauth-token",
                "CLAUDE_HOST_HOME", sharedClaudeHome.toString(),
                "CLAUDE_TEST_MARKER", marker.toString(),
                "PATH", fakeBin + ":" + System.getenv("PATH")));

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(marker).hasContent("token=test-claude-oauth-token key=unset\n");
    assertThat(workspaceRoot.resolve(RUN_ID).resolve("home/.claude")).doesNotExist();
  }

  @Test
  void claudeAccessTokenModeRejectsAMountedSharedLoginCache() throws Exception {
    Path sharedClaudeHome = workspaceRoot.resolve("shared-claude-home");
    Path fakeBin = createFakeClaude();
    Files.createDirectories(sharedClaudeHome);
    Files.writeString(sharedClaudeHome.resolve(".credentials.json"), "cached\n");

    ProcessResult result =
        runRunner(
            "agent",
            Map.of(
                "FAIRE_AI_AGENT", "claude",
                "CLAUDE_CODE_OAUTH_TOKEN", "test-claude-oauth-token",
                "CLAUDE_HOST_HOME", sharedClaudeHome.toString(),
                "CLAUDE_TEST_MARKER", workspaceRoot.resolve("unused-marker").toString(),
                "PATH", fakeBin + ":" + System.getenv("PATH")));

    assertThat(result.exitCode()).as(result.output()).isEqualTo(28);
    assertThat(result.output())
        .contains("cannot run while a shared login cache is mounted")
        .doesNotContain("test-claude-oauth-token");
  }

  @Test
  void claudeAccessTokenModeRefusesAStrayAnthropicApiKeyWithoutPrintingIt() throws Exception {
    Path fakeBin = createFakeClaude();

    ProcessResult result =
        runRunner(
            "agent",
            Map.of(
                "FAIRE_AI_AGENT", "claude",
                "CLAUDE_CODE_OAUTH_TOKEN", "test-claude-oauth-token",
                "ANTHROPIC_API_KEY", "stray-anthropic-api-key",
                "CLAUDE_TEST_MARKER", workspaceRoot.resolve("unused-marker").toString(),
                "PATH", fakeBin + ":" + System.getenv("PATH")));

    assertThat(result.exitCode()).as(result.output()).isEqualTo(27);
    assertThat(result.output())
        .contains("ANTHROPIC_API_KEY")
        .doesNotContain("stray-anthropic-api-key", "test-claude-oauth-token");
  }

  @Test
  void claudeApiKeyModeSuppliesTheKeyToTheAgentAndDoesNotUseTheSharedCache() throws Exception {
    Path sharedClaudeHome = workspaceRoot.resolve("shared-claude-home");
    Path marker = workspaceRoot.resolve("claude-exec-environment");
    Path fakeBin = createFakeClaude();
    Path sourceRepository = cloneSourceRepository();
    Files.createDirectories(sharedClaudeHome);

    ProcessResult prepareResult =
        runRunner(
            "prepare",
            Map.of(
                "FAIRE_AI_AGENT", "claude",
                "GIT_PROVIDER", "github",
                "GIT_TOKEN", "test-token",
                "GIT_USERNAME", "test-user",
                "GIT_REPOSITORY_URL", sourceRepository.toString(),
                "GIT_TARGET_BRANCH", currentBranch(sourceRepository),
                "GIT_BRANCH_NAME", "test-branch",
                // Production forwards only the resolved mode here: the API key is never
                // exposed to the prepare phase.
                "FAIRE_CLAUDE_AUTH_MODE", "api-key",
                "PATH", fakeBin + ":" + System.getenv("PATH")));
    assertThat(prepareResult.exitCode()).as(prepareResult.output()).isZero();
    assertThat(workspaceRoot.resolve(RUN_ID).resolve("agent-auth-mode")).hasContent("api-key\n");

    ProcessResult result =
        runRunner(
            "agent",
            Map.of(
                "FAIRE_AI_AGENT", "claude",
                "ANTHROPIC_API_KEY", "test-anthropic-api-key",
                "CLAUDE_HOST_HOME", sharedClaudeHome.toString(),
                "CLAUDE_TEST_MARKER", marker.toString(),
                "PATH", fakeBin + ":" + System.getenv("PATH")));

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(marker).hasContent("token=unset key=test-anthropic-api-key\n");
    assertThat(sharedClaudeHome.resolve(".credentials.json")).doesNotExist();
    assertThat(workspaceRoot.resolve(RUN_ID).resolve("home/.claude")).doesNotExist();
  }

  @Test
  void claudeAccessTokenModeRequiresTheTokenToBePresent() throws Exception {
    Path fakeBin = createFakeClaude();

    ProcessResult result =
        runRunner(
            "agent",
            Map.of(
                "FAIRE_AI_AGENT", "claude",
                "CLAUDE_TEST_MARKER", workspaceRoot.resolve("unused-marker").toString(),
                "PATH", fakeBin + ":" + System.getenv("PATH")));

    assertThat(result.exitCode()).as(result.output()).isEqualTo(26);
    assertThat(result.output()).contains("Prepared Claude credential is missing");
  }

  @Test
  void agentPhaseRejectsAnUnknownAiAgent() throws Exception {
    ProcessResult result = runRunner("agent", Map.of("FAIRE_AI_AGENT", "gemini"));

    assertThat(result.exitCode()).as(result.output()).isEqualTo(22);
    assertThat(result.output()).contains("FAIRE_AI_AGENT must be codex or claude");
  }

  private Path cloneSourceRepository() throws Exception {
    Path sourceRepository = workspaceRoot.resolve("source-repository");
    runCommand(
        workspaceRoot,
        Map.of(),
        "git",
        "clone",
        "-q",
        repository.toString(),
        sourceRepository.toString());
    return sourceRepository;
  }

  private String currentBranch(Path gitRepository) throws Exception {
    return runCommand(gitRepository, Map.of(), "git", "branch", "--show-current").output().trim();
  }

  private Path createFakeCodex() throws IOException {
    Path fakeBin = workspaceRoot.resolve("fake-bin");
    Files.createDirectories(fakeBin);
    Path fakeCodex = fakeBin.resolve("codex");
    Files.writeString(
        fakeCodex,
        """
        #!/bin/bash
        set -eu
        if [ "${1:-}" = "login" ] && \
          { [ "${2:-}" = "--with-access-token" ] || [ "${2:-}" = "--with-api-key" ]; }; then
          supplied_token=""
          IFS= read -r supplied_token || [ -n "${supplied_token}" ]
          if [ "${2:-}" = "--with-access-token" ]; then
            [ "${supplied_token}" = "${EXPECTED_CODEX_ACCESS_TOKEN}" ] || exit 80
          else
            [ "${supplied_token}" = "${EXPECTED_OPENAI_API_KEY}" ] || exit 80
          fi
          [ -z "${GIT_TOKEN:-}" ] || exit 83
          [ -z "${GIT_USERNAME:-}" ] || exit 83
          [ -z "${CODEX_ACCESS_TOKEN:-}" ] || exit 83
          [ -z "${OPENAI_API_KEY:-}" ] || exit 83
          mkdir -p "${CODEX_HOME}"
          printf 'token-login\n' > "${CODEX_HOME}/auth.json"
          exit 0
        fi
        if [[ " $* " == *" login status "* ]]; then
          [ -f "${CODEX_HOME}/auth.json" ] || exit 82
          printf 'Logged in using ChatGPT\n'
          exit 0
        fi
        [ -z "${CODEX_ACCESS_TOKEN:-}" ] || exit 81
        [ -z "${OPENAI_API_KEY:-}" ] || exit 81
        [ -f "${CODEX_HOME}/auth.json" ] || exit 82
        printf '%s\n' "${CODEX_ACCESS_TOKEN:-unset}" > "${CODEX_TEST_MARKER}"
        printf 'refreshed\n' > "${CODEX_HOME}/auth.json"
        """);
    assertThat(fakeCodex.toFile().setExecutable(true)).isTrue();
    return fakeBin;
  }

  private Path createFakeClaude() throws IOException {
    Path fakeBin = workspaceRoot.resolve("fake-bin");
    Files.createDirectories(fakeBin);
    Path fakeClaude = fakeBin.resolve("claude");
    Files.writeString(
        fakeClaude,
        """
        #!/bin/bash
        set -eu
        [ -z "${GIT_TOKEN:-}" ] || exit 83
        [ -z "${GIT_USERNAME:-}" ] || exit 83
        [ -z "${GITLAB_TOKEN:-}" ] || exit 83
        [ -z "${GITHUB_TOKEN:-}" ] || exit 83
        [ -z "${CODEX_ACCESS_TOKEN:-}" ] || exit 83
        [ -z "${OPENAI_API_KEY:-}" ] || exit 83
        [ -n "${CLAUDE_CONFIG_DIR:-}" ] || exit 84
        case " $* " in
          *" --safe-mode "*) ;;
          *) exit 85 ;;
        esac
        case " $* " in
          *" --permission-mode acceptEdits "*) ;;
          *) exit 86 ;;
        esac
        printf 'token=%s key=%s\\n' \\
          "${CLAUDE_CODE_OAUTH_TOKEN:-unset}" "${ANTHROPIC_API_KEY:-unset}" \\
          > "${CLAUDE_TEST_MARKER}"
        exit 0
        """);
    assertThat(fakeClaude.toFile().setExecutable(true)).isTrue();
    return fakeBin;
  }

  private ProcessResult runRunner(String phase, Map<String, String> additionalEnvironment)
      throws Exception {
    Map<String, String> environment =
        new java.util.HashMap<>(
            Map.of(
                "GIT_RUN_ID", RUN_ID,
                "AGENT_WORKSPACE_ROOT", workspaceRoot.toString(),
                "FAIRE_AI_AGENT", "codex"));
    environment.putAll(additionalEnvironment);
    List<String> command =
        new ArrayList<>(
            List.of(
                "bash", Path.of("scripts/run-agent.sh").toAbsolutePath().toString(), phase));
    if ("agent".equals(phase)) {
      command.add("Test task");
    }
    return runCommand(
        Path.of("").toAbsolutePath(), environment, command.toArray(String[]::new));
  }

  private ProcessResult runCommand(
      Path workingDirectory, Map<String, String> environment, String... command)
      throws Exception {
    ProcessBuilder builder = new ProcessBuilder(new ArrayList<>(List.of(command)));
    builder.directory(workingDirectory.toFile());
    builder.environment().remove("CODEX_ACCESS_TOKEN");
    builder.environment().remove("OPENAI_API_KEY");
    builder.environment().remove("ANTHROPIC_API_KEY");
    builder.environment().remove("CLAUDE_CODE_OAUTH_TOKEN");
    builder.environment().putAll(environment);
    builder.redirectErrorStream(true);
    Process process = builder.start();
    boolean completed = process.waitFor(PROCESS_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    if (!completed) {
      process.destroyForcibly();
      throw new IOException("Command timed out: " + command[0]);
    }
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    ProcessResult result = new ProcessResult(process.exitValue(), output);
    if (!"bash".equals(command[0]) && result.exitCode() != 0) {
      throw new IOException("Command failed: " + String.join(" ", command) + "\n" + output);
    }
    return result;
  }

  private record ProcessResult(int exitCode, String output) {}
}
