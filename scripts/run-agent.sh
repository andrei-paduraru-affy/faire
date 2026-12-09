#!/bin/bash
set -euo pipefail

log() {
  printf '[%s] [run-agent:%s] %s\n' "$(date -u +"%Y-%m-%dT%H:%M:%SZ")" "${PHASE:-unknown}" "$*" >&2
}

sanitize_url() {
  printf '%s' "$1" | sed -E 's#(https?://)[^/@]+@#\1***@#'
}

require_git_provider() {
  case "${GIT_PROVIDER:-}" in
    gitlab|github) ;;
    *)
      log "Unsupported or missing Git provider"
      exit 22
      ;;
  esac
}

require_git_credentials() {
  : "${GIT_TOKEN:?GIT_TOKEN is required for this phase}"
  : "${GIT_USERNAME:?GIT_USERNAME is required for this phase}"
}

create_git_askpass() {
  require_git_credentials
  printf '%s\n' \
    '#!/bin/sh' \
    'case "$1" in' \
    '  *Username*) printf "%s\\n" "$GIT_USERNAME" ;;' \
    '  *Password*) printf "%s\\n" "$GIT_TOKEN" ;;' \
    'esac' > "${GIT_ASKPASS_SCRIPT}"
  chmod 700 "${GIT_ASKPASS_SCRIPT}"
  export GIT_ASKPASS="${GIT_ASKPASS_SCRIPT}"
  export GIT_TERMINAL_PROMPT=0
}

remove_git_askpass() {
  rm -f "${GIT_ASKPASS_SCRIPT}"
}

require_repository() {
  if [ ! -d "${REPO_DIR}/.git" ]; then
    log "Prepared repository is missing"
    exit 25
  fi
}

read_target_branch() {
  if [ ! -s "${TARGET_BRANCH_FILE}" ]; then
    log "Prepared target branch metadata is missing"
    exit 25
  fi
  TARGET_BRANCH="$(<"${TARGET_BRANCH_FILE}")"
}

record_git_metadata() {
  git rev-parse HEAD > "${BASE_COMMIT_FILE}"
  git hash-object .git/config > "${GIT_CONFIG_HASH_FILE}"
  chmod 600 "${BASE_COMMIT_FILE}" "${GIT_CONFIG_HASH_FILE}"
}

verify_git_metadata() {
  if [ ! -s "${BASE_COMMIT_FILE}" ] || [ ! -s "${GIT_CONFIG_HASH_FILE}" ]; then
    log "Trusted Git metadata is missing"
    exit 30
  fi
  if [ "$(git rev-parse HEAD)" != "$(<"${BASE_COMMIT_FILE}")" ]; then
    log "Validation rejected a repository history change"
    exit 30
  fi
  if [ "$(git hash-object .git/config)" != "$(<"${GIT_CONFIG_HASH_FILE}")" ]; then
    log "Validation rejected a Git configuration change"
    exit 30
  fi
  if ! git diff --cached --quiet; then
    log "Validation rejected changes staged by the agent"
    exit 30
  fi
  if find . -mindepth 2 -name .git -print -quit | grep -q .; then
    log "Validation rejected a nested Git repository"
    exit 30
  fi
}

collect_changed_files() {
  mapfile -d '' -t CHANGED_FILES < <(
    {
      git diff --name-only -z HEAD
      git ls-files --others --exclude-standard -z
    } | sort -zu
  )
}

validate_path() {
  local path="$1"
  case "${path}" in
    /*|../*|*/../*|*/..)
      log "Validation rejected an unsafe changed path"
      exit 31
      ;;
    .env|.env.*|*/.env|*/.env.*|.codex/*|*/.codex/*|.claude/*|*/.claude/*|auth.json|*/auth.json|.credentials.json|*/.credentials.json|*.pem|*.key|*.p12|*.pfx|*/id_rsa|*/id_ed25519)
      log "Validation rejected forbidden file path=$(printf '%q' "${path}")"
      exit 31
      ;;
  esac
}

contains_secret() {
  local path="$1"
  LC_ALL=C grep -Eiq \
    -- '-----BEGIN (RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----|github_pat_[A-Za-z0-9_]{20,}|gh[pousr]_[A-Za-z0-9]{20,}|glpat-[A-Za-z0-9_-]{20,}|xox[baprs]-[A-Za-z0-9-]{10,}|sk-ant-[A-Za-z0-9_-]{20,}|sk-(proj-)?[A-Za-z0-9_-]{20,}|AKIA[0-9A-Z]{16}' \
    "${path}"
}

