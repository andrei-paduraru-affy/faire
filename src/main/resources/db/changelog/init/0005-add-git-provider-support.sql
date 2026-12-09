alter table faire.ai_job
    add column if not exists git_provider varchar(20);

update faire.ai_job
set git_provider = 'GITLAB'
where git_provider is null;

alter table faire.ai_job
    alter column git_provider set not null;

alter table faire.ai_job
    rename column project_id to repository_id;

alter table faire.ai_job
    rename column merge_request_url to change_request_url;

alter table faire.repository_embedding
    add column if not exists git_provider varchar(20);

update faire.repository_embedding
set git_provider = 'GITLAB'
where git_provider is null;

alter table faire.repository_embedding
    alter column git_provider set not null;

alter table faire.repository_embedding
    rename column project_id to repository_id;

drop index if exists faire.idx_repository_embedding_repo_key;
drop index if exists faire.idx_repository_embedding_repo_key_commit;

create index if not exists idx_repository_embedding_provider_repo_key
    on faire.repository_embedding (git_provider, repo_key);

create index if not exists idx_repository_embedding_provider_repo_key_commit
    on faire.repository_embedding (git_provider, repo_key, indexed_commit_sha);

create index if not exists idx_ai_job_git_provider_status
    on faire.ai_job (git_provider, status);
