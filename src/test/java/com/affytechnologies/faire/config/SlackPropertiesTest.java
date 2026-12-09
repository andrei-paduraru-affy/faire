package com.affytechnologies.faire.config.properties;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.affytechnologies.faire.config.properties.SlackProperties;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import org.junit.jupiter.api.Test;

class SlackPropertiesTest {

  @Test
  void rejectsMissingModeWhenSlackIsEnabled() {
    SlackProperties properties = new SlackProperties();

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("SLACK_MODE");
  }

  @Test
  void rejectsInvalidModeWhenSlackIsEnabled() {
    SlackProperties properties = new SlackProperties();
    properties.setMode("events-api");

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("socket or polling");
  }

  @Test
  void acceptsSupportedModes() {
    SlackProperties socketProperties = authorizedProperties("socket");
    SlackProperties pollingProperties = authorizedProperties("polling");

    assertThatCode(socketProperties::validate).doesNotThrowAnyException();
    assertThatCode(pollingProperties::validate).doesNotThrowAnyException();
  }

  @Test
  void allowsMissingModeWhenSlackIsDisabled() {
    SlackProperties properties = new SlackProperties();
    properties.setEnabled(false);

    assertThatCode(properties::validate).doesNotThrowAnyException();
  }

  @Test
  void acceptsMissingSlackAllowlists() {
    SlackProperties properties = new SlackProperties();
    properties.setMode("socket");

    assertThatCode(properties::validate).doesNotThrowAnyException();
  }

  private SlackProperties authorizedProperties(String mode) {
    SlackProperties properties = new SlackProperties();
    properties.setMode(mode);
    return properties;
  }
}
