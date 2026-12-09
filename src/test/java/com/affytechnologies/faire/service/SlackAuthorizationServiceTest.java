package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.config.properties.SlackProperties;
import com.affytechnologies.faire.service.slack.SlackAuthorizationService;
import org.junit.jupiter.api.Test;

class SlackAuthorizationServiceTest {

  @Test
  void requiresBothAuthorizedUserAndChannel() {
    SlackProperties properties = new SlackProperties();
    properties.setAllowedUserIds(" U123, U456 ");
    properties.setAllowedChannelIds(" C123, C456 ");
    SlackAuthorizationService service = new SlackAuthorizationService(properties);

    assertThat(service.isAuthorized("U123", "C456")).isTrue();
    assertThat(service.isAuthorized("U999", "C456")).isFalse();
    assertThat(service.isAuthorized("U123", "C999")).isFalse();
    assertThat(service.isAuthorized(null, "C456")).isFalse();
  }

  @Test
  void missingAllowlistsPermitEveryUserAndChannel() {
    SlackAuthorizationService service =
        new SlackAuthorizationService(new SlackProperties());

    assertThat(service.isAuthorized("U123", "C123")).isTrue();
    assertThat(service.isAuthorized("U999", "C999")).isTrue();
  }

  @Test
  void missingChannelAllowlistPermitsEveryChannelForAuthorizedUsers() {
    SlackProperties properties = new SlackProperties();
    properties.setAllowedUserIds("U123");
    SlackAuthorizationService service = new SlackAuthorizationService(properties);

    assertThat(service.isAuthorized("U123", "C123")).isTrue();
    assertThat(service.isAuthorized("U123", "C999")).isTrue();
    assertThat(service.isAuthorized("U999", "C123")).isFalse();
  }
}
