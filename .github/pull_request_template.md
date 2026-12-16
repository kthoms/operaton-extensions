## Summary

<!-- What the change does and why, in a few sentences. -->

Closes #<!-- issue -->

## Verified Operaton minors

<!-- One row per declared minor (COMPAT-3), from the per-minor loop of the Definition of Done (DOD-5). -->

| Operaton | Pin | Result |
|---|---|---|
| 2.x | 2.x.y | <!-- tests run, failures, skipped --> |

## Test evidence

<!-- Each command you ran, and its result (exit status, "Tests run:" lines). Name the Docker images
     used for toolchains and external systems. -->

## Sources and licenses

<!-- Where reused code or ideas come from and under which license (LIC-1); "fresh implementation"
     with the API documentation's URL if none. New dependencies and their licenses. -->

## Best-guess decisions

<!-- Decisions taken without the maintainer (SCOPE-6), also recorded in the README's ## Development. -->

## Requirement review

<!-- The verdict line and the numbered finding titles of the last /review-extension --branch round,
     run in a fresh context (PR-7). If a blocking finding was still open after round 3, name it.
     Without Claude Code: list each requirement ID that does not pass, and why. -->

<!-- Replace with your round's line and finding titles, in this form:
/review-extension --branch, round <r>, at <short SHA>: <n> IDs, <n> rows, <b> blocking, <m> non-blocking.
1. <ID> <finding title>
-->

## Out-of-scope fixes folded in

<!-- One line each, or "none". -->

<!-- How to fill this template (kept at the end: the squash merge copies the start of the body):
Fill every section with evidence, not claims: a command and its result, a commit, a file:line.
"All tests pass" without the command and its output, or "fixed" without a commit, does not count
(PR-3 in docs/conventions/extension-guidelines.md). Delete a section only when it cannot apply
(for example "Verified Operaton minors" on a documentation-only PR) and say why in one line.
-->