run_agent_command() {
  # Agent stdout/stderr is discarded by default: it is attacker-influenceable content that
  # would otherwise reach Slack through the trusted diagnostic channel. Set
  # FAIRE_AGENT_DEBUG=true to surface a bounded, credential-scrubbed tail when a run fails.
  local agent_name="$1"
  shift
  local agent_log
  local status=0
  agent_log="$(mktemp)"
  "$@" > "${agent_log}" 2>&1 </dev/null || status=$?
  if [ "${status}" -ne 0 ]; then
    log "${agent_name} execution failed; diagnostic output suppressed"
    if [ "${FAIRE_AGENT_DEBUG:-}" = "true" ]; then
      log "${agent_name} diagnostic (FAIRE_AGENT_DEBUG): $(tail -c 1500 "${agent_log}" \
        | LC_ALL=C sed -E 's/(sk-ant-|sk-proj-|sk-|glpat-|github_pat_|gh[pousr]_|xox[baprs]-)[A-Za-z0-9_-]+/\1REDACTED/g' \
        | tr '\n' ' ')"
    fi
    rm -f "${agent_log}"
    return 1
  fi
  rm -f "${agent_log}"
  return 0
}

calculate_fingerprint() {
  local fingerprint_input
  local fingerprint
  local path
  fingerprint_input="$(mktemp)"

  collect_changed_files
  for path in "${CHANGED_FILES[@]}"; do
    printf '%s\0' "${path}" >> "${fingerprint_input}"
    if [ -L "${path}" ]; then
      printf 'symlink\0%s\n' "$(readlink "${path}")" >> "${fingerprint_input}"
    elif [ -f "${path}" ]; then
      if [ -x "${path}" ]; then
        printf 'executable\0' >> "${fingerprint_input}"
      else
        printf 'regular\0' >> "${fingerprint_input}"
      fi
      sha256sum -- "${path}" | cut -d ' ' -f 1 >> "${fingerprint_input}"
    elif [ -e "${path}" ]; then
      printf 'other\n' >> "${fingerprint_input}"
    else
      printf 'deleted\n' >> "${fingerprint_input}"
    fi
  done

  fingerprint="$(sha256sum "${fingerprint_input}" | cut -d ' ' -f 1)"
  rm -f "${fingerprint_input}"
  printf '%s\n' "${fingerprint}"
}

persist_codex_auth() {
  local runner_auth="${RUNNER_CODEX_HOME}/auth.json"
  local shared_auth="${CODEX_HOST_HOME}/auth.json"
  local temporary_auth="${shared_auth}.${RUN_ID}.tmp"

  if [ ! -f "${runner_auth}" ]; then
    return
  fi

  mkdir -p "${CODEX_HOST_HOME}"
  install -m 600 "${runner_auth}" "${temporary_auth}"
  mv "${temporary_auth}" "${shared_auth}"
}

finalize_agent_auth() {
  # Only Codex has a shared-login mode whose refreshed credential must be written back.
  if [ "${AI_AGENT}" = "codex" ] && [ "${AGENT_AUTH_MODE:-cache}" = "cache" ]; then
    persist_codex_auth
  fi
  rm -rf "${RUNNER_CODEX_HOME}" "${RUNNER_CLAUDE_HOME}"
  rm -f "${AGENT_AUTH_MODE_FILE}"
}

prepare_agent_auth() {
  case "${AI_AGENT}" in
    codex) prepare_codex_auth ;;
    claude) prepare_claude_auth ;;
  esac
}

prepare_claude_auth() {
  # Claude Code has no pre-authentication command: both of its credentials are consumed
  # straight from the environment during the agent phase. Neither reaches this phase, so the
  # mode is forwarded explicitly rather than inferred from a present credential.
  local auth_mode="${FAIRE_CLAUDE_AUTH_MODE:-access-token}"

  case "${auth_mode}" in
    access-token|api-key) ;;
    *)
      log "FAIRE_CLAUDE_AUTH_MODE must be access-token or api-key"
      exit 28
      ;;
  esac

  printf '%s\n' "${auth_mode}" > "${AGENT_AUTH_MODE_FILE}"
  chmod 600 "${AGENT_AUTH_MODE_FILE}"
}

