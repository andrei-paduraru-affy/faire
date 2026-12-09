package com.affytechnologies.faire.dataaccess.repository;

import com.affytechnologies.faire.dataaccess.entity.AiJob;
import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface AiJobRepository extends JpaRepository<AiJob, UUID> {

  Optional<AiJob> findByIdempotencyKey(String idempotencyKey);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update AiJob job
      set job.status = :runningStatus,
          job.leaseOwner = :leaseOwner,
          job.leaseExpiresAt = :leaseExpiresAt,
          job.heartbeatAt = :now,
          job.executionDeadlineAt = :executionDeadlineAt,
          job.startedAt = coalesce(job.startedAt, :now),
          job.completedAt = null,
          job.errorMessage = null,
          job.updatedAt = :now,
          job.version = job.version + 1
      where job.aiJobId = :jobId
        and job.status in :claimableStatuses
      """)
  int claimForExecution(
      @Param("jobId") UUID jobId,
      @Param("claimableStatuses") List<AiJobStatus> claimableStatuses,
      @Param("runningStatus") AiJobStatus runningStatus,
      @Param("leaseOwner") String leaseOwner,
      @Param("leaseExpiresAt") LocalDateTime leaseExpiresAt,
      @Param("executionDeadlineAt") LocalDateTime executionDeadlineAt,
      @Param("now") LocalDateTime now);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update AiJob job
      set job.heartbeatAt = :now,
          job.leaseExpiresAt = :leaseExpiresAt,
          job.updatedAt = :now
      where job.aiJobId = :jobId
        and job.status = :runningStatus
        and job.leaseOwner = :leaseOwner
        and job.leaseExpiresAt > :now
        and job.executionDeadlineAt > :now
      """)
  int renewExecutionLease(
      @Param("jobId") UUID jobId,
      @Param("runningStatus") AiJobStatus runningStatus,
      @Param("leaseOwner") String leaseOwner,
      @Param("leaseExpiresAt") LocalDateTime leaseExpiresAt,
      @Param("now") LocalDateTime now);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update AiJob job
      set job.status = :completedStatus,
          job.branchName = :branchName,
          job.targetBranch = :targetBranch,
          job.changeRequestUrl = :changeRequestUrl,
          job.errorMessage = null,
          job.completedAt = :completedAt,
          job.updatedAt = :completedAt,
          job.leaseOwner = null,
          job.leaseExpiresAt = null,
          job.version = job.version + 1
      where job.aiJobId = :jobId
        and job.status = :runningStatus
        and job.leaseOwner = :leaseOwner
        and job.leaseExpiresAt > :completedAt
        and job.executionDeadlineAt > :completedAt
      """)
  int completeExecution(
      @Param("jobId") UUID jobId,
      @Param("runningStatus") AiJobStatus runningStatus,
      @Param("completedStatus") AiJobStatus completedStatus,
      @Param("leaseOwner") String leaseOwner,
      @Param("branchName") String branchName,
      @Param("targetBranch") String targetBranch,
      @Param("changeRequestUrl") String changeRequestUrl,
      @Param("completedAt") LocalDateTime completedAt);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update AiJob job
      set job.status = :failedStatus,
          job.errorMessage = :errorMessage,
          job.completedAt = :completedAt,
          job.updatedAt = :completedAt,
          job.leaseOwner = null,
          job.leaseExpiresAt = null,
          job.version = job.version + 1
      where job.aiJobId = :jobId
        and job.status = :runningStatus
        and job.leaseOwner = :leaseOwner
      """)
  int failExecution(
      @Param("jobId") UUID jobId,
      @Param("runningStatus") AiJobStatus runningStatus,
      @Param("failedStatus") AiJobStatus failedStatus,
      @Param("leaseOwner") String leaseOwner,
      @Param("errorMessage") String errorMessage,
      @Param("completedAt") LocalDateTime completedAt);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update AiJob job
      set job.status = :failedStatus,
          job.errorMessage = :errorMessage,
          job.completedAt = :now,
          job.updatedAt = :now,
          job.leaseOwner = null,
          job.leaseExpiresAt = null,
          job.version = job.version + 1
      where job.status = :runningStatus
        and (job.leaseExpiresAt is null
          or job.leaseExpiresAt <= :now
          or job.executionDeadlineAt is null
          or job.executionDeadlineAt <= :now)
      """)
  int failExpiredExecutions(
      @Param("runningStatus") AiJobStatus runningStatus,
      @Param("failedStatus") AiJobStatus failedStatus,
      @Param("errorMessage") String errorMessage,
      @Param("now") LocalDateTime now);
}
