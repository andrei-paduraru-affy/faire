create index if not exists idx_slack_task_queue_terminal_cleanup
    on faire.slack_task_queue (completed_at)
    where status in ('COMPLETED', 'FAILED') and completed_at is not null;
