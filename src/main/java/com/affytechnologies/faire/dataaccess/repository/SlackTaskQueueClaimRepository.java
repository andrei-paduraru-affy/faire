package com.affytechnologies.faire.dataaccess.repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SlackTaskQueueClaimRepository {

  private static final String CLAIM_NEXT_SQL =
      """
      with candidate as (
          select slack_task_queue_id
          from faire.slack_task_queue
          where (status = 'QUEUED' and available_at <= ?)
             or (status = 'PROCESSING' and lease_expires_at <= ?)
          order by available_at, created_at
          for update skip locked
          limit 1
      )
      update faire.slack_task_queue item
      set status = 'PROCESSING',
          lease_owner = ?,
          lease_expires_at = ?,
          heartbeat_at = ?,
          attempt_count = attempt_count + 1,
          updated_at = ?,
          version = version + 1
      from candidate
      where item.slack_task_queue_id = candidate.slack_task_queue_id
      returning item.slack_task_queue_id
      """;

  private final JdbcTemplate jdbcTemplate;

  public Optional<UUID> claimNext(
      String leaseOwner, LocalDateTime leaseExpiresAt, LocalDateTime now) {
    return jdbcTemplate.query(
        CLAIM_NEXT_SQL,
        statement -> {
          Timestamp nowTimestamp = Timestamp.valueOf(now);
          statement.setTimestamp(1, nowTimestamp);
          statement.setTimestamp(2, nowTimestamp);
          statement.setString(3, leaseOwner);
          statement.setTimestamp(4, Timestamp.valueOf(leaseExpiresAt));
          statement.setTimestamp(5, nowTimestamp);
          statement.setTimestamp(6, nowTimestamp);
        },
        resultSet ->
            resultSet.next()
                ? Optional.of(resultSet.getObject("slack_task_queue_id", UUID.class))
                : Optional.empty());
  }
}
