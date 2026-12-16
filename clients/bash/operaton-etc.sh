#!/usr/bin/env bash
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# operaton-etc.sh - external task client for Operaton in Bash.
#
# Source this file, subscribe handlers to topics and run the worker:
#
#   source operaton-etc.sh
#   etc_subscribe credit-check ./handlers/credit-check.sh --vars customerId,amount
#   etc_run
#
# A handler is an executable file or a Bash function. It gets the locked task as JSON on stdin
# (and in the file "$ETC_TASK_FILE"), reads variables with etc_var, sets variables with etc_set,
# and ends in one of these ways:
#
#   exit status 0                    the task is completed with the variables set
#   etc_bpmn_error CODE [MESSAGE]    a BPMN error is raised (with the variables set)
#   etc_fail MESSAGE [DETAILS] [RETRIES] [RETRY_TIMEOUT_MS]
#                                    a failure is reported with explicit retries
#   etc_unlock                       the task is unlocked and returned to the engine
#   any other exit status            a failure is reported: the last lines of the handler's
#                                    stderr become the error details, retries count down
#
# Requirements: Bash 4.3 or newer, curl, jq. Configuration is read from ETC_* environment
# variables when etc_run starts (see README.md#configuration).
#
# Sourcing this file only defines functions and variables; it starts nothing.

# The client version; the release workflow rewrites this line.
ETC_VERSION="0.1.1-SNAPSHOT"

if [ -z "${BASH_VERSINFO:-}" ] || [ "${BASH_VERSINFO[0]}" -lt 4 ] ||
  { [ "${BASH_VERSINFO[0]}" -eq 4 ] && [ "${BASH_VERSINFO[1]}" -lt 3 ]; }; then
  echo "operaton-etc: Bash 4.3 or newer is required, this is ${BASH_VERSION:-not bash}" >&2
  # shellcheck disable=SC2317 # exit is reached when the file is executed instead of sourced
  return 1 2>/dev/null || exit 1
fi

# The absolute path of this library, exported so that handler scripts can `source "$ETC_LIB"`.
ETC_LIB="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/$(basename "${BASH_SOURCE[0]}")"
export ETC_LIB

# Subscriptions: topic -> handler, topic -> fetch-and-lock topic object (JSON), topic -> retries,
# topic -> retry timeout (ms). Filled by etc_subscribe.
declare -gA ETC__HANDLERS=()
declare -gA ETC__TOPICS=()
declare -gA ETC__RETRIES=()
declare -gA ETC__RETRY_TIMEOUTS=()
declare -ga ETC__TOPIC_ORDER=()

# ---------------------------------------------------------------------------------------------
# logging and small helpers
# ---------------------------------------------------------------------------------------------

etc__level_num() {
  case "$1" in
    debug) echo 10 ;; info) echo 20 ;; warn) echo 30 ;; error) echo 40 ;;
    *) echo "operaton-etc: unknown log level '$1' (debug, info, warn, error)" >&2; return 1 ;;
  esac
}

# etc_log LEVEL MESSAGE... - writes one line to stderr when LEVEL >= ETC_LOG_LEVEL (default info).
etc_log() {
  local level="$1"; shift
  local want have
  have="$(etc__level_num "$level")" || return 1
  want="$(etc__level_num "${ETC_LOG_LEVEL:-info}")" || return 1
  [ "$have" -ge "$want" ] || return 0
  printf '%s %-5s [operaton-etc] %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "${level^^}" "$*" >&2
}

etc__die() {
  etc_log error "$*"
  exit 1
}

# etc__require_uint NAME VALUE - VALUE must be a non-negative integer.
etc__require_uint() {
  # no leading zeros: Bash arithmetic reads 08 as an invalid octal number
  [[ "$2" =~ ^(0|[1-9][0-9]*)$ ]] || { etc_log error "$1 must be a non-negative integer without leading zeros, got '$2'"; return 1; }
}

# etc__ms_to_s MS - milliseconds as seconds for sleep (1500 -> 1.500).
etc__ms_to_s() {
  printf '%d.%03d' "$(($1 / 1000))" "$(($1 % 1000))"
}

# etc__split_csv "a,b,c" - prints a JSON array of the non-empty items.
etc__split_csv() {
  jq -cn --arg s "$1" '$s | split(",") | map(select(length > 0))'
}

# ---------------------------------------------------------------------------------------------
# configuration
# ---------------------------------------------------------------------------------------------

