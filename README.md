# fAIre

fAIre listens for authorized Slack tasks, stores them in a durable PostgreSQL queue, resolves the target GitHub or GitLab repository, runs your chosen coding agent (OpenAI Codex or Claude Code) in an isolated runner, validates the generated changes, and opens a pull or merge request. PostgreSQL also stores jobs, Slack context state, and optional repository embeddings.

The application exposes Spring Boot health and info actuator endpoints. Agent execution is initiated through Slack; the former public agent/job HTTP endpoints have been removed.

## Quick start

The project requires Java 25, Maven, Docker with Docker Compose, PostgreSQL with pgvector, one supported Git provider, and authentication for your chosen coding agent.

`FAIRE_AI_AGENT` selects the coding agent and is **mandatory** — it has no default, and both the application and `docker compose` refuse to start without it. Valid values are `codex` and `claude`. Only the selected agent's CLI is installed into the image, so changing it requires `docker compose up --build`.

Create a local `.env` file. This is a minimal GitHub, Slack Socket Mode, and Codex subscription example:

```properties
FAIRE_AI_AGENT=codex

FAIRE_GIT_PROVIDER=github
GITHUB_TOKEN=replace-with-a-github-token

SLACK_ENABLED=true
SLACK_MODE=socket
SLACK_BOT_TOKEN=replace-with-an-xoxb-token
SLACK_APP_TOKEN=replace-with-an-xapp-token

FAIRE_CODEX_AUTH_MODE=cache
```

Do not put trailing `#` comments on the same line as a value. `.env` is loaded as a Java properties file, where `#` only starts a comment at the beginning of a line, so `FAIRE_CODEX_AUTH_MODE=cache # a comment` binds the entire remainder as the value and fails validation at startup.

For Codex `cache` authentication, log in once inside the runner container so the `faire-codex` volume is populated, then start the stack:

```bash
docker compose --profile runner run --rm runner codex login
docker compose up --build
```

For Claude, generate a long-lived token once on any machine with a browser and put it in `.env` as `CLAUDE_CODE_OAUTH_TOKEN`:

```bash
claude setup-token
```

For `api-key` authentication (either agent), or Codex `access-token` authentication, configure the corresponding variables described below; no interactive login is required.

Do not commit `.env`, access tokens, API keys, or agent authentication files. The included database password is only a local-development default and must be replaced in any shared environment.

## Job execution safety

Slack intake and job execution use database-backed ownership rather than an in-memory queue or status check:

1. An authorized, nonblank Slack event is inserted into `faire.slack_task_queue` before the listener acknowledges it. Its unique event key provides durable deduplication across restarts and application instances.
2. Queue workers atomically claim available rows with PostgreSQL row locking and `SKIP LOCKED`. There is no local waiting queue: an instance claims no more rows than it has free worker threads.
3. Queue claims have leases and heartbeats. If an instance stops, another instance can reclaim its task after the lease expires. Slack context coordinates and the original task text are stored with the queue row so processing can resume after a restart.
4. The queue event key is also passed to the AI job as its idempotency key. A database unique index ensures repeated processing resolves to the same job rather than running Codex twice.
5. Before Codex execution, one worker atomically changes a claimable job to `RUNNING` and records a unique lease owner. A second worker cannot claim the same job.
6. While Codex is running, the worker renews the job lease with heartbeats. Completion and failure updates are accepted only from the worker that still owns that lease.
7. Every Codex execution has an absolute deadline. The runner process is forcibly stopped when it exceeds that deadline. Git and Docker helper processes also have shorter operation-specific deadlines, and captured subprocess output is bounded.
8. Startup and scheduled recovery fail only `RUNNING` jobs whose lease or deadline has expired. Starting a second application instance no longer fails healthy work owned by the first instance.
9. JPA version columns prevent unrelated stale entity writes from silently overwriting newer state.

Completed and failed queue rows are retained for the configured retention period, providing deduplication and short-term audit history. Cleanup never removes `QUEUED` or `PROCESSING` rows. Once a terminal row is removed, its old Slack event key can be accepted again. A transient worker or Slack-notification failure returns the row to `QUEUED` after the configured retry delay. A terminal AI job is not automatically rerun; an intentional new execution must arrive as a new Slack event with a new event key.

Liquibase change sets `0006-add-ai-job-execution-control.sql`, `0007-create-slack-task-queue.sql`, and `0008-add-slack-task-queue-retention-index.sql` apply the job and queue fields and indexes.

## Configuration rules