prepare_codex_auth() {
  local access_token="${CODEX_ACCESS_TOKEN:-}"
  local api_key="${OPENAI_API_KEY:-}"
  local auth_mode=""
  local login_option=""
  local credential=""

  if [ -n "${access_token}" ] && [ -n "${api_key}" ]; then
    unset CODEX_ACCESS_TOKEN OPENAI_API_KEY access_token api_key
    log "Codex authentication is ambiguous; configure only one explicit credential"
    exit 28
  fi
  if [ -z "${access_token}" ] && [ -z "${api_key}" ]; then
    printf 'cache\n' > "${AGENT_AUTH_MODE_FILE}"
    chmod 600 "${AGENT_AUTH_MODE_FILE}"
    return
  fi
  if [ -n "${access_token}" ]; then
    auth_mode="access-token"
    login_option="--with-access-token"
    credential="${access_token}"
  else
    auth_mode="api-key"
    login_option="--with-api-key"
    credential="${api_key}"
  fi
  unset CODEX_ACCESS_TOKEN OPENAI_API_KEY access_token api_key

  mkdir -p "${RUNNER_CODEX_HOME}"
  if ! printf '%s' "${credential}" \
    | env -u GIT_TOKEN -u GIT_USERNAME -u GITLAB_TOKEN -u GITHUB_TOKEN \
      HOME="${RUNNER_HOME}" CODEX_HOME="${RUNNER_CODEX_HOME}" \
      codex login "${login_option}" > /dev/null 2>&1; then
    unset credential
    rm -rf "${RUNNER_CODEX_HOME}"
    log "Codex ${auth_mode} authentication failed; diagnostic output suppressed"
    exit 26
  fi
  unset credential
  if ! env -u GIT_TOKEN -u GIT_USERNAME -u GITLAB_TOKEN -u GITHUB_TOKEN \
    HOME="${RUNNER_HOME}" CODEX_HOME="${RUNNER_CODEX_HOME}" \
    codex login status > /dev/null 2>&1; then
    rm -rf "${RUNNER_CODEX_HOME}"
    log "Codex ${auth_mode} authentication could not be verified"
    exit 26
  fi
  printf '%s\n' "${auth_mode}" > "${AGENT_AUTH_MODE_FILE}"
  chmod 600 "${AGENT_AUTH_MODE_FILE}"
}

prepare_phase() {
  require_git_provider
  require_git_credentials
  : "${GIT_REPOSITORY_URL:?GIT_REPOSITORY_URL is required}"
  : "${GIT_BRANCH_NAME:?GIT_BRANCH_NAME is required}"

  local repository_url="${GIT_REPOSITORY_URL}"
  local target_branch="${GIT_TARGET_BRANCH:-}"
  local branch_name="${GIT_BRANCH_NAME}"
  local safe_repository_url
  safe_repository_url="$(sanitize_url "${repository_url}")"
  if [[ "${repository_url}" =~ ^https?://[^/]+@ ]]; then
    log "Repository URLs containing embedded credentials are not allowed"
    exit 22
  fi

  log "Preparing workspace runId=${RUN_ID} branch=${branch_name} repository=${safe_repository_url}"
  rm -rf "${WORKSPACE_DIR}"
  mkdir -p "${WORKSPACE_DIR}"
  prepare_agent_auth
  create_git_askpass
  trap remove_git_askpass EXIT

  git clone --quiet "${repository_url}" "${REPO_DIR}"
  cd "${REPO_DIR}"

  if [ -z "${target_branch}" ]; then
    target_branch="$(git remote show origin | sed -n 's/.*HEAD branch: //p' | head -n 1)"
    if [ -z "${target_branch}" ]; then
      target_branch="$(git symbolic-ref --quiet --short refs/remotes/origin/HEAD | sed 's#^origin/##')"
    fi
  fi
  if [ -z "${target_branch}" ]; then
    log "Unable to determine repository default branch"
    exit 24
  fi

  git fetch --quiet origin "${target_branch}"
  git checkout --quiet -b "${branch_name}" "origin/${target_branch}"
  record_git_metadata
  printf '%s\n' "${target_branch}" > "${TARGET_BRANCH_FILE}"
  chmod 600 "${TARGET_BRANCH_FILE}"
  log "Repository prepared targetBranch=${target_branch} currentCommit=$(git rev-parse --short HEAD)"
}

agent_phase() {
  local task="${1:?task is required for the agent phase}"

  # Each agent's default is its own subscription mode: Codex reads a shared login cache,
  # Claude reads a long-lived token from the environment.
  case "${AI_AGENT}" in
    codex) AGENT_AUTH_MODE="cache" ;;
    claude) AGENT_AUTH_MODE="access-token" ;;
  esac
  if [ -s "${AGENT_AUTH_MODE_FILE}" ]; then
    AGENT_AUTH_MODE="$(<"${AGENT_AUTH_MODE_FILE}")"
  fi
  case "${AI_AGENT}:${AGENT_AUTH_MODE}" in
    codex:cache|codex:access-token|codex:api-key|claude:access-token|claude:api-key) ;;
    *)
      log "Invalid agent authentication mode metadata"
      exit 28
      ;;
  esac

  local -a sensitive_names=(
    GIT_TOKEN GIT_USERNAME GITLAB_TOKEN GITHUB_TOKEN CODEX_ACCESS_TOKEN OPENAI_API_KEY
    SLACK_BOT_TOKEN SLACK_APP_TOKEN SLACK_USER_TOKEN
  )
  # Claude Code has no pre-authentication step, so it reads its credential from the
  # environment at execution time. Exactly one credential is legitimately present here, and
  # only the one the selected mode requires; the other is still treated as sensitive.
  local claude_credential=""
  if [ "${AI_AGENT}" = "claude" ]; then
    case "${AGENT_AUTH_MODE}" in
      access-token) claude_credential="CLAUDE_CODE_OAUTH_TOKEN" ;;
      api-key) claude_credential="ANTHROPIC_API_KEY" ;;
    esac
  fi
  local claude_name
  for claude_name in CLAUDE_CODE_OAUTH_TOKEN ANTHROPIC_API_KEY; do
    if [ "${claude_name}" != "${claude_credential}" ]; then
      sensitive_names+=("${claude_name}")
    fi
  done
  local sensitive_name
  for sensitive_name in "${sensitive_names[@]}"; do
    if [ -n "${!sensitive_name:-}" ]; then
      log "Refusing to start the agent because a sensitive environment variable is present name=${sensitive_name}"
      exit 27
    fi
  done

  require_repository
  read_target_branch
  cd "${REPO_DIR}"

  case "${AI_AGENT}" in
    codex) run_codex "${task}" ;;
    claude) run_claude "${task}" ;;
  esac
}