# etc__config - applies defaults to the ETC_* variables, validates them and exports them, so that
# handler processes (which source this file again) use the same engine. Credentials are exported
# to executable handlers only with ETC_HANDLER_CREDENTIALS=true (see etc__run_task).
etc__config() {
  : "${ETC_BASE_URL:=http://localhost:8080/engine-rest}"
  ETC_BASE_URL="${ETC_BASE_URL%/}"
  if [ -z "${ETC_WORKER_ID:-}" ]; then
    ETC_WORKER_ID="operaton-bash-$(hostname 2>/dev/null || echo host)-$(printf '%04x%04x' "$RANDOM" "$RANDOM")"
  fi
  : "${ETC_MAX_TASKS:=10}"
  : "${ETC_ASYNC_RESPONSE_TIMEOUT:=30000}"
  : "${ETC_POLL_INTERVAL:=1000}"
  : "${ETC_LOCK_DURATION:=30000}"
  : "${ETC_AUTO_EXTEND_LOCK:=true}"
  : "${ETC_USE_PRIORITY:=false}"
  : "${ETC_RETRIES:=3}"
  : "${ETC_RETRY_TIMEOUT:=0}"
  : "${ETC_BACKOFF_INITIAL:=500}"
  : "${ETC_BACKOFF_MAX:=60000}"
  : "${ETC_REQUEST_TIMEOUT:=30000}"
  : "${ETC_SHUTDOWN_TIMEOUT:=30000}"
  : "${ETC_MAX_RESPONSE_BYTES:=16777216}"
  : "${ETC_ERROR_DETAILS_BYTES:=4000}"
  : "${ETC_LOG_LEVEL:=info}"
  : "${ETC_REPORT_ATTEMPTS:=3}"
  : "${ETC_HANDLER_CREDENTIALS:=false}"

  local v
  for v in ETC_MAX_TASKS ETC_POLL_INTERVAL ETC_LOCK_DURATION ETC_RETRIES ETC_RETRY_TIMEOUT \
    ETC_BACKOFF_INITIAL ETC_BACKOFF_MAX ETC_REQUEST_TIMEOUT ETC_SHUTDOWN_TIMEOUT \
    ETC_MAX_RESPONSE_BYTES ETC_ERROR_DETAILS_BYTES ETC_REPORT_ATTEMPTS; do
    etc__require_uint "$v" "${!v}" || return 1
  done
  [[ "$ETC_ASYNC_RESPONSE_TIMEOUT" =~ ^(0|-?[1-9][0-9]*)$ ]] ||
    { etc_log error "ETC_ASYNC_RESPONSE_TIMEOUT must be an integer (ms; 0 or negative disables long polling), got '$ETC_ASYNC_RESPONSE_TIMEOUT'"; return 1; }
  [ "$ETC_MAX_TASKS" -ge 1 ] || { etc_log error "ETC_MAX_TASKS must be at least 1"; return 1; }
  [ "$ETC_LOCK_DURATION" -ge 1 ] || { etc_log error "ETC_LOCK_DURATION must be at least 1 ms"; return 1; }
  [ "$ETC_RETRIES" -ge 1 ] || { etc_log error "ETC_RETRIES is the number of attempts and must be at least 1"; return 1; }
  [ "$ETC_REQUEST_TIMEOUT" -ge 1 ] || { etc_log error "ETC_REQUEST_TIMEOUT must be at least 1 ms"; return 1; }
  [ "$ETC_REPORT_ATTEMPTS" -ge 1 ] || { etc_log error "ETC_REPORT_ATTEMPTS must be at least 1"; return 1; }
  [ "$ETC_BACKOFF_INITIAL" -ge 1 ] || { etc_log error "ETC_BACKOFF_INITIAL must be at least 1 ms"; return 1; }
  [ "$ETC_BACKOFF_MAX" -ge "$ETC_BACKOFF_INITIAL" ] ||
    { etc_log error "ETC_BACKOFF_MAX ($ETC_BACKOFF_MAX) must not be below ETC_BACKOFF_INITIAL ($ETC_BACKOFF_INITIAL)"; return 1; }
  case "$ETC_USE_PRIORITY" in true | false) ;; *) etc_log error "ETC_USE_PRIORITY must be true or false"; return 1 ;; esac
  case "$ETC_AUTO_EXTEND_LOCK" in true | false) ;; *) etc_log error "ETC_AUTO_EXTEND_LOCK must be true or false"; return 1 ;; esac
  case "$ETC_HANDLER_CREDENTIALS" in true | false) ;; *) etc_log error "ETC_HANDLER_CREDENTIALS must be true or false"; return 1 ;; esac
  etc__level_num "$ETC_LOG_LEVEL" >/dev/null || return 1
  if [ -n "${ETC_USERNAME:-}" ] && { [ -n "${ETC_BEARER_TOKEN:-}" ] || [ -n "${ETC_BEARER_TOKEN_CMD:-}" ]; }; then
    etc_log error "basic authentication (ETC_USERNAME) and bearer authentication (ETC_BEARER_TOKEN, ETC_BEARER_TOKEN_CMD) are mutually exclusive"
    return 1
  fi
  if [ -n "${ETC_BEARER_TOKEN:-}" ] && [ -n "${ETC_BEARER_TOKEN_CMD:-}" ]; then
    etc_log error "set ETC_BEARER_TOKEN or ETC_BEARER_TOKEN_CMD, not both"
    return 1
  fi
  if [ -n "${ETC_USERNAME:-}" ] && [ -z "${ETC_PASSWORD+x}" ]; then
    etc_log error "ETC_USERNAME is set but ETC_PASSWORD is not"
    return 1
  fi
  local tool
  for tool in curl jq pgrep; do
    command -v "$tool" >/dev/null || { etc_log error "$tool is required but not on PATH (curl, jq 1.7+, pgrep from procps)"; return 1; }
  done
  # jq 1.7 keeps integer literals as written; jq 1.6 turns large Long values into doubles
  local jqv
  jqv="$(jq --version 2>&1)" || { etc_log error "jq --version failed: $jqv"; return 1; }
  if [[ ! "$jqv" =~ ^jq-([0-9]+)\.([0-9]+) ]] ||
    [ "${BASH_REMATCH[1]}" -lt 1 ] || { [ "${BASH_REMATCH[1]}" -eq 1 ] && [ "${BASH_REMATCH[2]}" -lt 7 ]; }; then
    etc_log error "jq 1.7 or newer is required (older versions lose digits of large Long values), found '$jqv'"
    return 1
  fi

  export ETC_BASE_URL ETC_WORKER_ID ETC_MAX_TASKS ETC_ASYNC_RESPONSE_TIMEOUT ETC_POLL_INTERVAL \
    ETC_LOCK_DURATION ETC_AUTO_EXTEND_LOCK ETC_USE_PRIORITY ETC_RETRIES ETC_RETRY_TIMEOUT \
    ETC_BACKOFF_INITIAL ETC_BACKOFF_MAX ETC_REQUEST_TIMEOUT ETC_SHUTDOWN_TIMEOUT \
    ETC_MAX_RESPONSE_BYTES ETC_ERROR_DETAILS_BYTES ETC_LOG_LEVEL ETC_REPORT_ATTEMPTS ETC_HANDLER_CREDENTIALS
  # the credentials stay unexported: handler processes and the programs they start do not see
  # them unless ETC_HANDLER_CREDENTIALS=true (etc__run_task); a variable the caller exported
  # itself stays as the caller made it
}

# ---------------------------------------------------------------------------------------------
# HTTP
# ---------------------------------------------------------------------------------------------

# etc__curl_config - curl configuration with the credentials, read by curl from a pipe so that
# they never appear in the process list. Tracing (set -x) is switched off while the secrets are
# expanded, so that a traced worker or handler does not write them to its log.
etc__curl_config() {
  local xtrace=""
  case "$-" in *x*) xtrace=1; set +x ;; esac
  local rc=0
  etc__curl_config_untraced || rc=$?
  [ -z "$xtrace" ] || set -x
  return "$rc"
}

etc__curl_config_untraced() {
  local token
  if [ -n "${ETC_USERNAME:-}" ]; then
    etc__curl_line user "$ETC_USERNAME:${ETC_PASSWORD:-}" "ETC_USERNAME/ETC_PASSWORD"
  elif [ -n "${ETC_BEARER_TOKEN:-}" ]; then
    etc__curl_line header "Authorization: Bearer $ETC_BEARER_TOKEN" ETC_BEARER_TOKEN
  elif [ -n "${ETC_BEARER_TOKEN_CMD:-}" ]; then
    token="$(bash -c "$ETC_BEARER_TOKEN_CMD")" ||
      { etc_log error "ETC_BEARER_TOKEN_CMD failed"; return 1; }
    [ -n "$token" ] || { etc_log error "ETC_BEARER_TOKEN_CMD printed no token"; return 1; }
    etc__curl_line header "Authorization: Bearer $token" "the token of ETC_BEARER_TOKEN_CMD"
  fi
}

# etc__curl_line KEY VALUE SOURCE - one quoted curl config line. A line break in VALUE would end
# the line and start new curl options, so it is refused.
etc__curl_line() {
  case "$2" in
    *$'\n'* | *$'\r'*) etc_log error "$3 contains a line break; refusing to pass it to curl"; return 1 ;;
  esac
  local s="${2//\\/\\\\}"
  printf '%s = "%s"\n' "$1" "${s//\"/\\\"}"
}

