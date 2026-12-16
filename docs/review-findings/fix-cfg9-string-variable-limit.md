## 2026-12-16 — fix/cfg9-string-variable-limit — CFG-9 sweep: LongText and string-variable-limit for the connectors that lacked it

- Mode: isolated (set by the lead: 4 domain reviewers on a 592 KB diff; peer cross-talk not used, the focused second pass replaced round 2) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 5/5 (connector-engineer, security-reviewer, license-reviewer, test-engineer + docs-writer, zero-context)
- Requirement fidelity (lead, inline): CFG-9 of docs/conventions/extension-guidelines.md; all 15 connectors without LongText classified (elasticsearch, ldap, opensearch: Connect output mapping only; vector-store, mongodb: typed values or pass-through; spreadsheet: only the 31-character sheet name, now enforced); 9 converted. User decisions recorded: ssh and aws-lambda converted with stated contract changes.
- CRITICAL: 0 | WARNING: 16 | SUGGESTION: 26 | NOTE: 31 — Fixed: 16 WARNING (deduplicated to 14 fix items), 4 SUGGESTION | Deferred: 0
- Per reviewer (BLOCK/REQUEST_CHANGES/SUGGEST/NOTE): connector-engineer 0/3/4/7, security-reviewer 0/1/2/7, license-reviewer 0/1/1/7, test-engineer + docs-writer 0/4/8/5, zero-context 0/7/11/5
- Per source (actionable/total): fidelity (lead) 1/1 (spreadsheet sheet-name gap), second-opinion-intent NOT_RUN (not configured), external tools NOT_RUN (none configured), connector-engineer 4/14, security-reviewer 2/10, license-reviewer 1/9, test-engineer 6/17, zero-context 8/23, second-opinion-gate NOT_RUN (not configured)
- Top patterns:
  - Assumed maxima of third-party answers used as the bound of the refusal before the call: each needed a doc citation, the word "assumed" in the README, and an edge test at bound and bound-1 (chat, sms, stripe, telegram, twilio, aws-lambda).
  - A bound that counted only part of what is stored (stripe's top-level scalars, chat's JSON-escaped echo, lambda's executedVersion).
  - Inbound sibling divergence for "cannot be stored": cloudevents answered 422 (event lost) where the webhook sibling answers 500 (sender retries); correlation keys over the limit unchecked in cloudevents while azure and telegram refuse them.
  - README attribution (LIC-4) not updated when LongText was copied in; six READMEs said "no code ported".
  - Removing a size refusal (azure inbound over-limit = poison) without a body cap turned a bounded variable into an unbounded one (max-body-bytes added, as jms/mqtt/nats).
- Lead decisions: chat's connector-path cut and aws-lambda's whole connector payload stay as documented (Connect output mapping is the modeller's, notion precedent); telegram's inbound behaviour without Spin is unchanged from before this branch.
- Root cause + prevention: the class "text written to a String variable without a length bound" has 21 earlier merged fixes ("bound String variables with the string-variable-limit"). Above the threshold of 7, a mechanical guard is allowed; it is proposed in the PR body, not added.
