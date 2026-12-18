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
- Lead decisions at review-code time (later revised by the requirement review below): chat's connector-path cut was kept, then removed for ERR-6 in round 1; telegram's inbound behaviour without Spin was kept, then made retryable in the review-code second pass. aws-lambda's whole connector payload stays (Connect output mapping is the modeller's, notion precedent).
- Root cause + prevention: the class "text written to a String variable without a length bound" has 21 earlier merged fixes ("bound String variables with the string-variable-limit"). Above the threshold of 7, a mechanical guard is allowed; it is proposed in the PR body, not added.

### Requirement review (`/review-extension --branch`, PR-7, each round in a fresh subagent)

- Round 1 at `bfb251ff`: 6 blocking, 8 non-blocking. Most important: ERR-9 (a result that cannot be stored after a confirmed call failed the job, so the retry repeated the effect) and ERR-6 (the chat connector cut `responseBody` silently). Fixed in `f1e43d55`.
- Round 2 at `f1e43d55`: 4 blocking, 8 non-blocking. The aws-lambda `Event` invoke had no ERR-9 path; the ssh connector silently overrode an explicit `maxOutputBytes`; README statements were stale; pass-through values were converted. Fixed in `c9a7d86d`.
- Round 3 at `c9a7d86d`: 8 blocking, 10 non-blocking. Fixed in `0cec955f`:
  - provider values were stored as pass-through (chat, cloudevents);
  - the chat API bound undercounted;
  - twilio had one bound for every operation;
  - some confirmed-answer fields were dropped silently or stored unchecked (telegram, twilio);
  - the upgrade notes missed 0.2.x;
  - one engine test was missing.
  
  Open for the maintainer:
  - SCOPE-1 / PR-2 / PR-4: ten extensions in one PR, recorded as a deviation that needs the maintainer's confirmation;
  - finding 18: the aws-lambda connector path returns whole texts (notion precedent), and adding a guard is the maintainer's decision.
- Pattern: each round found ERR-9 or CFG-9 sites one layer further out than the previous fix. First the stored results, then the confirmation fields, then values the process did not pass. The guideline's CFG-9 and ERR-9 rows interact, and the sweep needed both applied to every write after a confirmed effect.