# etc__uri_segment VALUE - VALUE percent-encoded for one URL path segment; "." and ".." and the
# empty value are refused (they would change the path).
etc__uri_segment() {
  case "$1" in
    "" | . | ..) etc_log error "refusing '$1' as a URL path segment"; return 1 ;;
  esac
  jq -rn --arg s "$1" '$s | @uri'
}

# etc_http METHOD PATH [BODY] [TIMEOUT_MS] - calls the REST API and prints the response body.
# BODY is JSON text, or @FILE to send the content of FILE (large payloads: a command-line
# argument is limited to 128 KiB on Linux and visible in the process list). A transport error, a
# status outside 2xx or an answer larger than ETC_MAX_RESPONSE_BYTES is logged (status, path and
# the engine's message) and returns 1. Tracing (set -x) is off inside, so that the credentials in
# curl's configuration are never traced.
etc_http() {
  local xtrace="" result=0
  case "$-" in *x*) xtrace=1; set +x ;; esac
  etc__http_untraced "$@" || result=$?
  [ -z "$xtrace" ] || set -x
  return "$result"
}

etc__http_untraced() {
  local method="$1" path="$2" body="${3:-}" timeout_ms="${4:-${ETC_REQUEST_TIMEOUT:-30000}}"
  local out status rc config tmp_body=""
  local max="${ETC_MAX_RESPONSE_BYTES:-16777216}"
  out="$(mktemp "${ETC__TMP:-${TMPDIR:-/tmp}}/operaton-etc.XXXXXX")" || { etc_log error "mktemp failed"; return 1; }
  config="$(etc__curl_config)" || { rm -f "$out"; return 1; }
  local -a args=(-sS -X "$method" -o "$out" -w '%{http_code}'
    --max-time "$(etc__ms_to_s "$timeout_ms")"
    --max-filesize "$max"
    -H 'Accept: application/json' -K -)
  if [ -n "$body" ]; then
    if [ "${body:0:1}" != "@" ]; then
      tmp_body="$(mktemp "${ETC__TMP:-${TMPDIR:-/tmp}}/operaton-etc.XXXXXX")" || { rm -f "$out"; etc_log error "mktemp failed"; return 1; }
      printf '%s' "$body" >"$tmp_body"
      body="@$tmp_body"
    fi
    args+=(-H 'Content-Type: application/json' --data-binary "$body")
  fi
  status="$(printf '%s' "$config" | curl "${args[@]}" "${ETC_BASE_URL:-http://localhost:8080/engine-rest}$path")" && rc=0 || rc=$?
  [ -z "$tmp_body" ] || rm -f "$tmp_body"
  if [ "$rc" -ne 0 ]; then
    etc_log error "$method $path failed: curl exit $rc$([ "$rc" -eq 63 ] && echo " (answer larger than ETC_MAX_RESPONSE_BYTES)")"
    rm -f "$out"
    return 1
  fi
  # curl before 8.4 does not stop an answer of unknown length (chunked) at --max-filesize
  local size
  size="$(wc -c <"$out" | tr -d ' ')"
  if [ "$size" -gt "$max" ]; then
    etc_log error "$method $path failed: answer of $size bytes is larger than ETC_MAX_RESPONSE_BYTES ($max)"
    rm -f "$out"
    return 1
  fi
  if [[ ! "$status" =~ ^2 ]]; then
    local msg
    msg="$(jq -r '.message // empty' "$out" 2>/dev/null || true)"
    [ -n "$msg" ] || msg="$(head -c 500 "$out")"
    etc_log error "$method $path failed: HTTP $status: $msg"
    rm -f "$out"
    return 1
  fi
  cat "$out"
  rm -f "$out"
}

# ---------------------------------------------------------------------------------------------
# subscriptions
# ---------------------------------------------------------------------------------------------

# etc_subscribe TOPIC HANDLER [OPTIONS] - registers HANDLER (a Bash function or an executable
# file) for TOPIC. Options:
#   --lock-duration MS                 lock duration for this topic (default ETC_LOCK_DURATION)
#   --vars a,b                         fetch only these variables (default: all)
#   --local-vars                       fetch only variables local to the task's execution
#   --business-key KEY                 only tasks of process instances with this business key
#   --process-definition-id ID         --process-definition-ids a,b
#   --process-definition-key KEY       --process-definition-keys a,b
#   --process-definition-version-tag TAG
#   --tenant-id ID                     --tenant-ids a,b      --without-tenant-id
#   --process-variable NAME=VALUE      only tasks whose process has this string variable value
#                                      (repeatable)
#   --deserialize-values               fetch serialized object variables deserialized
#   --include-extension-properties     fetch the activity's extension properties
#   --retries N                        attempts for this topic (default ETC_RETRIES)
#   --retry-timeout MS                 delay before a retry (default ETC_RETRY_TIMEOUT)
etc_subscribe() {
  [ $# -ge 2 ] || { etc_log error "usage: etc_subscribe TOPIC HANDLER [OPTIONS]"; return 1; }
  local topic="$1" handler="$2"; shift 2
  [ -n "$topic" ] || { etc_log error "etc_subscribe: the topic must not be empty"; return 1; }
  [ -z "${ETC__HANDLERS[$topic]+x}" ] || { etc_log error "etc_subscribe: topic '$topic' is already subscribed"; return 1; }
  if ! declare -F "$handler" >/dev/null && [ ! -x "$handler" ]; then
    etc_log error "etc_subscribe: handler '$handler' for topic '$topic' is neither a Bash function nor an executable file"
    return 1
  fi
  if ! declare -F "$handler" >/dev/null; then
    handler="$(cd "$(dirname "$handler")" && pwd)/$(basename "$handler")"
  fi

  local obj retries="" retry_timeout="" pvars='{}'
  obj="$(jq -cn --arg t "$topic" '{topicName: $t}')"
  while [ $# -gt 0 ]; do
    local opt="$1"
    case "$opt" in
      --local-vars) obj="$(jq -c '.localVariables = true' <<<"$obj")"; shift; continue ;;
      --without-tenant-id) obj="$(jq -c '.withoutTenantId = true' <<<"$obj")"; shift; continue ;;
      --deserialize-values) obj="$(jq -c '.deserializeValues = true' <<<"$obj")"; shift; continue ;;
      --include-extension-properties) obj="$(jq -c '.includeExtensionProperties = true' <<<"$obj")"; shift; continue ;;
    esac
    [ $# -ge 2 ] || { etc_log error "etc_subscribe $topic: option $opt needs a value"; return 1; }
    local val="$2"; shift 2
    case "$opt" in
      --lock-duration)
        etc__require_uint "--lock-duration" "$val" || return 1
        [ "$val" -ge 1 ] || { etc_log error "etc_subscribe $topic: --lock-duration must be at least 1 ms"; return 1; }
        obj="$(jq -c --argjson v "$val" '.lockDuration = $v' <<<"$obj")" ;;
      --vars) obj="$(jq -c --argjson v "$(etc__split_csv "$val")" '.variables = $v' <<<"$obj")" ;;
      --business-key) obj="$(jq -c --arg v "$val" '.businessKey = $v' <<<"$obj")" ;;
      --process-definition-id) obj="$(jq -c --arg v "$val" '.processDefinitionId = $v' <<<"$obj")" ;;
      --process-definition-ids) obj="$(jq -c --argjson v "$(etc__split_csv "$val")" '.processDefinitionIdIn = $v' <<<"$obj")" ;;
      --process-definition-key) obj="$(jq -c --arg v "$val" '.processDefinitionKey = $v' <<<"$obj")" ;;
      --process-definition-keys) obj="$(jq -c --argjson v "$(etc__split_csv "$val")" '.processDefinitionKeyIn = $v' <<<"$obj")" ;;
      --process-definition-version-tag) obj="$(jq -c --arg v "$val" '.processDefinitionVersionTag = $v' <<<"$obj")" ;;
      --tenant-id) obj="$(jq -c --arg v "$val" '.tenantIdIn = [$v]' <<<"$obj")" ;;
      --tenant-ids) obj="$(jq -c --argjson v "$(etc__split_csv "$val")" '.tenantIdIn = $v' <<<"$obj")" ;;
      --process-variable)
        [[ "$val" == *=* ]] || { etc_log error "etc_subscribe $topic: --process-variable expects NAME=VALUE, got '$val'"; return 1; }
        pvars="$(jq -c --arg k "${val%%=*}" --arg v "${val#*=}" '.[$k] = $v' <<<"$pvars")" ;;
      --retries)
        etc__require_uint "--retries" "$val" || return 1
        [ "$val" -ge 1 ] || { etc_log error "etc_subscribe $topic: --retries is the number of attempts and must be at least 1"; return 1; }
        retries="$val" ;;
      --retry-timeout) etc__require_uint "--retry-timeout" "$val" || return 1; retry_timeout="$val" ;;
      *) etc_log error "etc_subscribe $topic: unknown option '$opt'"; return 1 ;;
    esac
  done
  if [ "$pvars" != '{}' ]; then
    obj="$(jq -c --argjson v "$pvars" '.processVariables = $v' <<<"$obj")"
  fi
  ETC__HANDLERS[$topic]="$handler"
  ETC__TOPICS[$topic]="$obj"
  ETC__RETRIES[$topic]="$retries"
  ETC__RETRY_TIMEOUTS[$topic]="$retry_timeout"
  ETC__TOPIC_ORDER+=("$topic")
}