The application imports `.env` as an optional properties file. Operating-system or container environment variables override values loaded from that file. Docker Compose also reads `.env` for variable substitution and passes it to the application container.

The tables below define the project's supported environment-variable interface. Spring Boot supports many generic framework variables and relaxed-binding aliases; those incidental aliases are outside this project-specific list.

- `<empty>` means no value is configured.
- Lists are comma-separated and whitespace is ignored unless stated otherwise.
- Job durations use ISO-8601 notation: `PT30S`, `PT2M`, and `PT1H` mean 30 seconds, 2 minutes, and 1 hour.
- Millisecond settings are plain integers.
- Secrets should be supplied through a secret manager in shared deployments rather than committed configuration files.

### Application, database, and Docker Compose

| Variable | Default | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | HTTP port used by the application, Compose port mapping, and health check. |
| `DB_HOST` | `localhost` | PostgreSQL hostname. Compose forces this to the `database` service name. |
| `DB_PORT` | `5432` | PostgreSQL port. Compose forces this to `5432`. |
| `DB_NAME` | `POSTGRES_DB`, then `faire` | Database name used by the application. |
| `DB_USER` | `POSTGRES_USER`, then `postgres` | Database user used by the application. |
| `DB_PASS` | `POSTGRES_PASSWORD`, then `1234` | Database password used by the application. |
| `POSTGRES_DB` | `faire` | Database created by the Compose PostgreSQL container; also the fallback for `DB_NAME`. |
| `POSTGRES_USER` | `postgres` | User created by the Compose PostgreSQL container; also the fallback for `DB_USER`. |
| `POSTGRES_PASSWORD` | `1234` | Password used by the Compose PostgreSQL container; also the fallback for `DB_PASS`. |
| `COMPOSE_PROJECT_NAME` | `faire` | Docker Compose project name, used to group and name Compose resources. It is not application business configuration. |
| `SPRING_DOCKER_COMPOSE_ENABLED` | `true` outside Compose; Compose sets `false` | Controls Spring Boot's automatic Docker Compose lifecycle support. The existing Compose stack manages its own services, so it disables this inside the application container. |

### External operation resilience

GitHub, GitLab, OpenAI embedding, and Slack requests have explicit network timeouts. Safe read/computation operations—repository discovery, embedding creation, and Slack reads—retry transient connection failures, HTTP 429 responses, and server errors with exponential jitter. Pull-request creation, merge-request creation, and Slack message posting are not automatically retried at the HTTP layer because repeating a write after an ambiguous response could create duplicates. Slack result delivery continues to use the durable queue retry path.

Subprocess output retains a bounded tail so failure diagnostics and target-branch metadata remain available without allowing a noisy process to consume unlimited application memory. `FAIRE_AI_JOB_EXECUTION_TIMEOUT` remains the absolute runner deadline; the process settings below provide shorter limits for individual Git and Docker helper commands.

| Variable | Default | Purpose |
| --- | --- | --- |
| `FAIRE_EXTERNAL_HTTP_CONNECT_TIMEOUT` | `PT5S` | Maximum time allowed to establish GitHub, GitLab, OpenAI, or Slack HTTP connections. |
| `FAIRE_EXTERNAL_HTTP_READ_TIMEOUT` | `PT30S` | Maximum HTTP response/read duration for GitHub, GitLab, OpenAI, and Slack API calls. |
| `FAIRE_EXTERNAL_SLACK_REQUEST_TIMEOUT` | `PT30S` | Absolute Slack API call timeout, including connection, write, and response handling. |
| `FAIRE_EXTERNAL_GIT_COMMAND_TIMEOUT` | `PT2M` | Maximum duration of each Git command used by repository indexing. Runner Git commands remain bounded by the absolute AI-job deadline. |
| `FAIRE_EXTERNAL_DOCKER_COMMAND_TIMEOUT` | `PT30S` | Maximum duration of Docker cleanup commands after a runner phase. |
| `FAIRE_EXTERNAL_PROCESS_TERMINATION_GRACE_PERIOD` | `PT5S` | Time allowed for a timed-out process to exit before forceful termination, and for its output reader to finish. |
| `FAIRE_EXTERNAL_RETRY_MAX_ATTEMPTS` | `3` | Maximum attempts, including the initial call, for transient failures of retry-safe external operations. Effective range is 1 to 10. |
| `FAIRE_EXTERNAL_RETRY_INITIAL_DELAY` | `PT0.5S` | Initial retry delay before jitter; it doubles after each failed attempt up to the maximum delay. |
| `FAIRE_EXTERNAL_RETRY_MAX_DELAY` | `PT5S` | Upper bound for exponential retry delay and jitter. |
| `FAIRE_EXTERNAL_MAX_CAPTURED_OUTPUT_CHARS` | `20000` | Maximum characters retained from each Git, Docker, or runner subprocess. Older output is discarded when the limit is reached. |

