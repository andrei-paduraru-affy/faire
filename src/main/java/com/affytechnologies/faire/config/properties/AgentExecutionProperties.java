package com.affytechnologies.faire.config.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "faire.agent")
public class AgentExecutionProperties {

  private int maxParallelJobs = 5;
}
