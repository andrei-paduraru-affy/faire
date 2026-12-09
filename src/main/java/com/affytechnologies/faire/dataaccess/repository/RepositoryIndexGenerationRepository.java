package com.affytechnologies.faire.dataaccess.repository;

import com.affytechnologies.faire.dataaccess.entity.RepositoryIndexGeneration;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.entity.enums.RepositoryIndexGenerationStatus;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RepositoryIndexGenerationRepository
    extends JpaRepository<RepositoryIndexGeneration, String> {

  Optional<RepositoryIndexGeneration> findFirstByGitProviderAndRepoKeyAndStatus(
      GitProvider gitProvider, String repoKey, RepositoryIndexGenerationStatus status);

  List<RepositoryIndexGeneration> findAllByGitProviderAndRepoKeyAndStatus(
      GitProvider gitProvider, String repoKey, RepositoryIndexGenerationStatus status);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      """
      update RepositoryIndexGeneration generation
      set generation.status = :supersededStatus,
          generation.version = generation.version + 1
      where generation.gitProvider = :gitProvider
        and generation.repoKey = :repoKey
        and generation.status = :activeStatus
      """)
  int supersedeActiveGenerations(
      @Param("gitProvider") GitProvider gitProvider,
      @Param("repoKey") String repoKey,
      @Param("activeStatus") RepositoryIndexGenerationStatus activeStatus,
      @Param("supersededStatus") RepositoryIndexGenerationStatus supersededStatus);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      """
      update RepositoryIndexGeneration generation
      set generation.status = :activeStatus,
          generation.activatedAt = :activatedAt,
          generation.version = generation.version + 1
      where generation.repositoryIndexGenerationId = :generationId
        and generation.status = :buildingStatus
      """)
  int activateGeneration(
      @Param("generationId") String generationId,
      @Param("buildingStatus") RepositoryIndexGenerationStatus buildingStatus,
      @Param("activeStatus") RepositoryIndexGenerationStatus activeStatus,
      @Param("activatedAt") LocalDateTime activatedAt);
}
