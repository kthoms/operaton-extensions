# Licensing and attribution

This repository is licensed under the [Apache License 2.0](../../LICENSE). Every contribution is
made under it.

## What may be reused

| Source license | Source code | As a binary dependency |
|---|---|---|
| Apache-2.0, MIT, BSD-2-Clause, BSD-3-Clause | yes, with attribution | yes |
| EPL-2.0 | no | yes |
| Other permissive licenses | ask in the PR first | ask in the PR first |

Never copy, port or translate:

- GPL, AGPL or LGPL source;
- SSPL or other source-available licenses;
- Camunda Enterprise or other commercial code;
- n8n source (Sustainable Use License): its ideas and behaviour may inspire a design, its code may
  not be used.

Dependencies must be compatible with Apache-2.0 distribution: no GPL/AGPL/LGPL (or SSPL, BUSL)
dependency in released artifacts. When unsure, do not add it; ask.

## Ports and direct copies

A direct copy or port of code from another project:

1. keeps the original copyright and license header in the file;
2. adds under it the line `Ported from <url> (<license>)`;
3. is listed in the extension's `NOTICE` (created for the first port) and in the root
   [NOTICE](../../NOTICE) under "Third-party code": project, URL, license, files;
4. is recorded in the extension README's `## Development` section;
5. adds `<kind>/<name>/origin.yml` to the extension (`clients/<language>/origin.yml` for a client),
   which records where the port came from and how far it has been brought up to date:

   ```yaml
   repo: cibseven/cibseven                # upstream GitHub repository, owner/name
   path: engine-plugins/identity-scim     # optional: sub-directory of a monorepo
   license: Apache-2.0                    # SPDX id of the upstream license
   track: releases                        # releases | commits
   ported: v3.0.0                         # the upstream ref the port was made from
   reviewed: v3.0.0                       # the upstream ref reviewed up to
   archived: false                        # is the upstream repository archived
   ```

   All keys are flat; `path` is optional, every other key is required, and unknown, duplicate or
   empty keys are errors. `track: releases` follows the highest stable (non-draft,
   non-prerelease) release; `track: commits` follows the default branch, and `ported` and
   `reviewed` are then full 40-character commit SHAs. `reviewed` means: every upstream change up to
   this ref was looked at and either ported, skipped with a reason, or turned into a decision. It
   advances only through a merged backport PR, never by hand.

A scheduled check (`backport-check` workflow, the 1st and 15th of each month at 04:00 UTC, also
runnable by hand) compares each `origin.yml` with its upstream and opens or updates one
`backport-check` issue per extension that has new upstream changes, a license change or an archived
upstream. The [`/backport` skill](../../.claude/skills/backport/SKILL.md) analyses such an issue,
ports what is worth porting and opens a PR targeting `develop`. Backport PRs are labelled
`backport` and never auto-merge; a person reviews and merges them. The files a backport adds
get the same attribution as the original port: original header, the `Ported from` line, the
extension `NOTICE` file list, the root `NOTICE` "Used in:" entry and the README `## Development`
section.

Reimplementing an idea from scratch needs none of this, but name the inspiration in the README
when it is substantial.

## Review

The PR description states the source and license of everything not written for this repository.
Reviewers block a PR that lacks this. Contributors and agents: if the origin or license of a
snippet is unknown, do not include it.