### Git provider and repository

Exactly one provider must be selected and only its token may be configured. The selected token needs repository read/write access and permission to create pull or merge requests. Organization repositories must be included in the token's resource scope.

| Variable | Default | Purpose |
| --- | --- | --- |
| `FAIRE_GIT_PROVIDER` | `<empty>` | Required provider: `github` or `gitlab`. |
| `FAIRE_GIT_REPOSITORY_URL` | `<empty>` | Default HTTPS clone URL. It is resolved server-side and forwarded only to the credential-bearing prepare phase. |
| `FAIRE_GIT_REPOSITORY_ID` | `<empty>` | Provider repository identifier: `owner/repository` for GitHub or the project ID for GitLab. |
| `FAIRE_GIT_TARGET_BRANCH` | `<empty>` | Default pull/merge request target branch. Empty uses the repository's remote default branch. |
| `GITHUB_TOKEN` | `<empty>` | GitHub API and Git credential. Required when the provider is `github`. |
| `GITHUB_API_BASE_URL` | `https://api.github.com` | GitHub REST API base URL, including for GitHub Enterprise overrides. |
| `GITLAB_TOKEN` | `<empty>` | GitLab API and Git credential. Required when the provider is `gitlab`. |
| `GITLAB_API_BASE_URL` | `https://gitlab.com/api/v4` | GitLab REST API base URL, including for self-managed GitLab overrides. |
| `FAIRE_GIT_GITLAB_MEMBERSHIP_ONLY` | `true` | When discovering GitLab projects, request only projects where the token's user is a member. |
| `GITLAB_REPOSITORY_URL` | `<empty>` | Deprecated fallback for `FAIRE_GIT_REPOSITORY_URL`. |
| `GITLAB_PROJECT_ID` | `<empty>` | Deprecated fallback for `FAIRE_GIT_REPOSITORY_ID`. |
| `GITLAB_TARGET_BRANCH` | `<empty>` | Deprecated fallback for `FAIRE_GIT_TARGET_BRANCH`. |

### Slack

When Slack is enabled, `SLACK_MODE` is required. An empty allowed-user or allowed-channel list means all users or all channels are permitted. Configure an allowlist only when execution must be restricted.

| Variable | Default | Purpose |
| --- | --- | --- |
| `SLACK_ENABLED` | `true` | Enables Slack listeners. Set `false` to run without Slack. |
| `SLACK_MODE` | `<empty>` | Required when Slack is enabled: `socket` or `polling`. |
| `SLACK_BOT_TOKEN` | `<empty>` | Slack bot token, normally beginning with `xoxb-`; required by both modes. |
| `SLACK_APP_TOKEN` | `<empty>` | Slack app-level token, normally beginning with `xapp-`; required by Socket Mode. |
| `SLACK_USER_TOKEN` | `<empty>` | Optional user token used by polling mode to search for bot mentions. |
| `SLACK_OWNER_USER_ID` | `<empty>` | Human Slack user ID monitored by polling mode when no user token is supplied. This does not restrict authorization by itself. |
| `SLACK_BOT_USER_ID` | auto-detected | Bot Slack user ID. Set it only when automatic `auth.test` resolution is unsuitable. |
| `SLACK_ALLOWED_USER_IDS` | `<empty>` | Comma-separated execution allowlist. Empty permits every user. |
| `SLACK_ALLOWED_CHANNEL_IDS` | `<empty>` | Comma-separated execution allowlist. Empty permits every channel. |
| `SLACK_CONTEXT_MESSAGE_LIMIT` | `20` | Maximum recent messages loaded as task context; effective range is 1 to 100. |
| `SLACK_POLLING_INTERVAL_MS` | `10000` | Delay between completed polling runs. |
| `SLACK_POLLING_INITIAL_DELAY_MS` | `5000` | Delay before the first scheduled polling run. |
| `SLACK_POLLING_LOOKBACK_SECONDS` | `60` | How far polling looks back when the listener initializes. |
| `SLACK_POLLING_SEARCH_COUNT` | `50` | Slack search page size; effective range is 1 to 100. |
| `SLACK_POLLING_CHANNEL_IDS` | `<empty>` | Comma-separated channel IDs for bot-token polling. Empty discovers channels the bot has joined. |
| `SLACK_POLLING_CONVERSATION_TYPES` | `public_channel,private_channel` | Conversation types requested when discovering joined polling channels. |

