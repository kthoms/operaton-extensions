## 2026-12-17 — feature/connector-tika — Apache Tika connector: media type, text, metadata and language of documents (connectors/tika)

- Mode: isolated (three extension reviews ran side by side; peer-messaging probe not recorded for this install) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 4/4, focused passes 2 and 3: security-reviewer (cap of 3 passes reached; pass-3 findings fixed and verified by the lead)
- Fidelity: Mostly addressed (issue #323; connector text unbounded by the string-variable-limit; best guesses to list in the PR)
- Pass 1: BLOCK 0 | REQUEST_CHANGES 17 | SUGGEST 21 | NOTE 21 (overlap between reviewers) — Fixed: every REQUEST_CHANGES; Deferred: 0
- Pass 2: BLOCK 2 (the unpacked-size cap missed embedded documents; the pre-scan let the parser re-read the original archive) | REQUEST_CHANGES 3 — fixed; maintainer decision: unsupported embedded documents are reported in `skippedEmbedded`
- Pass 3: BLOCK 0 | REQUEST_CHANGES 3 (refused attachment lost on the truncate path; embedded bytes not charged; detection before the budget check) — fixed
- Per reviewer (pass 1, B/RC/S/N): connector+license 0/3/4/4, security+release 0/7/3/7, test+docs 0/3/3/4, zero-context 0/4/11/6
- Per source (actionable/total): fidelity 2/2 (WARNING), second-opinion-intent NOT_RUN (not configured), external tools NOT_RUN (none configured), connector+license 6/11, security+release 15/27 (passes 1-3), test+docs 5/10, zero-context 9/21, second-opinion-gate NOT_RUN (not configured)
- Quality gate: QUALITY_GATE_CMDS not configured; run by the implementer and fixer instead: `-am verify` per pin 2.0.0, 2.1.6, 2.2.2 (196 + 8 tests each), `-amd verify` with the example IT (7), JDK 21 / UTC container run, `check-structure.sh`, catalog check
- E2E gate: exempt — every line of .claude/critical-paths.txt is switched off
- Top patterns:
  - decompression bombs: a per-call budget must cover the document AND every embedded document, the parser must read exactly the bytes that were counted (re-packed archive), detection must run on checked bytes (Tika's zip detector inflates `[Content_Types].xml`), and encrypted OOXML must be decrypted and checked too
  - Tika tolerance: embedded-document exceptions and malformed parts are swallowed by default; the connector makes them fail the call (and reports unsupported embedded types)
  - long text: the connector path wrote raw strings that fail at flush; every output now goes through one chokepoint (`Outputs` / `LongText`)
  - document-controlled text (metadata field names) in error messages
- Out of scope, proposed to the maintainer: the pdf and spreadsheet connectors have no parse timeout or concurrency limit (security review pass 1, finding 5)
