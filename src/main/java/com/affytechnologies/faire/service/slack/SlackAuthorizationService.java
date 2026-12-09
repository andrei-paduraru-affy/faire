package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.config.properties.SlackProperties;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SlackAuthorizationService {

  private final SlackProperties properties;

  public boolean isAuthorized(String userId, String channelId) {
    return (isBlank(properties.getAllowedUserIds())
            || contains(properties.getAllowedUserIds(), userId))
        && (isBlank(properties.getAllowedChannelIds())
            || contains(properties.getAllowedChannelIds(), channelId));
  }

  private boolean contains(String configuredIds, String candidate) {
    if (isBlank(configuredIds) || isBlank(candidate)) {
      return false;
    }
    String normalizedCandidate = candidate.trim();
    return Arrays.stream(configuredIds.split(","))
        .map(String::trim)
        .filter(value -> !value.isEmpty())
        .anyMatch(normalizedCandidate::equals);
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