### Agent capacity and durable job execution

Each application instance needs a different worker ID. When it is left empty, the application generates a UUID at startup, which is safe for normal deployments.

| Variable | Default | Purpose |
| --- | --- | --- |
| `FAIRE_AGENT_MAX_PARALLEL_JOBS` | `5` | Maximum queue tasks processed concurrently by one application instance; also sizes its queue and AI-job heartbeat schedulers. Waiting tasks remain in PostgreSQL. |
| `FAIRE_AGENT_QUEUE_POLL_INTERVAL` | `PT1S` | Delay between completed attempts to claim available Slack queue rows. |
| `FAIRE_AGENT_QUEUE_POLL_INITIAL_DELAY` | `PT1S` | Delay after application startup before this instance first polls the Slack queue. |
| `FAIRE_AGENT_QUEUE_RETRY_DELAY` | `PT5S` | Delay before retrying a claimed task when its AI job is still running elsewhere or its Slack result could not be delivered. |
| `FAIRE_AGENT_QUEUE_RETENTION_PERIOD` | `P30D` | How long completed and failed Slack queue rows remain available for deduplication and audit history. Active rows are never removed. |
| `FAIRE_AGENT_QUEUE_CLEANUP_INTERVAL` | `PT6H` | Delay between completed cleanup runs. The first cleanup runs after the same delay. |
| `FAIRE_AI_JOB_WORKER_ID` | generated UUID | Stable label for an application instance. It may be set to a pod or machine name and must not exceed 218 characters. A unique execution suffix is added per claim. |
| `FAIRE_AI_JOB_LEASE_DURATION` | `PT2M` | How long a worker owns a Slack queue item or running AI job without a successful heartbeat. |
| `FAIRE_AI_JOB_HEARTBEAT_INTERVAL` | `PT30S` | Frequency of queue and AI-job lease renewal. It must be positive and shorter than the lease duration. |
| `FAIRE_AI_JOB_EXECUTION_TIMEOUT` | `PT30M` | Absolute maximum duration of one job. The runner is stopped after this deadline. |
| `FAIRE_AI_JOB_RECOVERY_INTERVAL` | `PT1M` | Frequency at which each instance scans for expired running jobs and marks them failed. |

Short transient database outages should fit comfortably inside the lease duration. If the database or scheduler can be unavailable for longer, increase the lease duration while keeping the heartbeat interval substantially shorter. Queue rows contain Slack message text and thread coordinates; apply an appropriate database retention and access policy for your deployment.

### Agent selection

| Variable | Default | Purpose |
| --- | --- | --- |
| `FAIRE_AI_AGENT` | **none — required** | Coding agent to run: `codex` or `claude`. The application refuses to start when unset or unrecognized, and Compose refuses to build or start. Only the selected agent's CLI is installed into the image, so changing it requires a rebuild. |

Only the selected agent's settings are validated at startup: choosing `claude` never requires Codex credentials, and choosing `codex` never requires Anthropic credentials.

### Codex runner and authentication

Applies when `FAIRE_AI_AGENT=codex`. `FAIRE_CODEX_AUTH_MODE` selects exactly one Codex authentication mechanism. Credentials used for other features may still be present, but only the credential selected by the mode is used to prepare Codex authentication. Git and explicit Codex credentials are removed before the Codex execution phase.

| Variable | Default | Purpose |
| --- | --- | --- |
| `FAIRE_CODEX_AUTH_MODE` | `cache` | Codex authentication mode: `cache`, `access-token`, or `api-key`. |
| `FAIRE_CODEX_MODEL` | Codex CLI default | Model passed to `codex exec --model`. It applies in every authentication mode. |
| `CODEX_ACCESS_TOKEN` | `<empty>` | Required only in `access-token` mode. Used during prepare to run `codex login --with-access-token`; it is not the same as an OpenAI API key. |
| `OPENAI_API_KEY` | `<empty>` | Repository-index embedding key. It is also the Codex credential only when `FAIRE_CODEX_AUTH_MODE=api-key`. |
| `FAIRE_AGENT_RUNNER_WORKSPACE_ROOT` | `workspaces`; Compose sets `/workspace` | Host/application path for per-run workspaces. It must refer to the volume shared with runner containers. |
| `FAIRE_AGENT_RUNNER_SCRIPTS_ROOT` | `scripts`; Compose sets `/scripts` | Path containing `run-agent.sh`. |
| `FAIRE_AGENT_RUNNER_BRANCH_PREFIX` | `ai/job-` | Prefix used for generated branches. |
| `FAIRE_AGENT_RUNNER_GIT_USER_NAME` | `fAIre Agent` | Git author name used for generated commits. |
| `FAIRE_AGENT_RUNNER_GIT_USER_EMAIL` | `agent@faiare.dev` | Git author email used for generated commits. |

