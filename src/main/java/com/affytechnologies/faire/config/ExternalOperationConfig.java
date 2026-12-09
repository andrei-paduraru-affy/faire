package com.affytechnologies.faire.config;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import java.net.http.HttpClient;
import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;

@Configuration
public class ExternalOperationConfig {

  @Bean
  RestClientCustomizer externalOperationTimeoutCustomizer(
      ExternalOperationProperties properties) {
    HttpClient httpClient =
        HttpClient.newBuilder().connectTimeout(properties.getHttpConnectTimeout()).build();
    JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
    requestFactory.setReadTimeout(properties.getHttpReadTimeout());
    return builder -> builder.requestFactory(requestFactory);
  }
}
