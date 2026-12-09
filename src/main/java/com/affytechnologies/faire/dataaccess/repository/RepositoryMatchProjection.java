package com.affytechnologies.faire.dataaccess.repository;

public interface RepositoryMatchProjection {

  String getRepoKey();

  String getRepoName();

  String getRepositoryUrl();

  String getRepositoryId();

  Double getBestScore();

  Double getAverageScore();

  Long getMatchedChunks();
}
