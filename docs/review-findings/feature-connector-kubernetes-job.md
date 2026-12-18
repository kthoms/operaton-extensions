## 2026-12-17 — feature/connector-kubernetes-job — run a Kubernetes Job from a service task (connectors/kubernetes-job)

- Mode: isolated (three extension reviews ran side by side; peer-messaging probe not recorded for this install) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 4/4, focused passes 2 and 3: security-reviewer (pass 3: 0 BLOCK, 0 REQUEST_CHANGES; its two suggestions applied)
- Fidelity: Mostly addressed (issue #259; Timeout backstop and two lock-loss branches untested — closed by the test reviewer with KubernetesJobBackstopTest)
- Pass 1: BLOCK 0 | REQUEST_CHANGES 13 | SUGGEST 16 | NOTE 18 (overlap between reviewers) — Fixed: every REQUEST_CHANGES; Deferred: 0
- Pass 2: BLOCK 0 | REQUEST_CHANGES 2 (engine-id default "default" still collided across databases; one shared outage state for all Jobs) — fixed
- Per reviewer (pass 1, B/RC/S/N): connector+license 0/3/3/6, security+release 0/4/4/5, test+docs 0/3/2/3, zero-context 0/3/7/6
- Per source (actionable/total): fidelity 2/2 (WARNING), second-opinion-intent NOT_RUN (not configured), external tools NOT_RUN (none configured), connector+license 6/12, security+release 10/22 (passes 1-3), test+docs 5/8, zero-context 8/16, second-opinion-gate NOT_RUN (not configured)
- Quality gate: QUALITY_GATE_CMDS not configured; run by the implementer and fixer instead: `-am verify` per pin 2.0.0, 2.1.6, 2.2.2 against real k3s (128 + 5 tests each), `-amd verify` with the example ITs (2), JDK 21 / UTC container run on the non-Testcontainers classes, `check-structure.sh`, catalog check
- E2E gate: exempt — every line of .claude/critical-paths.txt is switched off
- Top patterns:
  - identity across engines: a Job name derived from the activity instance id alone collides between engines on separate databases; the Job now carries the engine's per-database installation id (label and name hash), adoption across identities is refused
  - deserialization scope: fetching all task-local variables with custom object deserialization deserialized more than the 16 parameters and refused engine-created multi-instance locals; now only the known names are fetched, other names are checked without deserializing
  - silent defaults: a blank parameter silently fell back to its default; now refused
  - log floods during an outage: per-Job backoff and rate-limited logging
  - documentation overstated guarantees (one Job per step "never" duplicated; secrets "never" reach variables) — narrowed to what holds
- Test environment: a full Colima Docker disk left k3s pods Pending (the maintainer approved pruning unused anonymous volumes); the test cluster runs with a lowered kubelet eviction threshold, the user-facing example compose file does not