# etc__fetch_body MAX_TASKS - the fetch-and-lock request body for all subscriptions.
etc__fetch_body() {
  local topics='[]' t
  for t in "${ETC__TOPIC_ORDER[@]}"; do
    topics="$(jq -c --argjson o "${ETC__TOPICS[$t]}" --argjson d "$ETC_LOCK_DURATION" \
      '. + [{lockDuration: $d} + $o]' <<<"$topics")"
  done
  local async="$ETC_ASYNC_RESPONSE_TIMEOUT"
  jq -cn --arg w "$ETC_WORKER_ID" --argjson m "$1" --argjson p "$ETC_USE_PRIORITY" \
    --argjson a "$async" --argjson topics "$topics" \
    '{workerId: $w, maxTasks: $m, usePriority: $p, topics: $topics}
     + (if $a > 0 then {asyncResponseTimeout: $a} else {} end)'
}

# ---------------------------------------------------------------------------------------------
# handler API (called from inside a handler)
# ---------------------------------------------------------------------------------------------

etc__in_handler() {
  if [ -z "${ETC_TASK_FILE:-}" ] || [ ! -f "$ETC_TASK_FILE" ]; then
    etc_log error "$1 can only be called from a handler (ETC_TASK_FILE is not set)"
    return 1
  fi
}

# etc__handler_error MESSAGE - logs a misuse of the handler API and records it in the task's folder:
# the runtime then reports a failure instead of completing, also when the handler ignores the
# returned status (no set -e, or a call inside a command substitution).
etc__handler_error() {
  etc_log error "$*"
  [ -z "${ETC_TASK_DIR:-}" ] || printf '%s\n' "$*" >>"$ETC_TASK_DIR/errors"
}

# etc_task FIELD - prints a field of the locked task (id, topicName, businessKey,
# processInstanceId, processDefinitionKey, activityId, retries, priority, tenantId, ...);
# empty when the field is null.
etc_task() {
  etc__in_handler etc_task || return 1
  jq -r --arg f "$1" '.[$f] | if . == null then empty elif type == "object" or type == "array" then tojson else tostring end' "$ETC_TASK_FILE"
}

# etc_has_var NAME - true when the task carries variable NAME.
etc_has_var() {
  etc__in_handler etc_has_var || return 1
  jq -e --arg n "$1" '(.variables // {}) | has($n)' "$ETC_TASK_FILE" >/dev/null
}

# etc_var NAME - prints the value of variable NAME (Json and Object values as their serialized
# text, null as an empty string). A variable the task does not carry is an error.
etc_var() {
  etc__in_handler etc_var || return 1
  etc_has_var "$1" || { etc__handler_error "etc_var: task $ETC_TASK_ID has no variable '$1' (fetched: $(jq -r '(.variables // {}) | keys | join(", ")' "$ETC_TASK_FILE"))"; return 1; }
  jq -r --arg n "$1" '.variables[$n].value | if . == null then "" elif type == "object" or type == "array" then tojson else tostring end' "$ETC_TASK_FILE"
}

# etc_var_type NAME - prints the type of variable NAME (String, Integer, Json, ...).
etc_var_type() {
  etc__in_handler etc_var_type || return 1
  etc_has_var "$1" || { etc__handler_error "etc_var_type: task $ETC_TASK_ID has no variable '$1'"; return 1; }
  jq -r --arg n "$1" '.variables[$n].type' "$ETC_TASK_FILE"
}

# etc_var_json NAME - prints the typed value of variable NAME as JSON ({value, type, valueInfo}).
etc_var_json() {
  etc__in_handler etc_var_json || return 1
  etc_has_var "$1" || { etc__handler_error "etc_var_json: task $ETC_TASK_ID has no variable '$1'"; return 1; }
  jq -c --arg n "$1" '.variables[$n]' "$ETC_TASK_FILE"
}

