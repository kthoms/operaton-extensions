## 2026-12-10 — fix/example-ports-loopback — example ports on the loopback interface
- Mode: isolated — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 5/5
- CRITICAL: 0 | WARNING: 1 | SUGGESTION: 6 | NOTE: 16 — Fixed: 2 | Deferred: 0 | Dismissed: 0
- Per reviewer: fidelity: PASS (66 compose files, 117 port lines, 1:1 prefix edits); docs-writer: 0 RC; connector-engineer+plugin-engineer: 0 RC (micrometer's Prometheus scrapes the host app, no published port involved); security-reviewer+release-engineer: 1 RC (fixed: `docker run -p 8080:8080` in 5 client READMEs and .github/scripts/operaton-engine.sh), 1 SUGGEST (fixed: the convention covers docker run too); zero-context: 0 RC
- Per source (actionable/total): fidelity 0/0; second-opinion-intent NOT_RUN (not configured); external tools NOT_RUN (none configured); second-opinion-gate NOT_RUN (not configured)
- Class: every published port of an example or a documented `docker run` (66 compose files, 6 docker run sites); found by the aws-lambda and azure-service-bus reviews; 1st fix of this shape, below the guard threshold.
