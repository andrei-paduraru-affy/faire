package com.affytechnologies.faire.config.properties;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "slack")
public class SlackProperties {

  private boolean enabled = true;
  private String mode;
  private String botToken;
  private String appToken;
  private String userToken;
  private String ownerUserId;
  private String botUserId;
  private String allowedUserIds;
  private String allowedChannelIds;
  private int contextMessageLimit = 20;
  private long pollingIntervalMs = 10_000;
  private long pollingInitialDelayMs = 5_000;
  private long pollingLookbackSeconds = 60;
  private int pollingSearchCount = 50;
  private String pollingChannelIds;
  private String pollingConversationTypes = "public_channel,private_channel";

  @PostConstruct
  void validate() {
    if (enabled && !isSocketMode() && !isPollingMode()) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "SLACK_MODE must be configured as either socket or polling when Slack is enabled.");
    }
  }

  public boolean isSocketMode() {
    return "socket".equalsIgnoreCase(mode);
  }

  public boolean isPollingMode() {
    return "polling".equalsIgnoreCase(mode);
  }
}