# etc_typed_value VALUE [TYPE] - prints the REST typed value JSON. TYPE defaults to String; no
# type is guessed, so "007" stays the string "007". Numbers are validated and written as JSON
# number literals without going through floating point.
etc_typed_value() {
  local value="$1" type="${2:-String}"
  case "$type" in
    String) printf '%s' "$value" | jq -Rsc '{value: ., type: "String"}' ;;
    Boolean)
      case "$value" in true | false) printf '{"value":%s,"type":"Boolean"}\n' "$value" ;;
        *) etc_log error "Boolean value must be true or false, got '$value'"; return 1 ;; esac ;;
    Short | Integer | Long)
      [[ "$value" =~ ^-?(0|[1-9][0-9]*)$ ]] || { etc_log error "$type value must be an integer, got '$value'"; return 1; }
      local min max
      case "$type" in
        Short) min=-32768 max=32767 ;;
        Integer) min=-2147483648 max=2147483647 ;;
        Long) min=-9223372036854775808 max=9223372036854775807 ;;
      esac
      if ! etc__int_in_range "$value" "$min" "$max"; then
        etc_log error "$type value $value is out of range [$min, $max]"; return 1
      fi
      printf '{"value":%s,"type":"%s"}\n' "$value" "$type" ;;
    Double)
      [[ "$value" =~ ^-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][-+]?[0-9]+)?$ ]] ||
        { etc_log error "Double value must be a number, got '$value'"; return 1; }
      printf '{"value":%s,"type":"Double"}\n' "$value" ;;
    Date)
      [[ "$value" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3}[+-][0-9]{4}$ ]] ||
        { etc_log error "Date value must have the engine's format yyyy-MM-dd'T'HH:mm:ss.SSSZ (e.g. 2026-12-15T10:00:00.000+0100), got '$value'"; return 1; }
      printf '%s' "$value" | jq -Rsc '{value: ., type: "Date"}' ;;
    Json)
      # exactly one JSON value: null and false are valid, blank text and "1 2" are not
      if ! printf '%s' "$value" | jq -se 'length == 1' >/dev/null 2>&1; then
        etc_log error "Json value is not valid JSON: ${value:0:200}"; return 1
      fi
      printf '%s' "$value" | jq -Rsc '{value: ., type: "Json"}' ;;
    Null)
      [ -z "$value" ] || { etc_log error "a Null variable takes an empty value, got '$value'"; return 1; }
      printf '{"value":null,"type":"Null"}\n' ;;
    *) etc_log error "unsupported variable type '$type' (String, Boolean, Short, Integer, Long, Double, Date, Json, Null)"; return 1 ;;
  esac
}

# etc__int_in_range N MIN MAX - decimal string comparison, safe beyond 64-bit arithmetic.
etc__int_in_range() {
  etc__int_cmp "$1" "$2"; [ "$ETC__CMP" -ge 0 ] || return 1
  etc__int_cmp "$1" "$3"; [ "$ETC__CMP" -le 0 ] || return 1
}

# etc__int_cmp A B - sets ETC__CMP to -1, 0 or 1 for canonical decimal integers.
etc__int_cmp() {
  local a="$1" b="$2" sa=1 sb=1
  [[ "$a" == -* ]] && { sa=-1; a="${a#-}"; }
  [[ "$b" == -* ]] && { sb=-1; b="${b#-}"; }
  [ "$a" = 0 ] && sa=1
  [ "$b" = 0 ] && sb=1
  if [ "$sa" -ne "$sb" ]; then ETC__CMP=$sa; return; fi
  local m=0
  if [ "${#a}" -ne "${#b}" ]; then
    [ "${#a}" -gt "${#b}" ] && m=1 || m=-1
  elif [[ "$a" > "$b" ]]; then m=1
  elif [[ "$a" < "$b" ]]; then m=-1
  fi
  ETC__CMP=$((m * sa))
}

etc__set_into() {
  local file="$1" fn="$2"; shift 2
  etc__in_handler "$fn" || return 1
  [ $# -ge 2 ] || { etc__handler_error "usage: $fn NAME VALUE [TYPE]"; return 1; }
  [ -n "$1" ] || { etc__handler_error "$fn: the variable name must not be empty"; return 1; }
  local typed
  typed="$(etc_typed_value "$2" "${3:-String}" 2>&1)" || { etc__handler_error "$fn: variable '$1' not set: ${typed##*\] }"; return 1; }
  printf '%s' "$typed" | jq -c --arg n "$1" '{name: $n, value: .}' >>"$ETC_TASK_DIR/$file"
}

# etc_set NAME VALUE [TYPE] - sets a process variable for the completion (or the BPMN error).
# TYPE: String (default), Boolean, Short, Integer, Long, Double, Date, Json, Null.
etc_set() { etc__set_into variables etc_set "$@"; }

# etc_set_local NAME VALUE [TYPE] - sets a variable local to the task's execution.
etc_set_local() { etc__set_into local-variables etc_set_local "$@"; }

etc__outcome() {
  etc__in_handler "$1" || return 1
  [ ! -f "$ETC_TASK_DIR/outcome" ] || { etc__handler_error "$1: the task already has an outcome ($(jq -r .kind "$ETC_TASK_DIR/outcome"))"; return 1; }
  printf '%s\n' "$2" >"$ETC_TASK_DIR/outcome"
}

# etc_bpmn_error CODE [MESSAGE] - ends the handler with a BPMN error; variables set with etc_set
# are passed along. Exits the handler (or the function's subshell) with status 0.
etc_bpmn_error() {
  [ -n "${1:-}" ] || { etc_log error "usage: etc_bpmn_error CODE [MESSAGE]"; return 1; }
  etc__outcome etc_bpmn_error "$(jq -cn --arg c "$1" --arg m "${2:-}" '{kind: "bpmn-error", code: $c, message: $m}')" || return 1
  exit 0
}

# etc_fail MESSAGE [DETAILS] [RETRIES] [RETRY_TIMEOUT_MS] - ends the handler with a failure.
# Without RETRIES the retry counter counts down as for a failing handler; RETRIES 0 raises an
# incident at once. Exits the handler with status 0.
etc_fail() {
  [ -n "${1:-}" ] || { etc_log error "usage: etc_fail MESSAGE [DETAILS] [RETRIES] [RETRY_TIMEOUT_MS]"; return 1; }
  [ -z "${3:-}" ] || etc__require_uint "etc_fail RETRIES" "$3" || return 1
  [ -z "${4:-}" ] || etc__require_uint "etc_fail RETRY_TIMEOUT_MS" "$4" || return 1
  # message and details may be long: they reach jq through files, not as arguments
  etc__outcome etc_fail "$(jq -cn --rawfile m <(printf '%s' "$1") --rawfile d <(printf '%s' "${2:-}") \
    --arg r "${3:-}" --arg t "${4:-}" \
    '{kind: "failure", message: $m, details: $d, retries: $r, retryTimeout: $t}')" || return 1
  exit 0
}

# etc_unlock - returns the task to the engine unlocked, without completing it. Exits the handler.
etc_unlock() {
  etc__outcome etc_unlock '{"kind":"unlock"}' || return 1
  exit 0
}

# etc_extend_lock MS - extends the task's lock to MS milliseconds from now.
etc_extend_lock() {
  etc__in_handler etc_extend_lock || return 1
  etc__require_uint "etc_extend_lock MS" "${1:-}" || return 1
  local seg
  seg="$(etc__uri_segment "$ETC_TASK_ID")" || { etc__handler_error "etc_extend_lock: task id '$ETC_TASK_ID' not usable in a URL"; return 1; }
  etc_http POST "/external-task/$seg/extendLock" \
    "$(jq -cn --arg w "$ETC_WORKER_ID" --argjson d "$1" '{workerId: $w, newDuration: $d}')" >/dev/null ||
    { etc__handler_error "etc_extend_lock: extending the lock of task $ETC_TASK_ID failed"; return 1; }
}

# ---------------------------------------------------------------------------------------------
# task execution (runs in a background subshell per task)
# ---------------------------------------------------------------------------------------------

# etc__vars_json FILE - the {name: typedValue} map of a variables file (one JSON line per etc_set,
# the last value of a name wins).
etc__vars_json() {
  if [ -s "$1" ]; then jq -cs 'map({(.name): .value}) | add' "$1"; else echo '{}'; fi
}

# etc__next_retries TASK_FILE ATTEMPTS - remaining retries after this failure: ATTEMPTS-1 on the
# first failure (the engine reports null), then one less than the engine's counter, never below 0.
etc__next_retries() {
  jq -r --argjson n "$2" '(if .retries == null then $n - 1 else .retries - 1 end) | if . < 0 then 0 else . end' "$1"
}

# etc__report WHAT PATH [BODY] - posts an outcome to the engine, up to ETC_REPORT_ATTEMPTS times
# with a doubling pause (1 s, 2 s, ...), so that a short engine outage does not make the handler
# run again. BODY as for etc_http (@FILE for a body in a file).
etc__report() {
  local what="$1" path="$2" body="${3:-}" attempt=1 delay=1000
  while :; do
    if etc_http POST "$path" "$body" >/dev/null; then return 0; fi
    [ "$attempt" -lt "$ETC_REPORT_ATTEMPTS" ] || break
    etc_log warn "$what: attempt $attempt of $ETC_REPORT_ATTEMPTS failed; retrying in $delay ms"
    sleep "$(etc__ms_to_s "$delay")"
    attempt=$((attempt + 1))
    delay=$((delay * 2))
  done
  etc_log error "$what: not reported after $ETC_REPORT_ATTEMPTS attempt(s); the task becomes available again when its lock expires and the handler runs again"
  return 1
}

# etc__report_failure WHAT SEGMENT MESSAGE DETAILS_FILE RETRIES RETRY_TIMEOUT BODY_FILE - reports a
# failure. The message is cut to 500 characters (the engine's column), the details to
# ETC_ERROR_DETAILS_BYTES.
etc__report_failure() {
  local what="$1" seg="$2" message="${3:0:500}" details_file="$4" retries="$5" timeout="$6" body="$7"
  jq -n --arg w "$ETC_WORKER_ID" --arg m "$message" --rawfile d "$details_file" \
    --argjson n "$ETC_ERROR_DETAILS_BYTES" --argjson r "$retries" --argjson t "$timeout" \
    '{workerId: $w, errorMessage: $m, errorDetails: ($d | .[0:$n]), retries: $r, retryTimeout: $t}' >"$body" ||
    { etc_log error "$what: could not build the failure report"; return 1; }
  etc__report "$what" "/external-task/$seg/failure" "@$body"
}

# etc__run_task TASK_FILE - runs the subscribed handler for one locked task, reports its outcome
# to the engine and removes the task's folder (it holds the task's variables). Returns non-zero
# when the outcome could not be reported.
etc__run_task() {
  local task_file="$1" dir result saved="$-"
  dir="$(dirname "$task_file")"
  # The handler runs with the worker's errexit setting (set -e). The task is NOT run as
  # `etc__run_task_in || ...`: Bash ignores set -e in everything a `||` list calls, handler
  # subshells included, so a failing handler would be completed instead of failed.
  if [ -z "${ETC__HANDLER_ERREXIT:-}" ]; then
    case "$saved" in *e*) ETC__HANDLER_ERREXIT=true ;; *) ETC__HANDLER_ERREXIT=false ;; esac
  fi
  set +e
  etc__run_task_in "$task_file"
  result=$?
  case "$saved" in *e*) set -e ;; esac
  rm -rf "$dir"
  return "$result"
}

