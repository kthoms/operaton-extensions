## 2026-12-17 — feature/plugin-template-engines — JSR 223 template engines Mustache, Velocity and Thymeleaf (plugins/template-engines)

- Mode: isolated (three extension reviews ran side by side; peer-messaging probe not recorded for this install) — Verdict: APPROVE-CONVERGENCE — Reviewers completed: 4/4, focused second pass: plugin-engineer
- Fidelity: Fully addressed (issue #321; the issue's ProcessEnginePlugin was declined by the maintainer: it needs the internal type `ScriptingEngines`)
- Pass 1: BLOCK 2 | REQUEST_CHANGES 14 | SUGGEST 16 | NOTE 13 (overlap between reviewers) — Fixed: every BLOCK and REQUEST_CHANGES; Deferred: 0
- Per reviewer (B/RC/S/N): plugin-engineer 0/3/3/4, test+release 0/4/2/2, docs+license 2/4/3/4, zero-context 0/3/8/3; second pass (plugin-engineer) 0/0/1/5
- Per source (actionable/total): fidelity 3/3 (WARNING), second-opinion-intent NOT_RUN (not configured), external tools NOT_RUN (none configured), plugin-engineer 6/10, test+release 6/8, docs+license 8/13, zero-context 7/14, second-opinion-gate NOT_RUN (not configured)
- Quality gate: QUALITY_GATE_CMDS not configured; run by the implementer and fixer instead: `-am verify` per pin 2.0.0, 2.1.6, 2.2.2 (127 tests each), `-amd verify` with the example ITs (3), `check-structure.sh`, catalog check, JDK 21 / UTC container run
- E2E gate: exempt — every line of .claude/critical-paths.txt is switched off
- Top patterns:
  - template reach: Mustache's default factory resolved partials from the working directory and `file:` URLs although the README said class path only; fixed with a class-path-only resolver and tests for absolute paths, `file:` and `http:` partials; threat model stated (template author = BPMN author, variable values are data)
  - eager context: Thymeleaf read every variable of the scope per rendering, so one undeserializable variable broke every Thymeleaf template there; fixed at the root with a lazy engine context over the JSR 223 bindings
  - messages: library messages quote templates and values (Thymeleaf, OGNL); the script exception now names the language and exception types only, the cause keeps the library text
  - docs drift: "core ships FreeMarker" was false (it is the separate module `operaton-template-engines-freemarker`); README claims without tests got tests
