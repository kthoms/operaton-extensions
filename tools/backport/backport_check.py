#!/usr/bin/env python3
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Backport check: find new upstream work for the ported extensions.

Only the Python standard library is used (CI runs it on the runner's plain python3).

Every ported extension records its upstream in a flat ``<kind>/<name>/origin.yml``. This module
loads and validates those files; it never substitutes a default for a missing or malformed
value, so a broken origin fails by file and key instead of reading as "nothing new".

The GitHub REST query layer (``GitHub``, ``repo_state``, ``latest_ref``, ``new_commits``,
``releases_between``, ``license_state``) raises ``GitHubError`` for every failure (HTTP error,
rate limit, unexpected response shape, unreachable ``reviewed``); it never returns an empty
result in place of an error. Error text carries the status and the API path only.
"""

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from typing import Any

if sys.version_info < (3, 10):  # the module uses 3.10 syntax (``X | None``): fail clearly, not with a TypeError
    sys.exit(f"error: backport_check.py needs Python 3.10 or newer, found {sys.version.split()[0]}")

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


# --------------------------------------------------------------------------------------------
# GitHub REST query layer
# --------------------------------------------------------------------------------------------

API_HOST = "api.github.com"
MIN_RATE_LIMIT_REMAINING = 50
PER_PAGE = 100
MAX_TAG_DEREFERENCES = 5
NOASSERTION = "NOASSERTION"
LICENSE_PREFIXES = ("LICENSE", "LICENCE", "NOTICE", "COPYING")  # matched case-insensitively
_NEXT_LINK_RE = re.compile(r'<([^>]*)>\s*;\s*rel="next"')
_VERSION_RE = re.compile(r"^v?(\d+(?:\.\d+)*)$")
# A numeric version followed by a pre-release/build suffix (-alpha1, -rc.1, .alpha.2, .M1, +build5).
_SUFFIXED_VERSION_RE = re.compile(r"^v?\d+(?:\.\d+)*(?:[-+]|\.[A-Za-z])")


class GitHubError(Exception):
    """A failed GitHub query. ``status`` is the HTTP status when there was one."""

    def __init__(self, message: str, status: int | None = None):
        super().__init__(message)
        self.status = status


@dataclass(frozen=True)
class Ref:
    name: str
    sha: str
    date: str


@dataclass(frozen=True)
class Commit:
    sha: str
    date: str
    title: str
    url: str


@dataclass(frozen=True)
class Release:
    tag: str
    date: str
    url: str
    body: str


@dataclass(frozen=True)
class LicenseState:
    spdx: str
    changed_files: list[str]


@dataclass(frozen=True)
class RepoState:
    archived: bool
    default_branch: str


def _same_origin(url: str, host: str | None, port: int | None) -> bool:
    parts = urllib.parse.urlsplit(url)
    return parts.scheme == "https" and parts.hostname == host and parts.port in (None, port)


class _SameHostRedirects(urllib.request.HTTPRedirectHandler):
    """Follows a redirect only to the API host (so the Authorization header never leaves it)."""

    def __init__(self, host: str | None, port: int | None):
        self._host, self._port = host, port

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not _same_origin(newurl, self._host, self._port):
            raise GitHubError(f"refusing redirect (HTTP {code}) to a foreign host after "
                              f"{req.get_method()} {urllib.parse.urlsplit(req.full_url).path}", status=code)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


class GitHub:
    """Minimal GitHub REST client over an injectable ``opener`` (``urllib.request.urlopen``).

    Every request goes through ``_send``, which counts it, checks ``X-RateLimit-Remaining`` and turns
    every failure into a ``GitHubError`` carrying the status and API path only (never headers, never
    the token). ``dry_run`` makes ``post``/``patch`` refuse here, at the transport.
    """

    def __init__(self, token: str, dry_run: bool = False, base: str = "https://api.github.com",
                 opener=None):
        self._token = token
        self.dry_run = dry_run
        self._base = base.rstrip("/")
        parts = urllib.parse.urlsplit(self._base)
        self._host, self._port = parts.hostname, parts.port or 443
        if opener is None:
            opener = urllib.request.build_opener(_SameHostRedirects(self._host, self._port)).open
        self._opener = opener
        self.requests = 0

    def _url(self, path: str, params: dict | None) -> str:
        url = f"{self._base}/{path.lstrip('/')}"
        if params:
            url += "?" + urllib.parse.urlencode(params, quote_via=urllib.parse.quote)
        return url

    def _send(self, method: str, url: str, body: Any = None) -> tuple[Any, Any]:
        label = f"{method} {urllib.parse.urlsplit(url).path}"
        data = None if body is None else json.dumps(body).encode("utf-8")
        headers = {
            "Authorization": f"Bearer {self._token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "operaton-extensions-backport-check",
        }
        if data is not None:
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(url, data=data, headers=headers, method=method)
        self.requests += 1
        try:
            with self._opener(request, timeout=30) as response:
                status, response_headers, raw = response.status, response.headers, response.read()
        except urllib.error.HTTPError as error:
            error.close()
            try:
                self._check_rate_limit(error.headers, label)
            except GitHubError as limit:
                raise limit from None
            raise GitHubError(f"HTTP {error.code} for {label}", status=error.code) from None
        except (urllib.error.URLError, OSError) as error:
            raise GitHubError(f"network error ({type(error).__name__}) for {label}") from None
        if status >= 400:
            self._check_rate_limit(response_headers, label)
            raise GitHubError(f"HTTP {status} for {label}", status=status)
        self._check_rate_limit(response_headers, label, required=True)
        if not raw:
            return None, response_headers
        try:
            return json.loads(raw), response_headers
        except ValueError:
            raise GitHubError(f"response is not JSON for {label}", status=status) from None

    @staticmethod
    def _check_rate_limit(headers, label: str, required: bool = False) -> int | None:
        value = headers.get("X-RateLimit-Remaining") if headers is not None else None
        if value is None:
            if required:
                raise GitHubError(f"missing X-RateLimit-Remaining header for {label}")
            return None
        try:
            remaining = int(value)
        except ValueError:
            raise GitHubError(f"unreadable X-RateLimit-Remaining header for {label}") from None
        if remaining < MIN_RATE_LIMIT_REMAINING:
            raise GitHubError(f"rate limit nearly exhausted ({remaining} remaining, minimum "
                              f"{MIN_RATE_LIMIT_REMAINING}) at {label}")
        return remaining

    def get(self, path: str, params: dict | None = None) -> Any:
        return self._send("GET", self._url(path, params))[0]

    def get_pages(self, path: str, params: dict | None = None) -> list[Any]:
        """Every page body of a paginated GET, following ``Link: rel="next"`` on the API host only."""
        url, pages = self._url(path, params), []
        while url:
            body, headers = self._send("GET", url)
            pages.append(body)
            url = self._next_url(headers, url)
        return pages

    def _next_url(self, headers, current: str) -> str | None:
        match = _NEXT_LINK_RE.search(headers.get("Link") or "")
        if not match:
            return None
        if not _same_origin(match.group(1), self._host, self._port):
            raise GitHubError(f"refusing Link next to a foreign host after GET "
                              f"{urllib.parse.urlsplit(current).path}")
        return match.group(1)

    def get_all(self, path: str, params: dict | None = None) -> list:
        items: list = []
        for page in self.get_pages(path, params):
            if not isinstance(page, list):
                raise GitHubError(f"expected a JSON list from GET /{path.lstrip('/')}")
            items.extend(page)
        return items

    def post(self, path: str, body: Any) -> Any:
        return self._write("POST", path, body)

    def patch(self, path: str, body: Any) -> Any:
        return self._write("PATCH", path, body)

    def _write(self, method: str, path: str, body: Any) -> Any:
        if self.dry_run:
            raise GitHubError("dry run: write refused")
        return self._send(method, self._url(path, None), body)[0]


def _q(segment: str) -> str:
    """URL-encode one path segment (a ref name may contain '/')."""
    return urllib.parse.quote(segment, safe="")


def _check_sha(sha: Any, where: str) -> str:
    if not isinstance(sha, str) or not FULL_SHA_RE.match(sha):
        raise GitHubError(f"unexpected response from {where}: sha is not a 40-hex commit id")
    return sha


def _field(data: Any, *keys: str, where: str) -> Any:
    """``data[k1][k2]...``; a missing key or a non-object raises GitHubError naming ``where``."""
    for key in keys:
        if not isinstance(data, dict) or key not in data or data[key] is None:
            raise GitHubError(f"unexpected response from {where}: '{'.'.join(keys)}' missing")
        data = data[key]
    return data


def _version_key(tag: str) -> tuple[int, ...]:
    match = _VERSION_RE.match(tag)
    if not match:
        raise GitHubError(f"unparseable release tag '{tag}' (expected [v]MAJOR[.MINOR[.PATCH...]])")
    parts = [int(part) for part in match.group(1).split(".")]
    while len(parts) > 1 and parts[-1] == 0:
        parts.pop()
    return tuple(parts)


def _stable_releases(gh, origin: Origin) -> list[dict]:
    """Stable (not draft, pre-release or suffixed) releases whose tag is a version; other tags are skipped, loudly."""
    releases = gh.get_all(f"repos/{origin.repo}/releases", {"per_page": PER_PAGE})
    kept = []
    for release in releases:
        tag = _field(release, "tag_name", where="releases")
        if release.get("draft") or release.get("prerelease") or _SUFFIXED_VERSION_RE.match(tag):
            continue
        if not _VERSION_RE.match(tag):
            print(f"skipping release {tag}: not a version tag", file=sys.stderr)
            continue
        kept.append(release)
    return kept


def _at(origin: Origin, latest: Ref) -> str:
    """The ref to query contents and license at: the tag on the releases track, the HEAD sha on commits."""
    return latest.name if origin.track == "releases" else latest.sha


def repo_state(gh, origin: Origin) -> RepoState:
    where = f"repos/{origin.repo}"
    data = gh.get(where)
    archived = _field(data, "archived", where=where)
    default_branch = _field(data, "default_branch", where=where)
    if not isinstance(archived, bool):
        raise GitHubError(f"unexpected response from {where}: 'archived' is not a boolean")
    if archived != origin.archived and origin.archived:
        raise GitHubError(f"{origin.ext}: upstream is no longer archived: set archived: false in origin.yml")
    if archived != origin.archived:
        raise GitHubError(f"{origin.ext}: upstream {origin.repo} archived={str(archived).lower()} but "
                          f"origin.yml records archived={str(origin.archived).lower()}")
    return RepoState(archived=archived, default_branch=default_branch)


def _resolve_tag(gh, origin: Origin, tag: str) -> str:
    where = f"repos/{origin.repo}/git/ref/tags/{_q(tag)}"
    obj = _field(gh.get(where), "object", where=where)
    for _ in range(MAX_TAG_DEREFERENCES):
        kind, sha = _field(obj, "type", where=where), _field(obj, "sha", where=where)
        _check_sha(sha, where)
        if kind == "commit":
            return sha
        if kind != "tag":
            raise GitHubError(f"tag '{tag}' of {origin.repo} points at a {kind}, not a commit")
        where = f"repos/{origin.repo}/git/tags/{sha}"
        obj = _field(gh.get(where), "object", where=where)
    raise GitHubError(f"tag '{tag}' of {origin.repo} nests more than {MAX_TAG_DEREFERENCES} annotated tags")


def latest_ref(gh, origin: Origin, state: RepoState) -> Ref:
    """The upstream point to compare against: highest stable release (by version) or default-branch HEAD."""
    if origin.track == "commits":
        where = f"repos/{origin.repo}/commits/{_q(state.default_branch)}"
        head = gh.get(where)
        return Ref(name=state.default_branch, sha=_check_sha(_field(head, "sha", where=where), where),
                   date=_field(head, "commit", "committer", "date", where=where))
    stable = _stable_releases(gh, origin)
    if not stable:
        raise GitHubError(f"{origin.repo} has no stable release")
    best = max(stable, key=lambda release: _version_key(_field(release, "tag_name", where="releases")))
    tag = best["tag_name"]
    return Ref(name=tag, sha=_resolve_tag(gh, origin, tag), date=_field(best, "created_at", where="releases"))


def _commit(raw: dict, where: str) -> Commit:
    message = _field(raw, "commit", "message", where=where)
    return Commit(sha=_check_sha(_field(raw, "sha", where=where), where),
                  date=_field(raw, "commit", "committer", "date", where=where),
                  title=message.split("\n", 1)[0],
                  url=_field(raw, "html_url", where=where))


def new_commits(gh, origin: Origin, latest: Ref) -> list[Commit]:
    """Commits in ``reviewed..latest`` (oldest first), restricted to ``origin.path`` when set.

    One compare call (all pages); ``reviewed`` that is not an ancestor of ``latest`` is a failure.
    """
    where = f"repos/{origin.repo}/compare/{_q(origin.reviewed)}...{_q(latest.sha)}"
    pages = gh.get_pages(where, {"per_page": PER_PAGE})
    status = _field(pages[0], "status", where=where)
    if status not in ("ahead", "identical"):
        raise GitHubError(f"{origin.ext}: reviewed '{origin.reviewed}' is not an ancestor of "
                          f"{latest.name} in {origin.repo} (compare status '{status}')")
    commits = [_commit(raw, where) for page in pages for raw in _field(page, "commits", where=where)]
    total = _field(pages[0], "total_commits", where=where)
    if len(commits) != total:
        raise GitHubError(f"{origin.ext}: compare read {len(commits)} of {total} commits "
                          f"(truncated) for /{where}")
    if origin.path is None or not commits:
        return commits
    # bound the listing with ``since`` = the oldest committer date in the compare set: every commit
    # being intersected is at least that new, so the result is exact and pagination still stops early
    since = min(commit.date for commit in commits)
    history = gh.get_all(f"repos/{origin.repo}/commits",
                         {"sha": latest.sha, "path": origin.path, "since": since, "per_page": PER_PAGE})
    touching = {_field(raw, "sha", where="commits") for raw in history}
    return [commit for commit in commits if commit.sha in touching]


def releases_between(gh, origin: Origin, latest: Ref) -> list[Release]:
    """Stable releases newer than ``reviewed`` up to ``latest``, oldest version first; ``[]`` on commits."""
    if origin.track == "commits":
        return []
    low, high = _version_key(origin.reviewed), _version_key(latest.name)
    selected = []
    for raw in _stable_releases(gh, origin):
        tag = _field(raw, "tag_name", where="releases")
        key = _version_key(tag)
        if low < key <= high:
            selected.append((key, Release(tag=tag, date=_field(raw, "created_at", where="releases"),
                                          url=_field(raw, "html_url", where="releases"),
                                          body=raw.get("body") or "")))
    return [release for _, release in sorted(selected, key=lambda pair: pair[0])]


def _license_blobs(gh, origin: Origin, directory: str, ref: str) -> dict[str, str] | None:
    """Name -> blob sha of the LICENSE*/NOTICE* files in ``directory`` at ``ref``; None when it does not exist."""
    where = f"repos/{origin.repo}/contents" + (f"/{urllib.parse.quote(directory, safe='/')}" if directory else "")
    try:
        listing = gh.get(where, {"ref": ref})
    except GitHubError as error:
        if error.status == 404:
            return None
        raise
    if not isinstance(listing, list):
        raise GitHubError(f"expected a directory listing from GET /{where}")
    return {_field(entry, "name", where=where): _field(entry, "sha", where=where)
            for entry in listing
            if entry.get("type") == "file" and entry.get("name", "").upper().startswith(LICENSE_PREFIXES)}


def license_state(gh, origin: Origin, latest: Ref) -> LicenseState:
    """SPDX id at ``latest`` and the LICENSE*/NOTICE* files that differ between ``reviewed`` and ``latest``."""
    at = _at(origin, latest)
    where = f"repos/{origin.repo}/license"
    try:
        body = gh.get(where, {"ref": at})
        if not isinstance(body, dict) or "license" not in body:
            raise GitHubError(f"unexpected response from {where}: 'license' missing")
        license_obj = body["license"]
        spdx = NOASSERTION if license_obj is None else license_obj.get("spdx_id") or NOASSERTION
    except GitHubError as error:
        if error.status != 404:
            raise
        spdx = NOASSERTION
    changed: list[str] = []
    for directory in ("", origin.path) if origin.path else ("",):
        before = _license_blobs(gh, origin, directory, origin.reviewed)
        after = _license_blobs(gh, origin, directory, at)
        label = directory or "."
        if before is None and after is None:
            raise GitHubError(f"{origin.ext}: directory '{label}' of {origin.repo} exists at neither "
                              f"'{origin.reviewed}' nor '{at}'")
        if before is None or after is None:
            end = "reviewed" if before is None else "latest"
            changed.append(f"{label}/ (directory missing at {end})")
            continue
        for name in sorted(set(before) | set(after)):
            if before.get(name) != after.get(name):
                changed.append(name if not directory else f"{directory}/{name}")
    return LicenseState(spdx=spdx, changed_files=changed)


def license_changed(origin: Origin, state: LicenseState) -> bool:
    """A license change: SPDX differs from the recorded one (NOASSERTION counts as an id), or any file changed."""
    return state.spdx != origin.license or bool(state.changed_files)


# --------------------------------------------------------------------------------------------
# Check, issue rendering, issue sync
# --------------------------------------------------------------------------------------------

ISSUE_BODY_CAP = 60000
PROSE_CAP = 20000
ZWSP = "​"
_HTML_COMMENT_RE = re.compile(r"<!--(?:-?>|.*?(?:--!?>|\Z))", re.DOTALL)


@dataclass(frozen=True)
class CheckResult:
    origin: Origin
    latest: Ref
    commits: list[Commit]
    releases: list[Release]
    license: LicenseState


def check_path_exists(gh, origin: Origin, latest: Ref) -> None:
    """A moved or removed upstream path fails the extension instead of reading as "nothing new"."""
    if not origin.path:
        return
    at = _at(origin, latest)
    where = f"repos/{origin.repo}/contents/{urllib.parse.quote(origin.path, safe='/')}"
    try:
        gh.get(where, {"ref": at})
    except GitHubError as error:
        if error.status == 404:
            raise GitHubError(f"{origin.ext}: upstream path {origin.path} not found at {at}: "
                              f"update origin.yml") from None
        raise


def check(gh, origin: Origin) -> CheckResult:
    """Everything new upstream since ``origin.reviewed``; raises GitHubError, never returns "nothing" on error."""
    state = repo_state(gh, origin)
    latest = latest_ref(gh, origin, state)
    check_path_exists(gh, origin, latest)
    return CheckResult(origin=origin, latest=latest, commits=new_commits(gh, origin, latest),
                       releases=releases_between(gh, origin, latest),
                       license=license_state(gh, origin, latest))


def needs_issue(result: CheckResult) -> bool:
    return bool(result.commits) or license_changed(result.origin, result.license)


def _neutralise(text: str) -> str:
    """Strip HTML comments (an unterminated one to the end) and defuse mentions and references."""
    while True:  # stripping can splice a new comment together ("<!<!--x-->--"): repeat until stable
        stripped = _HTML_COMMENT_RE.sub("", text)
        if stripped == text:
            break
        text = stripped
    text = text.replace("<!--", "&lt;!--")  # nothing left can open a comment
    return text.replace("@", "@" + ZWSP).replace("#", "#" + ZWSP)


def sanitize(text: str, cap: int = ISSUE_BODY_CAP) -> str:
    """Make upstream text safe to post: no live comments, mentions or references; at most ``cap`` characters."""
    text = _neutralise(text)
    if len(text) <= cap:
        return text
    suffix = f"\n… truncated ({len(text)} characters)"
    if cap < len(suffix):
        raise ValueError(f"cap {cap} is smaller than the truncation suffix ({len(suffix)} characters)")
    keep = cap - len(suffix)
    cut = len(text) - keep
    return text[:keep] + f"\n… truncated ({cut} characters)"


def _fence(text: str) -> str:
    """Prose in a fenced block whose fence is longer than any backtick run inside it."""
    longest = max((len(run) for run in re.findall(r"`+", text)), default=0)
    fence = "`" * max(3, longest + 1)
    return f"{fence}\n{text}\n{fence}"


def _prose(text: str) -> str:
    return _fence(sanitize(text, PROSE_CAP).strip("\n") or "(empty)")


def marker(ext_name: str) -> str:
    return f"<!-- backport-check: {ext_name} -->"


def _compare_url(r: CheckResult) -> str:
    return (f"https://github.com/{r.origin.repo}/compare/{_q(r.origin.reviewed)}..."
            f"{_q(_at(r.origin, r.latest))}")


def issue_title(r: CheckResult) -> str:
    return (f"Backport check: {r.origin.ext} ({r.origin.repo}) "
            f"{r.origin.reviewed}..{_neutralise(_at(r.origin, r.latest))}")


def issue_body(r: CheckResult) -> str:
    """The issue body: marker line, license warning, range, compare link, releases, commits; capped.

    Only upstream text goes through ``sanitize``; the marker and the issue's own structure never do.
    """
    o = r.origin
    head = [marker(o.ext)]
    if license_changed(o, r.license):
        lines = [f"SPDX id now: {r.license.spdx} (recorded: {o.license})"]
        lines += [f"changed: {name}" for name in r.license.changed_files]
        head += ["", "## License change: stop and decide before porting", "", _prose("\n".join(lines))]
    scope = f" under `{o.path}`" if o.path else ""
    head += ["", "## Range", "",
             f"`{o.reviewed}`..`{_at(o, r.latest).replace('`', '')}` of {o.repo}{scope}", "",
             f"Compare: {_compare_url(r)}"]
    blocks = []
    for index, release in enumerate(r.releases):
        block = [""] if index else ["", "## Releases", ""]
        block += [f"### {_neutralise(release.tag)}",
                  f"https://github.com/{o.repo}/releases/tag/{_q(release.tag)}", "", _prose(release.body)]
        blocks.append("\n".join(block))
    for index, c in enumerate(r.commits):
        block = [""] if index else ["", "## Commits", ""]
        block += [f"- https://github.com/{o.repo}/commit/{c.sha}", "", _prose(c.title)]
        blocks.append("\n".join(block))
    text = "\n".join(head)
    full = text + "".join("\n" + block for block in blocks)
    if len(full) <= ISSUE_BODY_CAP:
        return full
    reserve = len(f"\n\n… truncated, {len(blocks)} more: {_compare_url(r)}")
    kept = 0
    for block in blocks:
        if len(text) + len(block) + 1 + reserve > ISSUE_BODY_CAP:
            break
        text += "\n" + block
        kept += 1
    return text + f"\n\n… truncated, {len(blocks) - kept} more: {_compare_url(r)}"


def sync_issue(gh, own_repo: str, r: CheckResult, author: str, label: str) -> str:
    """Create, update or close the check issue of ``r.origin.ext``; the body belongs to this function."""
    first_line = marker(r.origin.ext)
    open_issues = gh.get_all(f"repos/{own_repo}/issues", {"labels": label, "state": "open", "per_page": PER_PAGE})
    matching = [i for i in open_issues
                     if "pull_request" not in i
                     and (i.get("user") or {}).get("login") == author
                     and (i.get("body") or "").split("\n", 1)[0].rstrip("\r") == first_line]
    if len(matching) > 1:
        raise ValueError(f"{r.origin.ext}: several open issues carry the marker, close the duplicates: "
                         + ", ".join(f"#{i['number']}" for i in matching))
    existing = matching[0] if matching else None
    dry = getattr(gh, "dry_run", False)
    if needs_issue(r):
        title, body = issue_title(r), issue_body(r)
        if existing is None:
            if dry:
                return "would create"
            created = gh.post(f"repos/{own_repo}/issues", {"title": title, "body": body, "labels": [label]})
            return f"created #{_field(created, 'number', where='create issue')}"
        number = existing["number"]
        if existing.get("title") == title and existing.get("body") == body:
            return "unchanged"
        if dry:
            return f"would update #{number}"
        gh.patch(f"repos/{own_repo}/issues/{number}", {"title": title, "body": body})
        return f"updated #{number}"
    if existing is None:
        return "unchanged"
    number = existing["number"]
    if dry:
        return f"would close #{number}"
    gh.patch(f"repos/{own_repo}/issues/{number}", {"state": "closed"})
    gh.post(f"repos/{own_repo}/issues/{number}/comments",
            {"body": f"upstream fully reviewed at `{r.origin.reviewed}`"})
    return f"closed #{number}"


# --------------------------------------------------------------------------------------------
# CLI
# --------------------------------------------------------------------------------------------

def _run_check(args) -> int:
    token = os.environ.get("GITHUB_TOKEN")
    if not token:
        print("error: GITHUB_TOKEN is not set", file=sys.stderr)
        return 2
    repo = args.repo or os.environ.get("GITHUB_REPOSITORY")
    if not repo:
        print("error: --repo is not given and GITHUB_REPOSITORY is not set", file=sys.stderr)
        return 2
    gh = GitHub(token, dry_run=args.dry_run)
    failures: list[str] = []
    rows: list[tuple[str, str]] = []
    root = Path(args.root)
    files = sorted((file for kind in KINDS for file in (root / kind).glob(f"*/{ORIGIN_FILE}")),
                   key=lambda file: file.parent.relative_to(root).as_posix())
    for file in files:
        name = file.parent.relative_to(root).as_posix()
        try:
            origin = load_origin(file.parent, root)
            if origin.archived:
                repo_state(gh, origin)  # one metadata read: fails when upstream is no longer archived
                outcome = "skipped (archived)"
            else:
                outcome = sync_issue(gh, repo, check(gh, origin), args.issue_author, args.label)
        except (GitHubError, ValueError) as error:
            failures.append(f"{name}: {error}")
            outcome = f"FAILED: {error}"
        rows.append((name, outcome))
        print(f"{name}: {outcome}")
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        lines = ["## Backport check", "", "| Extension | Result |", "| --- | --- |"]
        lines += [f"| {name} | {outcome.replace('|', '/')} |" for name, outcome in rows]
        lines += ["", f"GitHub API requests: {gh.requests}", ""]
        with open(summary, "a", encoding="utf-8") as handle:
            handle.write("\n".join(lines))
    if failures:
        print(f"\n{len(failures)} extension(s) failed:", file=sys.stderr)
        for failure in failures:
            print(f"  {failure}", file=sys.stderr)
        return 1
    return 0


def _fenced_capped(text: str, cap: int) -> str:
    """``text`` sanitised and fenced, at most ``cap`` characters; the fence is sized from the truncated text."""
    for inner in (cap - 8, (cap - 4) // 3):
        # first try: a 3-backtick fence's room; if the kept text holds a long backtick run the fence
        # outgrows that room, so fall back to the room that fits even an all-backtick text
        out = _fence(sanitize(text, inner))
        if len(out) <= cap:
            return out
    raise ValueError(f"cannot fit a fenced block into {cap} characters")  # unreachable for cap >= 100


LINE_CAP = 120


def sanitize_line(text: str, cap: int = LINE_CAP) -> str:
    """One line of upstream text for a subject, title or progress entry: comments stripped, whitespace
    collapsed, mentions and references defused, at most ``cap`` characters (cut with an ellipsis)."""
    # unfenced output: raw HTML would render, so angle brackets become single guillemets (after comment stripping)
    text = _neutralise(text).replace("<", "\u2039").replace(">", "\u203a")
    text = text.replace("](", "]" + ZWSP + "(")  # no Markdown link or image renders
    text = " ".join(text.split())
    if len(text) <= cap:
        return text
    return text[:cap - 1].rstrip() + "…"


def _run_sanitize(args) -> int:
    if args.line:
        sys.stdout.write(sanitize_line(sys.stdin.read()) + "\n")
        return 0
    sys.stdout.write(_fenced_capped(sys.stdin.read(), ISSUE_BODY_CAP))
    return 0


def main(argv: list[str]) -> int:
    root_default = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(prog="backport_check.py", description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="command")
    check_parser = sub.add_parser("check", help="query upstreams and sync the backport-check issues (default)")
    # The same options on the parser (before the subcommand) and on `check` (after it); the copy on
    # `check` has no default of its own, so it never overwrites a value given before the subcommand.
    for p, unset in ((parser, False), (check_parser, True)):
        def default(value):
            return argparse.SUPPRESS if unset else value
        p.add_argument("--root", default=default(str(root_default)), help="repository root")
        p.add_argument("--repo", default=default(None), help="this repository (default $GITHUB_REPOSITORY)")
        p.add_argument("--dry-run", action="store_true", default=default(False),
                       help="read only, report what would be written")
        p.add_argument("--issue-author", default=default("github-actions[bot]"))
        p.add_argument("--label", default=default("backport-check"))
    sanitize_parser = sub.add_parser("sanitize", help="stdin to stdout: neutralise upstream text for posting")
    sanitize_parser.add_argument("--line", action="store_true",
                                 help="one unfenced line of at most 120 characters (subjects, titles)")
    args = parser.parse_args(argv)
    if args.command == "sanitize":
        return _run_sanitize(args)
    return _run_check(args)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
