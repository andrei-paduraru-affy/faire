package com.affytechnologies.faire.config.properties;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "faire.agent.runner")
public class AgentRunnerProperties {

  private Path workspaceRoot = Path.of("workspaces");
  private Path scriptsRoot = Path.of("scripts");
  private String branchPrefix = "ai/job-";
  private String gitUserName = "fAIre Agent";
  private String gitUserEmail = "agent@faiare.dev";
  private String aiAgent;
  private String codexModel;
  private String codexAuthMode = "cache";
  private String codexAccessToken;
  private String openAiApiKey;
  private String claudeModel;
  private String claudeAuthMode = "access-token";
  private String claudeAccessToken;
  private String anthropicApiKey;

  @PostConstruct
  void validate() {
    switch (resolvedAiAgent()) {
      case CODEX -> validateCodex();
      case CLAUDE -> validateClaude();
    }
  }

  private void validateCodex() {
    switch (resolvedCodexAuthMode()) {
      case CACHE -> {
        // Explicit credentials may still be configured for unrelated application features.
      }
      case ACCESS_TOKEN ->
          requireConfigured(
              codexAccessToken,
              "CODEX_ACCESS_TOKEN",
              "FAIRE_CODEX_AUTH_MODE",
              resolvedCodexAuthMode().value);
      case API_KEY ->
          requireConfigured(
              openAiApiKey, "OPENAI_API_KEY", "FAIRE_CODEX_AUTH_MODE", resolvedCodexAuthMode().value);
    }
  }

  private void validateClaude() {
    switch (resolvedClaudeAuthMode()) {
      case ACCESS_TOKEN ->
          requireConfigured(
              claudeAccessToken,
              "CLAUDE_CODE_OAUTH_TOKEN",
              "FAIRE_CLAUDE_AUTH_MODE",
              resolvedClaudeAuthMode().value);
      case API_KEY ->
          requireConfigured(
              anthropicApiKey,
              "ANTHROPIC_API_KEY",
              "FAIRE_CLAUDE_AUTH_MODE",
              resolvedClaudeAuthMode().value);
    }
  }

  public AiAgent resolvedAiAgent() {
    if (isBlank(aiAgent)) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "FAIRE_AI_AGENT must be configured as either codex or claude.");
    }
    return Arrays.stream(AiAgent.values())
        .filter(agent -> agent.value.equals(aiAgent.trim().toLowerCase(Locale.ROOT)))
        .findFirst()
        .orElseThrow(
            () ->
                new BusinessException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "FAIRE_AI_AGENT must be configured as either codex or claude."));
  }

  public CodexAuthMode resolvedCodexAuthMode() {
    String configuredMode = isBlank(codexAuthMode) ? CodexAuthMode.CACHE.value : codexAuthMode;
    return Arrays.stream(CodexAuthMode.values())
        .filter(mode -> mode.value.equals(configuredMode.trim().toLowerCase(Locale.ROOT)))
        .findFirst()
        .orElseThrow(
            () ->
                new BusinessException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "FAIRE_CODEX_AUTH_MODE must be cache, access-token, or api-key."));
  }

  public ClaudeAuthMode resolvedClaudeAuthMode() {
    String configuredMode =
        isBlank(claudeAuthMode) ? ClaudeAuthMode.ACCESS_TOKEN.value : claudeAuthMode;
    return Arrays.stream(ClaudeAuthMode.values())
        .filter(mode -> mode.value.equals(configuredMode.trim().toLowerCase(Locale.ROOT)))
        .findFirst()
        .orElseThrow(
            () ->
                new BusinessException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "FAIRE_CLAUDE_AUTH_MODE must be access-token or api-key."));
  }

  private void requireConfigured(
      String value, String name, String modeVariable, String modeValue) {
    if (isBlank(value)) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          name + " must be configured when " + modeVariable + "=" + modeValue);
    }
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  public enum AiAgent {
    CODEX("codex"),
    CLAUDE("claude");

    private final String value;

    AiAgent(String value) {
      this.value = value;
    }

    public String value() {
      return value;
    }
  }

  public enum CodexAuthMode {
    CACHE("cache"),
    ACCESS_TOKEN("access-token"),
    API_KEY("api-key");

    private final String value;

    CodexAuthMode(String value) {
      this.value = value;
    }

    public String value() {
      return value;
    }
  }

  public enum ClaudeAuthMode {
    ACCESS_TOKEN("access-token"),
    API_KEY("api-key");

    private final String value;

    ClaudeAuthMode(String value) {
      this.value = value;
    }

    public String value() {
      return value;
    }
  }
}
