create table if not exists faire.slack_task_queue
(
    slack_task_queue_id       uuid primary key,
    version                   bigint       not null default 0,
    event_key                 varchar(255) not null,
    channel_id                varchar(255) not null,
    source_thread_id          varchar(255),
    reply_thread_timestamp    varchar(255),
    message_timestamp         varchar(255),
    context_thread_timestamp  varchar(255),
    oldest_context_timestamp  varchar(255),
    requested_by              varchar(255) not null,
    username                  varchar(255),
    raw_text                  text         not null,
    repository_hint           varchar(255),
    task                      text         not null,
    status                    varchar(50)  not null,
    attempt_count             integer      not null default 0,
    available_at              timestamp    not null,
    lease_owner               varchar(255),
    lease_expires_at          timestamp,
    heartbeat_at              timestamp,
    acknowledged_at           timestamp,
    result_notified_at        timestamp,
    last_error_message        text,
    completed_at              timestamp,
    created_at                timestamp    not null,
    updated_at                timestamp    not null
);

create unique index if not exists idx_slack_task_queue_event_key
    on faire.slack_task_queue (event_key);

create index if not exists idx_slack_task_queue_available
    on faire.slack_task_queue (status, available_at, created_at)
    where status = 'QUEUED';

create index if not exists idx_slack_task_queue_processing_lease
    on faire.slack_task_queue (lease_expires_at)
    where status = 'PROCESSING';