run_codex() {
  local task="$1"

  log "Preparing isolated Codex home authMode=${AGENT_AUTH_MODE}"
  mkdir -p "${RUNNER_CODEX_HOME}"
  if [ "${AGENT_AUTH_MODE}" = "cache" ]; then
    if [ -d "${CODEX_HOST_HOME}" ]; then
      find "${CODEX_HOST_HOME}" -mindepth 1 -maxdepth 1 ! -name tmp -exec cp -a {} "${RUNNER_CODEX_HOME}/" \;
    fi
  elif [ -f "${CODEX_HOST_HOME}/auth.json" ]; then
    log "Explicit Codex authentication cannot run while the shared login cache is mounted"
    exit 28
  elif [ ! -f "${RUNNER_CODEX_HOME}/auth.json" ]; then
    log "Prepared Codex credential is missing"
    exit 26
  fi
  rm -rf "${RUNNER_CODEX_HOME}/tmp"
  mkdir -p "${RUNNER_CODEX_HOME}/tmp"
  export HOME="${RUNNER_HOME}"
  export CODEX_HOME="${RUNNER_CODEX_HOME}"
  trap finalize_agent_auth EXIT

  if [ "${AGENT_AUTH_MODE}" != "cache" ]; then
    if ! codex login status > /dev/null 2>&1; then
      log "Codex ${AGENT_AUTH_MODE} authentication could not be verified"
      exit 26
    fi
  else
    local login_status=""
    if ! login_status="$(codex -c 'forced_login_method="chatgpt"' login status 2>&1 | head -c 4096)"; then
      log "Codex ChatGPT authentication is required. Run: docker compose run --rm runner codex login --device-auth"
      exit 26
    fi
    if [[ "${login_status}" != *"Logged in using ChatGPT"* ]]; then
      log "Codex runner requires ChatGPT subscription authentication"
      exit 26
    fi
  fi

  local -a codex_command=(codex)
  if [ "${AGENT_AUTH_MODE}" = "cache" ]; then
    codex_command+=(-c 'forced_login_method="chatgpt"')
  fi
  codex_command+=(-c 'sandbox_workspace_write.network_access=false')
  if [ -n "${CODEX_MODEL:-}" ]; then
    codex_command+=(--model "${CODEX_MODEL}")
  fi
  codex_command+=(exec --sandbox workspace-write "${task}")

  log "Running Codex authMode=${AGENT_AUTH_MODE} model=${CODEX_MODEL:-<codex-default>} taskChars=${#task} targetBranch=${TARGET_BRANCH}"
  if ! run_agent_command Codex "${codex_command[@]}"; then
    exit 23
  fi
  log "Codex execution finished"
}

