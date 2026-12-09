package com.affytechnologies.faire.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

class RestClientConfigurationTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration.class));

  @Test
  void providesRestClientBuilder() {
    contextRunner.run(context -> assertThat(context).hasSingleBean(RestClient.Builder.class));
  }

  @Test
  void configuresExternalOperationTimeouts() {
    contextRunner
        .withBean(ExternalOperationProperties.class)
        .withUserConfiguration(ExternalOperationConfig.class)
        .run(
            context -> {
              assertThat(context).hasSingleBean(RestClient.Builder.class);
              assertThat(context).hasBean("externalOperationTimeoutCustomizer");
            });
  }
}
