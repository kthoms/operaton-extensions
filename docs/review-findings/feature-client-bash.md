## 2026-12-15 — feature/client-bash — Bash external task client (clients/bash) and the `bash` build system

- Mode: mediated (peer-messaging probe not recorded for this install) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 4/4 (R1), 3/3 (R2), focused second pass: test-engineer
- Fidelity: Mostly addressed (synthetic requirements from the chat request and the accepted design)
- Round 1: BLOCK 2 | REQUEST_CHANGES 28 | SUGGEST 33 | NOTE 24 (heavy overlap between reviewers) — Fixed: every BLOCK and REQUEST_CHANGES; Deferred: 0
- Per reviewer (round 1, B/RC/S/N): client+release 0/4/7/5, security+license 2/7/6/5, tests+docs 0/10/8/7, zero-context 0/7/12/7; round 2: 0 disputes of substance, 3 escalations (argv payloads → BLOCK; failed report → endless re-run; abandoned children keep credentials)
- Per source (actionable/total): fidelity 6/6 (WARNING), second-opinion-intent NOT_RUN (not configured), external tools NOT_RUN (none configured), client+release 4/16, security+license 9/20, tests+docs 10/25, zero-context 6/26 (1 disputed: CI/release wiring is generic over client builds, build.yml and release-extension.yml lines 230-236), second-opinion-gate NOT_RUN (not configured)
- Quality gate: QUALITY_GATE_CMDS not configured; run by the lead instead: `client-build.sh clients/bash install|lint|unit|package` in a Linux container (shellcheck clean, unit tests on Bash 5.2 and in the pinned bash:4.3 container), integration suite on Operaton 2.0.0, 2.1.6 and 2.2.2, `test_ext.py`, `check-structure.sh`, catalog check
- E2E gate: exempt — CRITICAL_GLOBS is empty in this repository
- Top patterns:
  - payloads through argv (jq `--arg`/`--argjson`, curl `--data-binary "$body"`): the 128 KiB argument limit turns a large variable into an unreported outcome and an endless re-run, and exposes business data in the process list; fixed by sending every body and value through files or stdin
  - process control in Bash: `pkill -P` reaches only direct children (orphaned curl and handler children after stop), a trapped TERM makes `wait` return 143 regardless of the job's result, `wait -n` consumes the status `etc__reap` relied on; fixed by a process-tree kill, result files per task job and unlocking fetched/abandoned tasks
  - errexit suppression: calling the task runner from a `||` list silently disabled `set -e` in every handler (a regression introduced and caught by the unit tests during the fix pass)
  - credentials: exported to every handler process, line breaks injectable into curl's config, visible under `set -x`
- Found during the fix pass: the engine does not wake a waiting long-poll fetch when a failed task becomes available again (retry timeout) — documented as a limitation; the example uses a 10 s long poll
