package com.affytechnologies.faire.dataaccess.repository;

import com.affytechnologies.faire.dataaccess.entity.SlackTaskQueueItem;
import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface SlackTaskQueueRepository extends JpaRepository<SlackTaskQueueItem, UUID> {

  Optional<SlackTaskQueueItem> findByEventKey(String eventKey);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      delete from SlackTaskQueueItem item
      where item.status in :statuses
        and item.completedAt < :cutoff
      """)
  int deleteTerminalItemsCompletedBefore(
      @Param("statuses") Collection<SlackTaskQueueStatus> statuses,
      @Param("cutoff") LocalDateTime cutoff);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update SlackTaskQueueItem item
      set item.acknowledgedAt = :now,
          item.updatedAt = :now,
          item.version = item.version + 1
      where item.slackTaskQueueId = :queueId
        and item.acknowledgedAt is null
      """)
  int markAcknowledged(@Param("queueId") UUID queueId, @Param("now") LocalDateTime now);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update SlackTaskQueueItem item
      set item.heartbeatAt = :now,
          item.leaseExpiresAt = :leaseExpiresAt,
          item.updatedAt = :now
      where item.slackTaskQueueId = :queueId
        and item.status = :processingStatus
        and item.leaseOwner = :leaseOwner
        and item.leaseExpiresAt > :now
      """)
  int renewLease(
      @Param("queueId") UUID queueId,
      @Param("processingStatus") SlackTaskQueueStatus processingStatus,
      @Param("leaseOwner") String leaseOwner,
      @Param("leaseExpiresAt") LocalDateTime leaseExpiresAt,
      @Param("now") LocalDateTime now);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update SlackTaskQueueItem item
      set item.status = :queuedStatus,
          item.availableAt = :availableAt,
          item.leaseOwner = null,
          item.leaseExpiresAt = null,
          item.lastErrorMessage = :message,
          item.updatedAt = :now,
          item.version = item.version + 1
      where item.slackTaskQueueId = :queueId
        and item.status = :processingStatus
        and item.leaseOwner = :leaseOwner
      """)
  int releaseForRetry(
      @Param("queueId") UUID queueId,
      @Param("processingStatus") SlackTaskQueueStatus processingStatus,
      @Param("queuedStatus") SlackTaskQueueStatus queuedStatus,
      @Param("leaseOwner") String leaseOwner,
      @Param("availableAt") LocalDateTime availableAt,
      @Param("message") String message,
      @Param("now") LocalDateTime now);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update SlackTaskQueueItem item
      set item.status = :completedStatus,
          item.resultNotifiedAt = :now,
          item.completedAt = :now,
          item.leaseOwner = null,
          item.leaseExpiresAt = null,
          item.lastErrorMessage = null,
          item.updatedAt = :now,
          item.version = item.version + 1
      where item.slackTaskQueueId = :queueId
        and item.status = :processingStatus
        and item.leaseOwner = :leaseOwner
      """)
  int complete(
      @Param("queueId") UUID queueId,
      @Param("processingStatus") SlackTaskQueueStatus processingStatus,
      @Param("completedStatus") SlackTaskQueueStatus completedStatus,
      @Param("leaseOwner") String leaseOwner,
      @Param("now") LocalDateTime now);

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Transactional
  @Query(
      """
      update SlackTaskQueueItem item
      set item.status = :failedStatus,
          item.resultNotifiedAt = :now,
          item.completedAt = :now,
          item.leaseOwner = null,
          item.leaseExpiresAt = null,
          item.lastErrorMessage = :message,
          item.updatedAt = :now,
          item.version = item.version + 1
      where item.slackTaskQueueId = :queueId
        and item.status = :processingStatus
        and item.leaseOwner = :leaseOwner
      """)
  int fail(
      @Param("queueId") UUID queueId,
      @Param("processingStatus") SlackTaskQueueStatus processingStatus,
      @Param("failedStatus") SlackTaskQueueStatus failedStatus,
      @Param("leaseOwner") String leaseOwner,
      @Param("message") String message,
      @Param("now") LocalDateTime now);
}
