create table if not exists faire.repository_index_generation
(
    repository_index_generation_id varchar(64) primary key,
    version                        bigint       not null default 0,
    git_provider                   varchar(20)  not null,
    repo_key                       varchar(255) not null,
    indexed_commit_sha             varchar(64),
    index_fingerprint              varchar(64),
    status                         varchar(20)  not null check (status in ('BUILDING', 'ACTIVE', 'SUPERSEDED')),
    expected_chunks                integer      not null check (expected_chunks > 0),
    embedding_model                varchar(255) not null,
    embedding_dimensions           integer      not null check (embedding_dimensions = 1536),
    created_at                     timestamp    not null,
    activated_at                   timestamp
);

insert into faire.repository_index_generation
(
    repository_index_generation_id,
    git_provider,
    repo_key,
    indexed_commit_sha,
    index_fingerprint,
    status,
    expected_chunks,
    embedding_model,
    embedding_dimensions,
    created_at,
    activated_at
)
select
    'legacy-' || md5(git_provider || ':' || repo_key),
    git_provider,
    repo_key,
    max(indexed_commit_sha),
    null,
    'ACTIVE',
    count(*)::integer,
    max(embedding_model),
    coalesce(max(embedding_dimensions), 1536),
    min(indexed_at),
    max(indexed_at)
from faire.repository_embedding
group by git_provider, repo_key
on conflict (repository_index_generation_id) do nothing;

alter table faire.repository_embedding
    add column if not exists index_generation_id varchar(64);

update faire.repository_embedding
set index_generation_id = 'legacy-' || md5(git_provider || ':' || repo_key)
where index_generation_id is null;

alter table faire.repository_embedding
    alter column index_generation_id set not null;

alter table faire.repository_embedding
    add constraint fk_repository_embedding_index_generation
        foreign key (index_generation_id)
            references faire.repository_index_generation (repository_index_generation_id)
            on delete cascade;

create unique index if not exists idx_repository_index_generation_active
    on faire.repository_index_generation (git_provider, repo_key)
    where status = 'ACTIVE';

create index if not exists idx_repository_index_generation_fingerprint
    on faire.repository_index_generation (git_provider, repo_key, index_fingerprint);

create index if not exists idx_repository_embedding_generation
    on faire.repository_embedding (index_generation_id);