etc__run_task_in() {
  local task_file="$1" dir id seg topic handler rc=0
  dir="$(dirname "$task_file")"
  id="$(jq -r .id "$task_file")" || { etc_log error "unreadable task in $task_file"; return 1; }
  # the id comes from the engine: it is encoded before it becomes part of a URL
  seg="$(etc__uri_segment "$id")" || { etc_log error "task '$id': id not usable in a URL; it becomes available again when its lock expires"; return 1; }
  topic="$(jq -r .topicName "$task_file")"
  handler="${ETC__HANDLERS[$topic]:-}"
  if [ -z "$handler" ]; then
    etc_log error "task $id: no handler for topic '$topic'; unlocking it"
    etc__report "task $id: unlock" "/external-task/$seg/unlock"
    return 1
  fi
  local attempts="${ETC__RETRIES[$topic]:-}" retry_timeout="${ETC__RETRY_TIMEOUTS[$topic]:-}"
  : "${attempts:=$ETC_RETRIES}" "${retry_timeout:=$ETC_RETRY_TIMEOUT}"
  local lock
  lock="$(jq -r --argjson d "$ETC_LOCK_DURATION" '.lockDuration // $d' <<<"${ETC__TOPICS[$topic]}")"

  etc_log debug "task $id ($topic): running $handler"
  # The handler's stderr goes to a file (the error details of a failure) and is replayed to the
  # worker's stderr when the handler ends. A process substitution (tee) would stream it, but its
  # last lines could still be unwritten when the file is read, and in Bash 4.3 it changes $!.
  (
    export ETC_TASK_FILE="$task_file" ETC_TASK_DIR="$dir" ETC_TASK_ID="$id" ETC_TOPIC="$topic"
    trap - TERM INT
    if [ "$ETC__HANDLER_ERREXIT" = true ]; then set -e; fi
    if declare -F "$handler" >/dev/null; then
      "$handler" <"$task_file"
    else
      if [ "$ETC_HANDLER_CREDENTIALS" = true ]; then
        [ -z "${ETC_USERNAME:-}" ] || export ETC_USERNAME ETC_PASSWORD
        [ -z "${ETC_BEARER_TOKEN:-}" ] || export ETC_BEARER_TOKEN
        [ -z "${ETC_BEARER_TOKEN_CMD:-}" ] || export ETC_BEARER_TOKEN_CMD
      fi
      exec "$handler" <"$task_file"
    fi
  ) 2>"$dir/stderr" &
  local hpid=$!

  local renewer=""
  if [ "$ETC_AUTO_EXTEND_LOCK" = true ]; then
    # The renewer checks every 0.5 s whether the handler is done (the file "done", written
    # once the handler has ended) and extends the lock each time half of it has passed. It is
    # never killed: a signal to a subshell that is starting a command is racy (seen on Bash 4.3).
    (
      half=$((lock / 2)) waited=0
      [ "$half" -ge 1 ] || half=1
      while [ ! -e "$dir/done" ]; do
        sleep 0.5
        waited=$((waited + 500))
        [ ! -e "$dir/done" ] || break
        if [ "$waited" -ge "$half" ]; then
          waited=0
          etc_http POST "/external-task/$seg/extendLock" \
            "$(jq -cn --arg w "$ETC_WORKER_ID" --argjson d "$lock" '{workerId: $w, newDuration: $d}')" >/dev/null ||
            etc_log warn "task $id: lock extension failed; the task may be locked by another worker when it expires"
        fi
      done
    ) &
    renewer=$!
  fi

  wait "$hpid" || rc=$?
  : >"$dir/done"
  if [ -n "$renewer" ]; then wait "$renewer" 2>/dev/null || true; fi
  if [ -s "$dir/stderr" ]; then
    local line
    while IFS= read -r line || [ -n "$line" ]; do
      printf '[task %s] %s\n' "$id" "$line" >&2
    done <"$dir/stderr"
  fi

  etc__vars_json "$dir/variables" >"$dir/vars.json" || { etc_log error "task $id: unreadable variables"; return 1; }
  etc__vars_json "$dir/local-variables" >"$dir/local-vars.json" || { etc_log error "task $id: unreadable local variables"; return 1; }
  local kind=""
  if [ -f "$dir/outcome" ]; then
    kind="$(jq -r '.kind // "invalid"' "$dir/outcome" 2>/dev/null)" || kind=invalid
    [ "$rc" -eq 0 ] || etc_log warn "task $id: handler set outcome '$kind' but exited with status $rc; reporting '$kind'"
  fi

  local r
  case "$kind" in
    bpmn-error)
      etc_log info "task $id ($topic): BPMN error $(jq -r .code "$dir/outcome")"
      jq -n --arg w "$ETC_WORKER_ID" --slurpfile o "$dir/outcome" --slurpfile v "$dir/vars.json" \
        '{workerId: $w, errorCode: $o[0].code, errorMessage: $o[0].message, variables: $v[0]}' >"$dir/body.json" &&
        etc__report "task $id: BPMN error" "/external-task/$seg/bpmnError" "@$dir/body.json" ;;
    failure)
      local t
      r="$(jq -r .retries "$dir/outcome")"
      t="$(jq -r .retryTimeout "$dir/outcome")"
      [ -n "$r" ] || r="$(etc__next_retries "$task_file" "$attempts")"
      [ -n "$t" ] || t="$retry_timeout"
      jq -j .details "$dir/outcome" >"$dir/details"
      etc_log warn "task $id ($topic): failure '$(jq -r '.message | .[0:200]' "$dir/outcome")', $r retries left"
      etc__report_failure "task $id: failure" "$seg" "$(jq -r '.message | .[0:500]' "$dir/outcome")" "$dir/details" "$r" "$t" "$dir/body.json" ;;
    unlock)
      etc_log info "task $id ($topic): unlocked by the handler"
      etc__report "task $id: unlock" "/external-task/$seg/unlock" ;;
    "")
      if [ -s "$dir/errors" ]; then
        r="$(etc__next_retries "$task_file" "$attempts")"
        { cat "$dir/errors"; echo "--- stderr"; tail -c "$ETC_ERROR_DETAILS_BYTES" "$dir/stderr" 2>/dev/null || true; } >"$dir/details"
        etc_log warn "task $id ($topic): handler API error ($(head -n 1 "$dir/errors")), $r retries left"
        etc__report_failure "task $id: failure" "$seg" "handler error: $(head -n 1 "$dir/errors")" "$dir/details" "$r" "$retry_timeout" "$dir/body.json"
      elif [ "$rc" -eq 0 ]; then
        etc_log info "task $id ($topic): completed"
        jq -n --arg w "$ETC_WORKER_ID" --slurpfile v "$dir/vars.json" --slurpfile l "$dir/local-vars.json" \
          '{workerId: $w, variables: $v[0], localVariables: $l[0]}' >"$dir/body.json" &&
          etc__report "task $id: completion" "/external-task/$seg/complete" "@$dir/body.json"
      else
        r="$(etc__next_retries "$task_file" "$attempts")"
        tail -c "$ETC_ERROR_DETAILS_BYTES" "$dir/stderr" >"$dir/details" 2>/dev/null || : >"$dir/details"
        etc_log warn "task $id ($topic): handler exited with status $rc, $r retries left"
        etc__report_failure "task $id: failure" "$seg" "handler $(basename "$handler") exited with status $rc" "$dir/details" "$r" "$retry_timeout" "$dir/body.json"
      fi ;;
    *)
      # an outcome file the library did not write (a handler wrote it itself)
      r="$(etc__next_retries "$task_file" "$attempts")"
      head -c "$ETC_ERROR_DETAILS_BYTES" "$dir/outcome" >"$dir/details"
      etc_log error "task $id: invalid outcome file; reporting a failure"
      etc__report_failure "task $id: failure" "$seg" "handler wrote an invalid outcome" "$dir/details" "$r" "$retry_timeout" "$dir/body.json" ;;
  esac
}

