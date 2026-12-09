package com.affytechnologies.faire.dataaccess.repository;

import com.affytechnologies.faire.dataaccess.entity.RepositoryEmbedding;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface RepositoryEmbeddingRepository
    extends JpaRepository<RepositoryEmbedding, UUID> {

  long countByIndexGenerationId(String indexGenerationId);

  @Query(
      value =
          """
          select count(*)
          from faire.repository_embedding
          where index_generation_id = :generationId
            and embedding_vector is not null
          """,
      nativeQuery = true)
  long countVectorsByIndexGenerationId(@Param("generationId") String generationId);

  @Transactional
  void deleteByIndexGenerationIdIn(Collection<String> indexGenerationIds);

  @Query(
      value =
          """
          select count(distinct embedding.repo_key)
          from faire.repository_embedding embedding
          join faire.repository_index_generation generation
            on generation.repository_index_generation_id = embedding.index_generation_id
          where embedding.git_provider = :gitProvider
            and generation.status = 'ACTIVE'
          """,
      nativeQuery = true)
  long countIndexedRepositories(@Param("gitProvider") String gitProvider);

  @Query(
      value =
          """
          select
            embedding.repo_key as "repoKey",
            max(embedding.repo_name) as "repoName",
            max(embedding.repository_url) as "repositoryUrl",
            max(embedding.repository_id) as "repositoryId",
            1.0 as "bestScore",
            1.0 as "averageScore",
            count(*) as "matchedChunks"
          from faire.repository_embedding embedding
          join faire.repository_index_generation generation
            on generation.repository_index_generation_id = embedding.index_generation_id
          where embedding.git_provider = :gitProvider
            and generation.status = 'ACTIVE'
            and (
              lower(embedding.repo_key) = lower(:repositoryHint)
              or lower(embedding.repo_name) = lower(:repositoryHint)
              or lower(embedding.repo_key) like concat('%', lower(:repositoryHint), '%')
              or lower(embedding.repo_name) like concat('%', lower(:repositoryHint), '%')
            )
          group by embedding.repo_key
          order by
            min(
              case
                when lower(embedding.repo_key) = lower(:repositoryHint) then 0
                when lower(embedding.repo_name) = lower(:repositoryHint) then 1
                else 2
              end
            ),
            count(*) desc
          limit 1
          """,
      nativeQuery = true)
  List<RepositoryMatchProjection> findRepositoryByHint(
      @Param("gitProvider") String gitProvider,
      @Param("repositoryHint") String repositoryHint);

  @Query(
      value =
          """
          with nearest_chunks as (
            select
              embedding.repo_key,
              embedding.repo_name,
              embedding.repository_url,
              embedding.repository_id,
              1 - (embedding.embedding_vector <=> cast(:embeddingVector as vector)) as similarity
            from faire.repository_embedding embedding
            join faire.repository_index_generation generation
              on generation.repository_index_generation_id = embedding.index_generation_id
            where embedding.git_provider = :gitProvider
              and generation.status = 'ACTIVE'
              and embedding.embedding_vector is not null
            order by embedding.embedding_vector <=> cast(:embeddingVector as vector)
            limit :candidateChunks
          )
          select
            repo_key as "repoKey",
            max(repo_name) as "repoName",
            max(repository_url) as "repositoryUrl",
            max(repository_id) as "repositoryId",
            max(similarity) as "bestScore",
            avg(similarity) as "averageScore",
            count(*) as "matchedChunks"
          from nearest_chunks
          group by repo_key
          order by max(similarity) desc, avg(similarity) desc, count(*) desc
          limit :maxMatches
          """,
      nativeQuery = true)
  List<RepositoryMatchProjection> findRepositoryMatchesByVector(
      @Param("gitProvider") String gitProvider,
      @Param("embeddingVector") String embeddingVector,
      @Param("candidateChunks") int candidateChunks,
      @Param("maxMatches") int maxMatches);

  @Query(
      value =
          """
          select exists (
            select 1
            from information_schema.columns
            where table_schema = 'faire'
              and table_name = 'repository_embedding'
              and column_name = 'embedding_vector'
          )
          """,
      nativeQuery = true)
  boolean existsEmbeddingVectorColumn();

  @Modifying
  @Transactional
  @Query(
      value =
          """
          update faire.repository_embedding
          set embedding_vector = cast(:embeddingVector as vector)
          where repository_embedding_id = :repositoryEmbeddingId
          """,
      nativeQuery = true)
  int updateEmbeddingVector(
      @Param("repositoryEmbeddingId") UUID repositoryEmbeddingId,
      @Param("embeddingVector") String embeddingVector);
}
