## 2026-12-06 — fix/a2a-test-followup-replace — a2a server test builds its follow-up messages anew

- Mode: isolated (test-engineer with the connector lens, plus zero-context) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 2/2
- CRITICAL: 0 | WARNING: 0 | SUGGESTION: 4 | NOTE: 9 — Fixed: 0 | Deferred: 0
- Per source (actionable/total): fidelity (lead): 0/0; second-opinion: NOT_RUN (not configured); external tools: NOT_RUN (none configured); test-engineer: 0/7; zero-context: 0/6
- Dismissed: JSON escaping in the helper (the spliced ids are UUIDs and numeric engine ids, which never need escaping); the class sweep was already done (line 209 replaces the quoted key "parts", which an id cannot contain).
- Root cause + prevention: a test built a request with String.replace over JSON that also held a random UUID; when the UUID contained the search text, the contextId was corrupted. Class: 1 site (every `.replace(` in connectors/** and plugins/** tests was checked), first fix of this shape, below the guard threshold.
