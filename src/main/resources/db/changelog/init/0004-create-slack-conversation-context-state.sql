create table if not exists faire.slack_conversation_context_state
(
    slack_conversation_context_state_id uuid primary key,
    conversation_key                    varchar(512) not null,
    channel_id                          varchar(255) not null,
    thread_timestamp                    varchar(255),
    latest_context_timestamp            varchar(255) not null,
    created_at                          timestamp    not null,
    updated_at                          timestamp    not null
);

create unique index if not exists idx_slack_context_state_conversation_key
    on faire.slack_conversation_context_state (conversation_key);

create index if not exists idx_slack_context_state_channel_thread
    on faire.slack_conversation_context_state (channel_id, thread_timestamp);