Authentication behavior by mode:

| Mode | Source | Behavior |
| --- | --- | --- |
| `cache` | Shared `faire-codex` volume | Copies the subscription login into a per-run Codex home. The cache remains a sensitive asset, so the machine or cloud runner and its administrators must be trusted. |
| `access-token` | `CODEX_ACCESS_TOKEN` | Creates an isolated Codex login during the prepare phase, then removes the token from the execution environment. |
| `api-key` | `OPENAI_API_KEY` | Creates an isolated API-key login during prepare, then removes the key from the execution environment. API usage is billed separately from a ChatGPT/Codex subscription. |

### Claude runner and authentication

Applies when `FAIRE_AI_AGENT=claude`. Claude has no shared-login mode: both of its modes authenticate from the environment, so there is no credential volume and no interactive login step.

| Variable | Default | Purpose |
| --- | --- | --- |
| `FAIRE_CLAUDE_AUTH_MODE` | `access-token` | Claude authentication mode: `access-token` or `api-key`. `cache` is not supported. |
| `FAIRE_CLAUDE_MODEL` | Claude CLI default | Model passed to `claude --model`. It applies in both authentication modes. |
| `CLAUDE_CODE_OAUTH_TOKEN` | `<empty>` | Required only in `access-token` mode. Generated with `claude setup-token`. |
| `ANTHROPIC_API_KEY` | `<empty>` | Required only in `api-key` mode. |

Authentication behavior by mode:

| Mode | Source | Behavior |
| --- | --- | --- |
| `access-token` | `CLAUDE_CODE_OAUTH_TOKEN` | A long-lived (one-year) OAuth token that draws on a Claude Pro/Max/Team/Enterprise plan rather than metered API billing. Generate it once on any machine with a browser: `claude setup-token`. The token is printed and not saved, so capture it. |
| `api-key` | `ANTHROPIC_API_KEY` | API usage is billed per token, separately from any Claude subscription. |

**Which mode to use is a licensing question, not just an operational one.** Anthropic's Claude Code [usage policy](https://code.claude.com/docs/en/legal-and-compliance) states that OAuth authentication "is designed to support ordinary use of Claude Code", that advertised Pro and Max limits "assume ordinary, individual usage", and that Anthropic "does not permit third-party developers to offer Claude.ai login or to route requests through Free, Pro, or Max plan credentials on behalf of their users". Accordingly:

