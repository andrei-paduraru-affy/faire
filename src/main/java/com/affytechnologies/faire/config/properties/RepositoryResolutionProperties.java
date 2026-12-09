package com.affytechnologies.faire.config.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "faire.agent.repositories")
public class RepositoryResolutionProperties {

  private RepositoryConfig defaultRepository = new RepositoryConfig();
  private boolean fallbackToDefaultRepository;
  private double minRoutingScore = 0.20;
  private double minRoutingScoreMargin = 0.02;
  private int routingCandidateChunks = 50;
  private int routingMaxMatches = 5;
  private int routingQueryMaxChars = 12_000;

  @Getter
  @Setter
  public static class RepositoryConfig {
    private String name;
    private String url;
    private String repositoryId;

    @Deprecated
    public String getProjectId() {
      return repositoryId;
    }

    @Deprecated
    public void setProjectId(String projectId) {
      this.repositoryId = projectId;
    }
  }
}
