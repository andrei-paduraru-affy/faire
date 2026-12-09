--liquibase formatted sql

--changeset faire:0003-add-pgvector-repository-embedding
--preconditions onFail:CONTINUE onError:CONTINUE
--precondition-sql-check expectedResult:1 select count(*) from pg_available_extensions where name = 'vector'
create extension if not exists vector;

alter table faire.repository_embedding
    add column if not exists embedding_vector vector(1536);

create index if not exists idx_repository_embedding_vector_hnsw
    on faire.repository_embedding
    using hnsw (embedding_vector vector_cosine_ops);