- **Personal, single-user deployments** (typically polling mode, running your own tasks against your own subscription) fit `access-token`.
- **Shared or company deployments** (typically socket mode, serving many people's tasks) should use `api-key`, or a cloud provider. Pointing one person's subscription token at a shared deployment is the pattern the policy prohibits, and Anthropic "reserves the right to take measures to enforce these restrictions".

Two deliberate differences from the Codex runner:

- **The credential is present during execution.** Claude Code has no pre-authentication command equivalent to `codex login --with-api-key`, so it reads its credential from the environment at execution time. Only the credential the selected mode needs is forwarded; the other one, along with Git, Slack, and the other agent's credentials, is blanked. A stray credential from the mode that is *not* selected is rejected outright, and the runner refuses to start if a shared Claude login is mounted.
- **The repository's own `.claude/` directory is ignored.** The agent runs with `--safe-mode`, which disables `CLAUDE.md`, hooks, MCP servers, skills, and plugins. Hooks and MCP servers are executable, so a cloned repository would otherwise be able to run code inside the runner. This differs from the Codex runner, which does read a repository's `AGENTS.md`. Note `--bare` is deliberately *not* used: it does not read `CLAUDE_CODE_OAUTH_TOKEN`.

Claude Code also has no equivalent of Codex's `--sandbox workspace-write` with `network_access=false`. The Claude agent phase is confined by the throwaway container and the validation phase rather than by a CLI-enforced sandbox, and it may reach the network while running.

### Embedding provider

Repository indexing embeds source chunks and stores them in pgvector. The provider is pluggable.

| Variable | Default | Purpose |
| --- | --- | --- |
| `FAIRE_REPOSITORY_INDEX_EMBEDDING_PROVIDER` | `openai` | `openai` or `voyage`. Validated at startup. |
| `FAIRE_REPOSITORY_INDEX_EMBEDDING_MODEL` | `text-embedding-3-small` | Model name, passed to the selected provider. |
| `FAIRE_REPOSITORY_INDEX_EMBEDDING_DIMENSIONS` | `1536` | Embedding width. **Also sets the pgvector column width** — see below. |
| `FAIRE_REPOSITORY_INDEX_OPENAI_API_BASE_URL` | `https://api.openai.com/v1` | OpenAI-compatible endpoint. |
| `OPENAI_API_KEY` | `<empty>` | Credential for the `openai` provider. |
| `FAIRE_REPOSITORY_INDEX_VOYAGE_API_BASE_URL` | `https://api.voyageai.com/v1` | Voyage endpoint. |
| `VOYAGE_API_KEY` | `<empty>` | Credential for the `voyage` provider. |

Anthropic publishes no embedding model, so there is no Claude option here; Voyage is Anthropic's own recommendation and its code-specific models (`voyage-code-3`) suit repository indexing better than a general-purpose text model.

**Self-hosting embeddings.** The `openai` provider is any OpenAI-compatible `/embeddings` endpoint, so pointing `FAIRE_REPOSITORY_INDEX_OPENAI_API_BASE_URL` at a local server (Ollama, vLLM, text-embeddings-inference, LocalAI) keeps source code inside your own infrastructure. Without this, indexing sends chunks of every indexed repository to a third-party API — which matters if you rely on fAIre being self-hosted.

**Changing the width discards existing embeddings.** The pgvector HNSW index requires a fixed-width column, so migration `0010` recreates `embedding_vector` whenever the configured width differs from the column's current width, and marks active index generations superseded. This is intentional: vectors produced by different models or widths are not comparable, so they must be rebuilt rather than reused. The index fingerprint includes the provider, model and width, so a rebuild is triggered automatically on the next indexing run. Model widths differ — `text-embedding-3-small` is 1536, while `voyage-code-3` supports 2048, 1024, 512 or 256 — so switching provider almost always changes the width.

If no API key is configured for the selected provider, indexing logs a warning and skips; it does not block startup.

### Repository selection and routing

`FAIRE_REPOSITORY_INDEX_ENABLED` controls both index creation and index-based repository routing. When enabled, routing uses indexed repository hints and semantic matches. When disabled, no embedding lookup is performed and every task must explicitly identify a repository with `repo:<name>` or a phrase such as `in <name> repo`. Explicit names are matched case-insensitively against the configured default repository and repositories returned by configured provider discovery. An unconfident indexed result uses the default repository only when fallback is explicitly enabled.

| Variable | Default | Purpose |
| --- | --- | --- |
| `FAIRE_AGENT_DEFAULT_REPOSITORY_NAME` | `<empty>` | Display/name key of the default repository. The default URL and ID come from `FAIRE_GIT_REPOSITORY_URL` and `FAIRE_GIT_REPOSITORY_ID`. |
| `FAIRE_AGENT_REPOSITORIES_FALLBACK_TO_DEFAULT_REPOSITORY` | `false` | Uses the default repository when index routing cannot make a confident choice. When false, ambiguous tasks fail instead of targeting an arbitrary repository. |
| `FAIRE_AGENT_REPOSITORIES_MIN_ROUTING_SCORE` | `0.20` | Minimum vector similarity score accepted for the best repository. |
| `FAIRE_AGENT_REPOSITORIES_MIN_ROUTING_SCORE_MARGIN` | `0.02` | Minimum score gap between the best and second-best repository. |
| `FAIRE_AGENT_REPOSITORIES_ROUTING_CANDIDATE_CHUNKS` | `50` | Number of nearest source chunks fetched before grouping repository matches. |
| `FAIRE_AGENT_REPOSITORIES_ROUTING_MAX_MATCHES` | `5` | Maximum grouped repository matches considered by routing. |
| `FAIRE_AGENT_REPOSITORIES_ROUTING_QUERY_MAX_CHARS` | `12000` | Maximum task and Slack-context characters sent for the routing embedding. |

### Repository indexing and embeddings

Repository indexing sends allowlisted source text to the configured OpenAI embeddings endpoint and stores source chunks and vectors in PostgreSQL. Discovered repositories are denied unless they match the repository allowlist; statically configured repositories are treated as explicitly allowed. Files must match the file allowlist, must not match the denylist, and are skipped when the built-in scanner detects a likely secret. Secret detection is a defense-in-depth filter, not a guarantee, so disable indexing when repository contents must not leave the host.

Each index is identified by a fingerprint containing the commit, model, dimensions, chunking limits, file rules, repository metadata, and scanner/chunker versions. A changed fingerprint forces rebuilding even when the Git commit is unchanged. Embeddings are requested in bounded batches. New records and vectors are validated in an inactive generation, then PostgreSQL atomically activates that generation and removes the previous one. Per-repository transaction locks and a unique active-generation index make activation safe across application instances.

| Variable | Default | Purpose |
| --- | --- | --- |
| `FAIRE_REPOSITORY_INDEX_ENABLED` | `true` | Master switch for repository indexing and semantic repository routing. When false, tasks must explicitly mention an exact configured or provider-accessible repository name/key. |
| `FAIRE_REPOSITORY_INDEX_INDEX_ON_STARTUP` | `true` | Schedules a rebuild after application startup. |
| `FAIRE_REPOSITORY_INDEX_REFRESH_ENABLED` | `true` | Enables scheduled refreshes after startup. |
| `FAIRE_REPOSITORY_INDEX_REFRESH_INTERVAL_MS` | `21600000` (6 hours) | Delay between completed scheduled refreshes. |
| `FAIRE_REPOSITORY_INDEX_REFRESH_INITIAL_DELAY_MS` | `1800000` (30 minutes) | Delay before the first scheduled refresh. |
| `FAIRE_REPOSITORY_INDEX_WORKSPACE_ROOT` | `workspaces/repository-index`; Compose sets `/workspace/repository-index` | Local clone workspace used while building indexes. |
| `FAIRE_REPOSITORY_INDEX_OPENAI_API_BASE_URL` | `https://api.openai.com/v1` | Base URL of the embeddings-compatible API. |
| `OPENAI_API_KEY` | `<empty>` | API key for embedding creation. Indexing is skipped when it is absent. |
| `FAIRE_REPOSITORY_INDEX_DISCOVER_REPOSITORIES` | `true` | Discovers accessible repositories through the selected Git provider. When false, uses only the statically configured repository list. |
| `FAIRE_REPOSITORY_INDEX_INCLUDE_ARCHIVED_REPOSITORIES` | `false` | Includes archived GitHub/GitLab repositories in discovery. |
| `FAIRE_REPOSITORY_INDEX_REPOSITORIES_PER_PAGE` | `100` | Provider discovery page size; provider clients cap it at 100. |
| `FAIRE_REPOSITORY_INDEX_MAX_DISCOVERED_REPOSITORIES` | `100` | Maximum repositories retained from provider discovery. |
| `FAIRE_REPOSITORY_INDEX_REPOSITORY_ALLOWLIST` | `<empty>` | Comma-separated repository keys, names, provider IDs, or exact clone URLs permitted from automatic discovery. Empty denies every discovered repository unless it also appears in the static repository list. |
| `FAIRE_REPOSITORY_INDEX_FILE_ALLOWLIST` | Common metadata and source paths | Comma-separated glob patterns eligible for indexing. A file must also be a supported metadata or source type. |
| `FAIRE_REPOSITORY_INDEX_FILE_DENYLIST` | Credential and private-key paths | Comma-separated glob patterns that always override the file allowlist. Symlinks are also always excluded. |
| `FAIRE_REPOSITORY_INDEX_EMBEDDING_MODEL` | `text-embedding-3-small` | Embedding model used for source chunks and routing queries. |
| `FAIRE_REPOSITORY_INDEX_EMBEDDING_DIMENSIONS` | `1536` | Requested embedding dimensions. Only `1536` is accepted because PostgreSQL uses `vector(1536)`; any other value stops application startup. |
| `FAIRE_REPOSITORY_INDEX_EMBEDDING_BATCH_SIZE` | `50` | Maximum source chunks sent in one embeddings request. Every batch is validated before persistence. |
| `FAIRE_REPOSITORY_INDEX_MAX_FILE_BYTES` | `200000` | Maximum source file size eligible for indexing. |
| `FAIRE_REPOSITORY_INDEX_MAX_CHUNK_CHARS` | `6000` | Maximum characters in one source chunk. |
| `FAIRE_REPOSITORY_INDEX_MAX_CHUNKS_PER_REPOSITORY` | `300` | Maximum source chunks stored for one repository generation. |
| `FAIRE_REPOSITORY_INDEX_MAX_SOURCE_FILES_PER_REPOSITORY` | `200` | Maximum eligible source files read from one repository. |

Static repositories are explicit index permissions and can be supplied with consecutive zero-based indexed variables. When automatic discovery is disabled, only these repositories are considered:

| Variable pattern | Purpose |
| --- | --- |
| `FAIRE_REPOSITORY_INDEX_REPOSITORIES_0_KEY` | Stable unique key for repository entry 0. |
| `FAIRE_REPOSITORY_INDEX_REPOSITORIES_0_NAME` | Human-readable repository name. |
| `FAIRE_REPOSITORY_INDEX_REPOSITORIES_0_URL` | HTTPS clone URL. |
| `FAIRE_REPOSITORY_INDEX_REPOSITORIES_0_REPOSITORY_ID` | Provider repository ID. |
| `FAIRE_REPOSITORY_INDEX_REPOSITORIES_0_DESCRIPTION` | Optional description used as repository metadata. |

Use `_1_`, `_2_`, and so on for additional repositories.

### Internal runner contract

The following variables belong to `scripts/run-agent.sh`. Normal application deployments should use the application variables above; the Java service generates or forwards these phase-specific values and clears secrets from phases that do not need them.

| Variable | Default/source | Purpose |
| --- | --- | --- |
| `GIT_RUN_ID` | generated UUID | Correlates prepare, agent, validation, and publish workspaces. |
| `FAIRE_AI_AGENT` | runner configuration | Selects which CLI the `agent` phase runs. Forwarded to the prepare and agent phases; both refuse to run without it. |
| `GIT_PROVIDER` | selected provider | Selects Git credential prompt behavior inside credential-bearing phases. |
| `GIT_TOKEN` | selected provider token | Available only while cloning or publishing. |
| `GIT_USERNAME` | provider-specific | `x-access-token` for GitHub or `oauth2` for GitLab. |
| `GIT_REPOSITORY_URL` | resolved repository | Clone URL for prepare. |
| `GIT_TARGET_BRANCH` | resolved/default branch | Requested base branch for prepare. |
| `GIT_BRANCH_NAME` | generated branch | Branch created in prepare and pushed in publish. |
| `GIT_USER_NAME` | runner configuration | Commit author name used in publish. |
| `GIT_USER_EMAIL` | runner configuration | Commit author email used in publish. |
| `CODEX_MODEL` | runner configuration | Internal form of `FAIRE_CODEX_MODEL` passed only to the agent phase when `FAIRE_AI_AGENT=codex`. |
| `CLAUDE_MODEL` | runner configuration | Internal form of `FAIRE_CLAUDE_MODEL` passed only to the agent phase when `FAIRE_AI_AGENT=claude`. |
| `FAIRE_CLAUDE_AUTH_MODE` | runner configuration | Forwarded to the prepare phase when `FAIRE_AI_AGENT=claude`, so the script can record the resolved mode. Claude's credential never reaches prepare, so the mode cannot be inferred from a present credential the way Codex's is. |
| `CLAUDE_CODE_OAUTH_TOKEN` | runner configuration | Passed to the agent phase only when `FAIRE_AI_AGENT=claude` and `FAIRE_CLAUDE_AUTH_MODE=access-token`. Blanked in every other phase and mode. |
| `ANTHROPIC_API_KEY` | runner configuration | Passed to the agent phase only when `FAIRE_AI_AGENT=claude` and `FAIRE_CLAUDE_AUTH_MODE=api-key`. Blanked in every other phase and mode. |
| `AGENT_WORKSPACE_ROOT` | `/workspace` | Script-side shared workspace root. Changing the Java runner path also requires a matching runner mount/path. |
| `CODEX_HOST_HOME` | `/root/.codex` | Shared Codex cache location inside the runner container. |
| `CLAUDE_HOST_HOME` | `/root/.claude` | Checked to refuse execution if a shared Claude login is mounted. Claude has no cache mode, so nothing is read from it. |
| `MAX_CHANGED_FILES` | `100` | Script validation limit for changed file count. This is a direct-script setting and is not forwarded from the application. |
| `MAX_CHANGED_FILE_BYTES` | `2097152` | Script validation limit for one changed file. This is a direct-script setting and is not forwarded from the application. |
| `MAX_TOTAL_CHANGED_BYTES` | `5242880` | Script validation limit for the complete change set. This is a direct-script setting and is not forwarded from the application. |

## Verification

Run the unit test suite with:

```bash
mvn test
```

Check the running application with:

```bash
curl -fsS http://localhost:8080/actuator/health
```