run_claude() {
  local task="$1"

  log "Preparing isolated Claude home authMode=${AGENT_AUTH_MODE}"
  # Both Claude modes authenticate from the environment, so the config directory always starts
  # empty. A mounted interactive login must never be consulted: it would outrank nothing in the
  # precedence order but would still be a shared credential this runner has no business using.
  if [ -f "${CLAUDE_HOST_HOME}/.credentials.json" ]; then
    log "Claude authentication cannot run while a shared login cache is mounted"
    exit 28
  fi
  rm -rf "${RUNNER_CLAUDE_HOME}"
  mkdir -p "${RUNNER_CLAUDE_HOME}/tmp"
  export HOME="${RUNNER_HOME}"
  export CLAUDE_CONFIG_DIR="${RUNNER_CLAUDE_HOME}"
  trap finalize_agent_auth EXIT

  case "${AGENT_AUTH_MODE}" in
    access-token)
      if [ -z "${CLAUDE_CODE_OAUTH_TOKEN:-}" ]; then
        log "Prepared Claude credential is missing"
        exit 26
      fi
      ;;
    api-key)
      if [ -z "${ANTHROPIC_API_KEY:-}" ]; then
        log "Prepared Claude credential is missing"
        exit 26
      fi
      ;;
  esac

  # --safe-mode disables the repository's own CLAUDE.md, hooks, MCP servers, skills and
  # plugins, so a cloned repository cannot execute code inside the runner. Unlike --bare it
  # leaves authentication working, which cache mode depends on.
  local -a claude_command=(claude --safe-mode --permission-mode acceptEdits)
  if [ -n "${CLAUDE_MODEL:-}" ]; then
    claude_command+=(--model "${CLAUDE_MODEL}")
  fi
  claude_command+=(-p "${task}")

  log "Running Claude authMode=${AGENT_AUTH_MODE} model=${CLAUDE_MODEL:-<claude-default>} taskChars=${#task} targetBranch=${TARGET_BRANCH}"
  if ! run_agent_command Claude "${claude_command[@]}"; then
    exit 23
  fi
  log "Claude execution finished"
}

validate_phase() {
  require_repository
  cd "${REPO_DIR}"
  verify_git_metadata
  collect_changed_files

  if [ "${#CHANGED_FILES[@]}" -eq 0 ]; then
    log "Runner completed without making any changes"
    exit 20
  fi
  if [ "${#CHANGED_FILES[@]}" -gt "${MAX_CHANGED_FILES}" ]; then
    log "Validation rejected too many changed files count=${#CHANGED_FILES[@]} limit=${MAX_CHANGED_FILES}"
    exit 31
  fi

  local total_bytes=0
  local path
  for path in "${CHANGED_FILES[@]}"; do
    validate_path "${path}"
    if [ ! -e "${path}" ]; then
      continue
    fi
    if [ -L "${path}" ]; then
      log "Validation rejected symbolic link path=$(printf '%q' "${path}")"
      exit 31
    fi
    if [ ! -f "${path}" ]; then
      log "Validation rejected non-regular file path=$(printf '%q' "${path}")"
      exit 31
    fi

    local file_bytes
    file_bytes="$(wc -c < "${path}" | tr -d ' ')"
    total_bytes=$((total_bytes + file_bytes))
    if [ "${file_bytes}" -gt "${MAX_CHANGED_FILE_BYTES}" ]; then
      log "Validation rejected oversized file path=$(printf '%q' "${path}") bytes=${file_bytes}"
      exit 31
    fi
    if [ -s "${path}" ] && ! LC_ALL=C grep -Iq . "${path}"; then
      log "Validation rejected binary file path=$(printf '%q' "${path}")"
      exit 31
    fi
    if contains_secret "${path}"; then
      log "Validation rejected potential secret path=$(printf '%q' "${path}")"
      exit 32
    fi
  done

  if [ "${total_bytes}" -gt "${MAX_TOTAL_CHANGED_BYTES}" ]; then
    log "Validation rejected oversized change set bytes=${total_bytes} limit=${MAX_TOTAL_CHANGED_BYTES}"
    exit 31
  fi
  if ! git diff --check HEAD --; then
    log "Validation rejected malformed diff"
    exit 31
  fi

  calculate_fingerprint > "${VALIDATION_FILE}"
  chmod 600 "${VALIDATION_FILE}"
  log "Changes validated changedFiles=${#CHANGED_FILES[@]} changedBytes=${total_bytes}"
}

