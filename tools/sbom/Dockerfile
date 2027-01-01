# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Never built: the container images .github/scripts/sbom.sh runs, one stage each, so that Dependabot
# (docker, /tools/sbom) keeps their versions and digests current. sbom.sh reads the image of each stage
# from the FROM line with its stage name.

# trivy: the SBOM of the php client (composer.lock) and of the ruby client (a runtime-only Gemfile.lock),
# as operaton/operaton scans its npm frontends; run without the vulnerability scanner
FROM aquasec/trivy:0.77.0@sha256:6c905f47039ccead7e05e9c452b9a880e02d5a410d7eb6b70fa71fd9f7f54a36 AS trivy

# CycloneDX CLI: validates every SBOM against the CycloneDX schema (cyclonedx validate --fail-on-errors)
FROM cyclonedx/cyclonedx-cli:0.33.1@sha256:252c2e26f468c25fea1e63ecde1bc3198ad6e9dbb57f5ed3236bddcb2281b3a7 AS cyclonedx-cli
