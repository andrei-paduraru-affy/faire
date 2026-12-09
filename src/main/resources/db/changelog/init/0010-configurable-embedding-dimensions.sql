--liquibase formatted sql

--changeset faire:0010-drop-fixed-embedding-dimension-check
--preconditions onFail:CONTINUE onError:CONTINUE
--precondition-sql-check expectedResult:1 select count(*) from pg_available_extensions where name = 'vector'
alter table faire.repository_index_generation
    drop constraint if exists repository_index_generation_embedding_dimensions_check;

alter table faire.repository_index_generation
    add constraint repository_index_generation_embedding_dimensions_check
        check (embedding_dimensions > 0);

--changeset faire:0010-resize-embedding-vector runAlways:true splitStatements:false
--preconditions onFail:CONTINUE onError:CONTINUE
--precondition-sql-check expectedResult:1 select count(*) from pg_available_extensions where name = 'vector'
-- The pgvector HNSW index requires a fixed-width column, so the column is recreated whenever the
-- configured embedding width changes. Vectors from a different model or width are not comparable,
-- so discarding them is the only correct outcome; the index fingerprint then triggers a rebuild.
do $$
declare
    current_type text;
    desired_type text := 'vector(${embeddingDimensions})';
begin
    select format_type(atttypid, atttypmod)
      into current_type
      from pg_attribute
     where attrelid = 'faire.repository_embedding'::regclass
       and attname = 'embedding_vector'
       and not attisdropped;

    if current_type is distinct from desired_type then
        raise notice 'Resizing embedding_vector from % to %', coalesce(current_type, 'none'), desired_type;
        drop index if exists faire.idx_repository_embedding_vector_hnsw;
        alter table faire.repository_embedding drop column if exists embedding_vector;
        execute 'alter table faire.repository_embedding add column embedding_vector ' || desired_type;
        create index idx_repository_embedding_vector_hnsw
            on faire.repository_embedding
            using hnsw (embedding_vector vector_cosine_ops);
        update faire.repository_index_generation set status = 'SUPERSEDED' where status = 'ACTIVE';
    end if;
end $$;