publish_phase() {
  require_git_provider
  require_git_credentials
  : "${GIT_BRANCH_NAME:?GIT_BRANCH_NAME is required}"
  require_repository
  read_target_branch
  if [ ! -s "${VALIDATION_FILE}" ]; then
    log "Validation marker is missing"
    exit 33
  fi

  cd "${REPO_DIR}"
  local expected_fingerprint
  local current_fingerprint
  expected_fingerprint="$(<"${VALIDATION_FILE}")"
  current_fingerprint="$(calculate_fingerprint)"
  if [ "${expected_fingerprint}" != "${current_fingerprint}" ]; then
    log "Repository changed after validation; refusing to publish"
    exit 33
  fi

  create_git_askpass
  trap remove_git_askpass EXIT
  git config user.email "${GIT_USER_EMAIL:-agent@faiare.dev}"
  git config user.name "${GIT_USER_NAME:-fAIre Agent}"
  git -c core.hooksPath=/dev/null add --all -- .
  if git diff --cached --quiet; then
    log "No staged changes remain after validation"
    exit 20
  fi
  git diff --cached --check
  git -c core.hooksPath=/dev/null -c commit.gpgSign=false commit --quiet -m "AI generated change"
  git -c core.hooksPath=/dev/null push --quiet origin "${GIT_BRANCH_NAME}"
  log "Branch published branch=${GIT_BRANCH_NAME} commit=$(git rev-parse --short HEAD)"
  printf 'TARGET_BRANCH=%s\n' "${TARGET_BRANCH}"
}

PHASE="${1:?runner phase is required}"
shift
RUN_ID="${GIT_RUN_ID:?GIT_RUN_ID is required}"
if [[ ! "${RUN_ID}" =~ ^[a-zA-Z0-9-]+$ ]]; then
  log "Invalid run ID"
  exit 25
fi

WORKSPACE_ROOT="${AGENT_WORKSPACE_ROOT:-/workspace}"
WORKSPACE_DIR="${WORKSPACE_ROOT}/${RUN_ID}"
REPO_DIR="${WORKSPACE_DIR}/repo"
CODEX_HOST_HOME="${CODEX_HOST_HOME:-/root/.codex}"
CLAUDE_HOST_HOME="${CLAUDE_HOST_HOME:-/root/.claude}"
RUNNER_HOME="${WORKSPACE_DIR}/home"
RUNNER_CODEX_HOME="${RUNNER_HOME}/.codex"
RUNNER_CLAUDE_HOME="${RUNNER_HOME}/.claude"
GIT_ASKPASS_SCRIPT="${WORKSPACE_DIR}/git-askpass-${PHASE}.sh"
TARGET_BRANCH_FILE="${WORKSPACE_DIR}/target-branch"
VALIDATION_FILE="${WORKSPACE_DIR}/validated-changes.sha256"
BASE_COMMIT_FILE="${WORKSPACE_DIR}/base-commit"
GIT_CONFIG_HASH_FILE="${WORKSPACE_DIR}/git-config.sha256"
AGENT_AUTH_MODE_FILE="${WORKSPACE_DIR}/agent-auth-mode"
MAX_CHANGED_FILES="${MAX_CHANGED_FILES:-100}"
MAX_CHANGED_FILE_BYTES="${MAX_CHANGED_FILE_BYTES:-2097152}"
MAX_TOTAL_CHANGED_BYTES="${MAX_TOTAL_CHANGED_BYTES:-5242880}"

case "${PHASE}" in
  prepare|agent)
    AI_AGENT="${FAIRE_AI_AGENT:-}"
    case "${AI_AGENT}" in
      codex|claude) ;;
      *)
        log "FAIRE_AI_AGENT must be codex or claude"
        exit 22
        ;;
    esac
    ;;
esac

case "${PHASE}" in
  prepare) prepare_phase ;;
  agent) agent_phase "$@" ;;
  validate) validate_phase ;;
  publish) publish_phase ;;
  *)
    log "Unknown runner phase"
    exit 22
    ;;
esac