# ---------------------------------------------------------------------------------------------
# worker loop
# ---------------------------------------------------------------------------------------------

# etc__sleep_ms MS - an interruptible sleep: a trapped TERM or INT ends it at once.
etc__sleep_ms() {
  sleep "$(etc__ms_to_s "$1")" &
  ETC__SLEEP_PID=$!
  wait "$ETC__SLEEP_PID" 2>/dev/null || true
  kill "$ETC__SLEEP_PID" 2>/dev/null || true
  ETC__SLEEP_PID=""
}

# etc__kill_tree PID - sends TERM to PID and all its descendants (children first), so that no
# curl, handler or program a handler started outlives the worker. Processes that already ended
# are skipped.
etc__kill_tree() {
  local child
  for child in $(pgrep -P "$1" 2>/dev/null); do
    etc__kill_tree "$child"
  done
  kill -TERM "$1" 2>/dev/null || true
}

# etc__unlock_fetched FILE - unlocks the tasks of a fetch-and-lock answer the worker will not run.
etc__unlock_fetched() {
  local id seg
  while IFS= read -r id; do
    seg="$(etc__uri_segment "$id")" || continue
    etc_log info "task $id: unlocked, the worker is stopping"
    etc_http POST "/external-task/$seg/unlock" >/dev/null || etc_log error "task $id: unlock failed; it becomes available again when its lock expires"
  done < <(jq -r '.[].id' "$1" 2>/dev/null)
}

# etc__reap - collects finished task jobs. Each job writes its result to rc-<n> in the worker's
# folder: the result does not depend on `wait`, whose status another `wait -n` may have taken.
# ETC__JOBS entries are "<pid> <n> <task id>".
etc__reap() {
  local job pid n tid rc keep=()
  for job in ${ETC__JOBS[@]+"${ETC__JOBS[@]}"}; do
    read -r pid n tid <<<"$job"
    if [ -f "$ETC__TMP/rc-$n" ]; then
      wait "$pid" 2>/dev/null || true
      rc="$(cat "$ETC__TMP/rc-$n")"
      rm -f "$ETC__TMP/rc-$n"
      [ "$rc" = 0 ] || etc_log error "task $tid: its outcome was not reported to the engine (status $rc); it becomes available again when its lock expires"
    elif kill -0 "$pid" 2>/dev/null; then
      keep+=("$job")
    else
      wait "$pid" 2>/dev/null || true
      etc_log error "task $tid: its job ended without a result; it becomes available again when its lock expires"
    fi
  done
  ETC__JOBS=(${keep[@]+"${keep[@]}"})
}

