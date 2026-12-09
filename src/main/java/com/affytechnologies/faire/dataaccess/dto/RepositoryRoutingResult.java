package com.affytechnologies.faire.dataaccess.dto;

public record RepositoryRoutingResult(
    ResolvedRepository repository,
    String repoKey,
    double bestScore,
    double nextBestScore,
    long matchedChunks,
    String strategy) {}
