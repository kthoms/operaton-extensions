#!/usr/bin/env python3
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Backport check: find new upstream work for the ported extensions.

Only the Python standard library is used (CI runs it on the runner's plain python3).

Every ported extension records its upstream in a flat ``<kind>/<name>/origin.yml``. This module
loads and validates those files; it never substitutes a default for a missing or malformed
value, so a broken origin fails by file and key instead of reading as "nothing new".
"""

import re
import sys
from dataclasses import dataclass
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / ".github" / "scripts"))

import ext  # noqa: E402  (shared flat-YAML parser; ext.py itself is not changed)

KINDS = ("plugins", "connectors", "clients")
ORIGIN_FILE = "origin.yml"
REQUIRED_KEYS = ("repo", "license", "track", "ported", "reviewed", "archived")
OPTIONAL_KEYS = ("path",)
TRACKS = ("releases", "commits")

REPO_RE = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
FULL_SHA_RE = re.compile(r"^[0-9a-f]{40}$")


@dataclass(frozen=True)
class Origin:
    ext: str
    repo: str
    path: str | None
    license: str
    track: str
    ported: str
    reviewed: str
    archived: bool


def _check_repo(value: str) -> bool:
    return bool(REPO_RE.match(value)) and all(part not in (".", "..") for part in value.split("/"))


def _check_path(value: str) -> bool:
    if value.startswith("/") or "\\" in value:
        return False
    return all(segment not in ("", ".", "..") for segment in value.split("/"))


def load_origin(ext_dir: Path, root: Path) -> Origin:
    """Load and validate ``ext_dir/origin.yml``; ``root`` is the repository root.

    Raises ValueError naming the file and the offending key.
    """
    ext_dir, root = Path(ext_dir), Path(root)
    file = ext_dir / ORIGIN_FILE
    if not file.is_file():
        raise ValueError(f"{file}: missing")
    data = ext.parse_manifest(file)  # ValueError for duplicate keys, indented lines, bad syntax

    def fail(key: str, message: str) -> ValueError:
        return ValueError(f"{file}: '{key}' {message}")

    for key in data:
        if key not in REQUIRED_KEYS and key not in OPTIONAL_KEYS:
            raise fail(key, "is not a known key (known: " + ", ".join(REQUIRED_KEYS + OPTIONAL_KEYS) + ")")
    for key, value in data.items():
        if isinstance(value, list):
            raise fail(key, "must be a single non-empty value")
    for key in REQUIRED_KEYS:
        if key not in data:
            raise fail(key, "is required but missing")
    for key, value in data.items():
        if value.strip() == "":
            raise fail(key, "must not be empty")

    repo, license_id, track = data["repo"], data["license"], data["track"]
    ported, reviewed, archived = data["ported"], data["reviewed"], data["archived"]
    path = data.get("path")

    if not _check_repo(repo):
        raise fail("repo", f"must be owner/name on GitHub, got '{repo}'")
    if path is not None and not _check_path(path):
        raise fail("path", f"must be a relative path without '..', empty or leading '/' segments, got '{path}'")
    if track not in TRACKS:
        raise fail("track", f"must be one of {', '.join(TRACKS)}, got '{track}'")
    if archived not in ("true", "false"):
        raise fail("archived", f"must be true or false, got '{archived}'")
    if track == "commits":
        for key, value in (("ported", ported), ("reviewed", reviewed)):
            if not FULL_SHA_RE.match(value):
                raise fail(key, f"must be a full 40-hex commit SHA on the commits track, got '{value}'")

    return Origin(
        ext=ext_dir.resolve().relative_to(root.resolve()).as_posix(),
        repo=repo,
        path=path,
        license=license_id,
        track=track,
        ported=ported,
        reviewed=reviewed,
        archived=archived == "true",
    )


def find_origins(root: Path) -> list[Origin]:
    """Every ``{plugins,connectors,clients}/*/origin.yml`` below ``root``, sorted by extension."""
    root = Path(root)
    origins = [load_origin(file.parent, root)
               for kind in KINDS
               for file in sorted((root / kind).glob(f"*/{ORIGIN_FILE}"))]
    return sorted(origins, key=lambda origin: origin.ext)
