alter table faire.ai_job
    add column if not exists version bigint not null default 0,
    add column if not exists idempotency_key varchar(255),
    add column if not exists lease_owner varchar(255),
    add column if not exists lease_expires_at timestamp,
    add column if not exists heartbeat_at timestamp,
    add column if not exists execution_deadline_at timestamp;

create unique index if not exists idx_ai_job_idempotency_key
    on faire.ai_job (idempotency_key)
    where idempotency_key is not null;

create index if not exists idx_ai_job_running_lease
    on faire.ai_job (status, lease_expires_at, execution_deadline_at)
    where status = 'RUNNING';
