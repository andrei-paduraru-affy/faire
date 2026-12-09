package com.affytechnologies.faire.config.properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.affytechnologies.faire.config.properties.AgentRunnerProperties;
import com.affytechnologies.faire.config.properties.AgentRunnerProperties.AiAgent;
import com.affytechnologies.faire.config.properties.AgentRunnerProperties.ClaudeAuthMode;
import com.affytechnologies.faire.config.properties.AgentRunnerProperties.CodexAuthMode;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import org.junit.jupiter.api.Test;

class AgentRunnerPropertiesTest {

  @Test
  void acceptsEachConfiguredCodexAuthenticationMode() {
    AgentRunnerProperties cacheProperties = codexProperties();
    cacheProperties.setOpenAiApiKey("indexing-api-key");
    AgentRunnerProperties accessTokenProperties = codexProperties();
    accessTokenProperties.setCodexAuthMode("access-token");
    accessTokenProperties.setCodexAccessToken("codex-access-token");
    accessTokenProperties.setOpenAiApiKey("indexing-api-key");
    AgentRunnerProperties apiKeyProperties = codexProperties();
    apiKeyProperties.setCodexAuthMode("api-key");
    apiKeyProperties.setOpenAiApiKey("openai-api-key");

    assertThatCode(cacheProperties::validate).doesNotThrowAnyException();
    assertThatCode(accessTokenProperties::validate).doesNotThrowAnyException();
    assertThatCode(apiKeyProperties::validate).doesNotThrowAnyException();
  }

  @Test
  void defaultsToCacheModeWhenNoModeIsConfigured() {
    AgentRunnerProperties properties = codexProperties();
    properties.setOpenAiApiKey("openai-api-key");

    assertThatCode(properties::validate).doesNotThrowAnyException();
    assertThat(properties.resolvedCodexAuthMode()).isEqualTo(CodexAuthMode.CACHE);
  }

  @Test
  void rejectsMissingCredentialForSelectedMode() {
    AgentRunnerProperties properties = codexProperties();
    properties.setCodexAuthMode("access-token");

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("CODEX_ACCESS_TOKEN must be configured");
  }

  @Test
  void rejectsUnknownMode() {
    AgentRunnerProperties properties = codexProperties();
    properties.setCodexAuthMode("unknown");

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("must be cache, access-token, or api-key");
  }

  @Test
  void requiresAnExplicitlyConfiguredAiAgent() {
    AgentRunnerProperties properties = new AgentRunnerProperties();

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FAIRE_AI_AGENT must be configured as either codex or claude");
  }

  @Test
  void rejectsUnknownAiAgent() {
    AgentRunnerProperties properties = new AgentRunnerProperties();
    properties.setAiAgent("gemini");

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FAIRE_AI_AGENT must be configured as either codex or claude");
  }

  @Test
  void acceptsEachConfiguredClaudeAuthenticationMode() {
    AgentRunnerProperties accessTokenProperties = claudeProperties();
    accessTokenProperties.setClaudeAccessToken("claude-oauth-token");
    AgentRunnerProperties apiKeyProperties = claudeProperties();
    apiKeyProperties.setClaudeAuthMode("api-key");
    apiKeyProperties.setAnthropicApiKey("anthropic-api-key");

    assertThatCode(accessTokenProperties::validate).doesNotThrowAnyException();
    assertThatCode(apiKeyProperties::validate).doesNotThrowAnyException();
    assertThat(accessTokenProperties.resolvedClaudeAuthMode())
        .isEqualTo(ClaudeAuthMode.ACCESS_TOKEN);
    assertThat(accessTokenProperties.resolvedAiAgent()).isEqualTo(AiAgent.CLAUDE);
  }

  @Test
  void defaultsToAccessTokenModeForClaude() {
    AgentRunnerProperties properties = claudeProperties();

    assertThat(properties.resolvedClaudeAuthMode()).isEqualTo(ClaudeAuthMode.ACCESS_TOKEN);
    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("CLAUDE_CODE_OAUTH_TOKEN must be configured");
  }

  @Test
  void rejectsMissingAnthropicApiKeyForClaudeApiKeyMode() {
    AgentRunnerProperties properties = claudeProperties();
    properties.setClaudeAuthMode("api-key");

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("ANTHROPIC_API_KEY must be configured");
  }

  @Test
  void rejectsCacheModeForClaude() {
    AgentRunnerProperties properties = claudeProperties();
    properties.setClaudeAuthMode("cache");

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FAIRE_CLAUDE_AUTH_MODE must be access-token or api-key");
  }

  @Test
  void ignoresCodexCredentialsWhenClaudeIsSelected() {
    AgentRunnerProperties properties = claudeProperties();
    properties.setClaudeAccessToken("claude-oauth-token");
    properties.setCodexAuthMode("access-token");

    assertThatCode(properties::validate).doesNotThrowAnyException();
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
}
