create table faire.ai_job
(
    ai_job_id         uuid primary key,
    repository_name   varchar(255) not null,
    project_id        varchar(255) not null,
    repository_url    text         not null,
    task              text         not null,
    source            varchar(50)  not null,
    source_channel_id varchar(255),
    source_thread_id  varchar(255),
    requested_by      varchar(255) not null,
    status            varchar(50)  not null,
    branch_name       varchar(255) not null,
    target_branch     varchar(255),
    merge_request_url text,
    error_message     text,
    context_summary   text,
    queued_at         timestamp,
    started_at        timestamp,
    completed_at      timestamp,
    created_at        timestamp    not null,
    updated_at        timestamp    not null
);

create index if not exists idx_ai_job_status_queued_at
    on faire.ai_job (status, queued_at, created_at);