etc__stop() {
  ETC__STOPPING=1
  [ -z "${ETC__FETCH_PID:-}" ] || etc__kill_tree "$ETC__FETCH_PID"
  [ -z "${ETC__SLEEP_PID:-}" ] || kill "$ETC__SLEEP_PID" 2>/dev/null || true
}

# etc_run - fetches and handles tasks until the worker gets TERM or INT, then waits up to
# ETC_SHUTDOWN_TIMEOUT for the running handlers. Returns 1 when a handler was still running at
# the end of the shutdown timeout (it is stopped and its task unlocked). The caller's TERM and
# INT traps are restored when etc_run returns.
etc_run() {
  [ "${#ETC__TOPIC_ORDER[@]}" -gt 0 ] || { etc_log error "etc_run: no subscriptions (call etc_subscribe first)"; return 1; }
  etc__config || return 1
  ETC__TMP="$(mktemp -d "${TMPDIR:-/tmp}/operaton-etc.XXXXXX")" || { etc_log error "mktemp failed"; return 1; }
  ETC__STOPPING=0
  ETC__JOBS=()
  ETC__FETCH_PID=""
  ETC__SLEEP_PID=""
  local saved_traps
  saved_traps="$(trap -p TERM INT)"
  # handlers run with the errexit setting (set -e) of the script that calls etc_run
  case "$-" in *e*) ETC__HANDLER_ERREXIT=true ;; *) ETC__HANDLER_ERREXIT=false ;; esac
  trap etc__stop TERM INT

  etc_log info "worker $ETC_WORKER_ID (operaton-etc $ETC_VERSION) polling $ETC_BASE_URL for topics: ${ETC__TOPIC_ORDER[*]}"
  local backoff=0 failures=0 seq=0
  while [ "$ETC__STOPPING" -eq 0 ]; do
    etc__reap
    local free=$((ETC_MAX_TASKS - ${#ETC__JOBS[@]}))
    if [ "$free" -le 0 ]; then
      wait -n 2>/dev/null || true
      continue
    fi

    local resp="$ETC__TMP/fetch.json" timeout=$ETC_REQUEST_TIMEOUT rc=0
    [ "$ETC_ASYNC_RESPONSE_TIMEOUT" -le 0 ] || timeout=$((ETC_REQUEST_TIMEOUT + ETC_ASYNC_RESPONSE_TIMEOUT))
    etc__fetch_body "$free" >"$ETC__TMP/fetch-body.json"
    etc_http POST /external-task/fetchAndLock "@$ETC__TMP/fetch-body.json" "$timeout" >"$resp" &
    local fetch_pid=$!
    ETC__FETCH_PID=$fetch_pid
    wait "$fetch_pid" || rc=$?
    ETC__FETCH_PID=""
    if [ "$ETC__STOPPING" -ne 0 ]; then
      # A trapped TERM ends `wait` early (status 143), whatever the fetch did: wait for the fetch
      # job itself, then give back the tasks of a complete answer (the engine locked them for
      # this worker). A fetch stopped before it answered leaves no task list.
      wait "$fetch_pid" 2>/dev/null || true
      if jq -e 'type == "array"' "$resp" >/dev/null 2>&1; then etc__unlock_fetched "$resp"; fi
      break
    fi

    if [ "$rc" -ne 0 ] || ! jq -e 'type == "array"' "$resp" >/dev/null 2>&1; then
      [ "$rc" -ne 0 ] || etc_log error "fetchAndLock returned no task list: $(head -c 500 "$resp")"
      failures=$((failures + 1))
      backoff=$ETC_BACKOFF_INITIAL
      local i
      for ((i = 1; i < failures && backoff < ETC_BACKOFF_MAX; i++)); do backoff=$((backoff * 2)); done
      [ "$backoff" -le "$ETC_BACKOFF_MAX" ] || backoff=$ETC_BACKOFF_MAX
      backoff=$((backoff / 2 + RANDOM % (backoff / 2 + 1)))
      etc_log warn "fetchAndLock failed ($failures in a row); retrying in ${backoff} ms"
      etc__sleep_ms "$backoff"
      continue
    fi
    failures=0

    local count
    count="$(jq length "$resp")"
    if [ "$count" -eq 0 ]; then
      [ "$ETC_ASYNC_RESPONSE_TIMEOUT" -gt 0 ] || etc__sleep_ms "$ETC_POLL_INTERVAL"
      continue
    fi
    local n tid
    for ((n = 0; n < count; n++)); do
      seq=$((seq + 1))
      local tdir="$ETC__TMP/task-$seq"
      mkdir -p "$tdir"
      jq -c ".[$n]" "$resp" >"$tdir/task.json"
      tid="$(jq -r .id "$tdir/task.json")"
      (
        set +e # see etc__run_task: never call it from a `||` list
        etc__run_task "$tdir/task.json"
        trc=$?
        echo "$trc" >"$ETC__TMP/rc-$seq.tmp" && mv -f "$ETC__TMP/rc-$seq.tmp" "$ETC__TMP/rc-$seq"
      ) &
      ETC__JOBS+=("$! $seq $tid")
    done
  done

  etc__reap
  local deadline=$((SECONDS + (ETC_SHUTDOWN_TIMEOUT + 999) / 1000)) result=0
  if [ "${#ETC__JOBS[@]}" -gt 0 ]; then
    etc_log info "stopping: waiting up to ${ETC_SHUTDOWN_TIMEOUT} ms for ${#ETC__JOBS[@]} running task(s)"
  fi
  while [ "${#ETC__JOBS[@]}" -gt 0 ] && [ "$SECONDS" -lt "$deadline" ]; do
    etc__sleep_ms 100
    etc__reap
  done
  if [ "${#ETC__JOBS[@]}" -gt 0 ]; then
    etc_log error "stopping: ${#ETC__JOBS[@]} task(s) still running after ${ETC_SHUTDOWN_TIMEOUT} ms; stopping them and unlocking their tasks"
    local job pid jid jseg
    for job in "${ETC__JOBS[@]}"; do
      read -r pid _ jid <<<"$job"
      etc__kill_tree "$pid"
      wait "$pid" 2>/dev/null || true
      jseg="$(etc__uri_segment "$jid")" || continue
      etc_http POST "/external-task/$jseg/unlock" >/dev/null || etc_log error "task $jid: unlock failed; it becomes available again when its lock expires"
    done
    result=1
  fi
  trap - TERM INT
  [ -z "$saved_traps" ] || eval "$saved_traps"
  rm -rf "$ETC__TMP"
  etc_log info "worker $ETC_WORKER_ID stopped"
  return "$result"
}
