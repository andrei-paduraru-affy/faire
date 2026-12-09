create table if not exists faire.repository_embedding
(
    repository_embedding_id uuid primary key,
    repo_key                varchar(255) not null,
    repo_name               varchar(255) not null,
    repository_url          text         not null,
    project_id              varchar(255),
    source_type             varchar(100) not null,
    source_path             text         not null,
    content_hash            varchar(64)  not null,
    indexed_commit_sha      varchar(64),
    embedding_model         varchar(255) not null,
    embedding_dimensions    integer,
    indexed_at              timestamp    not null,
    content_text            text         not null,
    embedding_json          text         not null
);

create index if not exists idx_repository_embedding_repo_key
    on faire.repository_embedding (repo_key);

create index if not exists idx_repository_embedding_content_hash
    on faire.repository_embedding (content_hash);

create index if not exists idx_repository_embedding_repo_key_commit
    on faire.repository_embedding (repo_key, indexed_commit_sha);
