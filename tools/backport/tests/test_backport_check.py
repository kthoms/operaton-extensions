# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Tests for tools/backport/backport_check.py (origin.yml loading, GitHub query layer)."""

import email.message
import contextlib
import io
import json
import os
import sys
import tempfile
import unittest
import unittest.mock
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import backport_check  # noqa: E402
from backport_check import (  # noqa: E402
    check, check_path_exists, sanitize_line, CheckResult, Commit, GitHub, GitHubError, LicenseState, Origin, Ref, Release, RepoState, find_origins,
    latest_ref, license_changed, license_state, load_origin, main, needs_issue, new_commits, releases_between, repo_state,
    sanitize, sync_issue)

FIXTURES = Path(__file__).resolve().parent / "fixtures"

SHA_A = "a" * 40
SHA_B = "0123456789abcdef0123456789abcdef01234567"

FULL = """\
repo: cibseven/cibseven
path: engine-plugins/identity-scim
license: Apache-2.0
track: releases
ported: v2.2.0
reviewed: v2.2.0
archived: false
"""


class OriginTestCase(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.root = Path(self._tmp.name)

    def write(self, text, ext="plugins/identity-scim"):
        ext_dir = self.root / ext
        ext_dir.mkdir(parents=True, exist_ok=True)
        (ext_dir / "origin.yml").write_text(text, encoding="utf-8")
        return ext_dir

    def load(self, text, ext="plugins/identity-scim"):
        return load_origin(self.write(text, ext), self.root)

    def assertRejected(self, text, *needles):
        with self.assertRaises(ValueError) as ctx:
            self.load(text)
        message = str(ctx.exception)
        self.assertIn("origin.yml", message)
        for needle in needles:
            self.assertIn(needle, message)


class LoadOriginTest(OriginTestCase):
    def test_loads_full_origin(self):
        self.assertEqual(
            self.load(FULL),
            Origin(ext="plugins/identity-scim", repo="cibseven/cibseven", path="engine-plugins/identity-scim",
                   license="Apache-2.0", track="releases", ported="v2.2.0", reviewed="v2.2.0", archived=False),
        )

    def test_path_optional(self):
        origin = self.load(FULL.replace("path: engine-plugins/identity-scim\n", "").replace("false", "true"))
        self.assertIsNone(origin.path)
        self.assertTrue(origin.archived)

    def test_inline_comments_and_quotes(self):
        origin = self.load(
            'repo: "a/b"   # the source\n'
            "path: 'sub/dir'\n"
            "license: Apache-2.0 # SPDX\n"
            "track: releases\n"
            "ported: 'v1.0'\n"
            'reviewed: "v1.1"\n'
            "archived: false\n")
        self.assertEqual((origin.repo, origin.path, origin.license, origin.ported, origin.reviewed),
                         ("a/b", "sub/dir", "Apache-2.0", "v1.0", "v1.1"))

    def test_sha_value_kept_as_string(self):
        digits = "1234567890" * 4
        origin = self.load(FULL.replace("track: releases", "track: commits")
                           .replace("ported: v2.2.0", f"ported: {digits}")
                           .replace("reviewed: v2.2.0", "reviewed: " + "1" * 39 + "e"))
        self.assertIsInstance(origin.ported, str)
        self.assertEqual(origin.ported, digits)
        self.assertEqual(origin.reviewed, "1" * 39 + "e")

    def test_empty_path_rejected(self):
        self.assertRejected(FULL.replace("path: engine-plugins/identity-scim", "path:"), "path")

    def test_quoted_empty_value_rejected(self):
        for key, current in (("license", "Apache-2.0"), ("ported", "v2.2.0"), ("reviewed", "v2.2.0")):
            for bad in ('""', "''", '" "'):
                with self.subTest(key=key, bad=bad):
                    self.assertRejected(FULL.replace(f"{key}: {current}", f"{key}: {bad}"), key, "empty")

    def test_duplicate_key_rejected(self):
        self.assertRejected(FULL + "license: MIT\n", "license")

    def test_unknown_track_rejected(self):
        self.assertRejected(FULL.replace("track: releases", "track: tags"), "track")

    def test_missing_reviewed_rejected(self):
        self.assertRejected(FULL.replace("reviewed: v2.2.0\n", ""), "reviewed")

    def test_unknown_key_rejected(self):
        self.assertRejected(FULL + "branch: main\n", "branch")

    def test_archived_must_be_bool(self):
        for bad in ("yes", "False", "1", ""):
            with self.subTest(bad=bad):
                self.assertRejected(FULL.replace("archived: false", f"archived: {bad}"), "archived")

    def test_bad_repo_rejected(self):
        for bad in ("a/b/c", "../x", "a/..", "./x", "justname", "a b/c", "a/b/"):
            with self.subTest(bad=bad):
                self.assertRejected(FULL.replace("cibseven/cibseven", bad), "repo")

    def test_path_traversal_rejected(self):
        for bad in ("../x", "a/../b", "/abs", "a//b", "a\\b"):
            with self.subTest(bad=bad):
                self.assertRejected(FULL.replace("engine-plugins/identity-scim", bad), "path")

    def test_commits_track_requires_full_sha(self):
        commits = FULL.replace("track: releases", "track: commits")
        for bad in ("abc1234", "v1.0", SHA_A.upper(), SHA_A + "0"):
            with self.subTest(bad=bad):
                self.assertRejected(commits.replace("ported: v2.2.0", f"ported: {bad}")
                                    .replace("reviewed: v2.2.0", f"reviewed: {SHA_A}"), "ported")
                self.assertRejected(commits.replace("ported: v2.2.0", f"ported: {SHA_A}")
                                    .replace("reviewed: v2.2.0", f"reviewed: {bad}"), "reviewed")
        origin = self.load(commits.replace("ported: v2.2.0", f"ported: {SHA_A}")
                           .replace("reviewed: v2.2.0", f"reviewed: {SHA_B}"))
        self.assertEqual((origin.ported, origin.reviewed), (SHA_A, SHA_B))


class FindOriginsTest(OriginTestCase):
    def test_find_origins_across_kinds_skips_missing(self):
        self.write(FULL, "plugins/zeta")
        self.write(FULL.replace("cibseven/cibseven", "x/y"), "clients/go")
        self.write(FULL, "connectors/mail")
        (self.root / "plugins" / "no-origin").mkdir()
        (self.root / "clients" / "go" / "nested").mkdir()
        self.write(FULL, "other/ignored")
        origins = find_origins(self.root)
        self.assertEqual([o.ext for o in origins], ["clients/go", "connectors/mail", "plugins/zeta"])
        self.assertEqual(origins[0].repo, "x/y")

    def test_find_origins_propagates_invalid_file(self):
        self.write("repo: a/b\n", "plugins/broken")
        with self.assertRaises(ValueError):
            find_origins(self.root)


# --------------------------------------------------------------------------------------------
# GitHub query layer: helpers
# --------------------------------------------------------------------------------------------

API = "https://api.github.com"
LATEST_SHA = "8e08ef66f5f62a52a9ef45b2b3eff8dfce1a80ba"  # v3.1.0 of camunda-external-task-client-js


def fx(name):
    return json.loads((FIXTURES / name).read_text(encoding="utf-8"))


def origin(**overrides):
    values = dict(ext="plugins/x", repo="o/r", path=None, license="Apache-2.0", track="releases",
                  ported="v1.0.0", reviewed="v3.0.1", archived=False)
    values.update(overrides)
    return Origin(**values)


LATEST = Ref("v3.1.0", LATEST_SHA, "2024-04-03T08:47:08Z")


class FakeResponse:
    def __init__(self, status, headers, raw):
        self.status, self.headers, self._raw = status, headers, raw

    def read(self):
        return self._raw

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


def ok(body, **headers):
    return 200, headers, body


class FakeOpener:
    """Serves ``{url: (status, headers, body)}``; any other URL fails the test. No network."""

    def __init__(self, routes):
        self.routes, self.requests = routes, []

    def __call__(self, request, timeout=None):
        self.requests.append(request)
        url = request.full_url
        if url not in self.routes:
            raise AssertionError(f"unexpected request {request.get_method()} {url}")
        status, headers, body = self.routes[url]
        message = email.message.Message()
        for key, value in {"X-RateLimit-Remaining": "4000", **headers}.items():
            message[key] = value
        if status >= 400:
            raise urllib.error.HTTPError(url, status, "error", message, io.BytesIO(b""))
        return FakeResponse(status, message, json.dumps(body).encode("utf-8"))

    @property
    def urls(self):
        return [request.full_url for request in self.requests]


class Pages(list):
    """A route value that is several pages of one paginated resource."""


def route(api_path, /, **params):
    return api_path, tuple(sorted(params.items()))


class FakeGitHub:
    """Higher-level stand-in with get/get_pages/get_all; routes keyed by ``route(path, **params)``."""

    def __init__(self, routes):
        self.routes, self.calls = routes, []

    def _lookup(self, path, params):
        self.calls.append((path, dict(params or {})))
        key = route(path, **(params or {}))
        if key not in self.routes:
            raise AssertionError(f"unexpected request {path} {params}")
        value = self.routes[key]
        if isinstance(value, GitHubError):
            raise value
        return value

    def get(self, path, params=None):
        value = self._lookup(path, params)
        return value[0] if isinstance(value, Pages) else value

    def get_pages(self, path, params=None):
        value = self._lookup(path, params)
        return list(value) if isinstance(value, Pages) else [value]

    def get_all(self, path, params=None):
        return [item for page in self.get_pages(path, params) for item in page]


def release_routes(releases, ref_routes):
    return {route("repos/o/r/releases", per_page=100): releases, **ref_routes}


def releases_fixture():
    return Pages([fx("releases_page1.json")["items"], fx("releases_page2.json")["items"]])


# --------------------------------------------------------------------------------------------
# GitHub query layer: latest ref
# --------------------------------------------------------------------------------------------

class LatestRefTest(unittest.TestCase):
    def test_latest_release_by_version_not_date(self):
        # page 1 holds v2.9.9 (newest by date, a backport), a prerelease, a draft and v3.0.1; page 2 v3.1.0
        gh = FakeGitHub(release_routes(releases_fixture(), {
            route("repos/o/r/git/ref/tags/v3.1.0"): fx("ref_tag_lightweight.json")}))
        ref = latest_ref(gh, origin(), RepoState(False, "main"))
        self.assertEqual(ref.name, "v3.1.0")
        self.assertEqual(ref.sha, LATEST_SHA)
        self.assertEqual(ref.date, fx("releases_page2.json")["items"][0]["created_at"])

    def test_releases_paginated_highest_on_page_two(self):
        link = f'<{API}/repos/o/r/releases?per_page=100&page=2>; rel="next"'
        opener = FakeOpener({
            f"{API}/repos/o/r/releases?per_page=100": ok(fx("releases_page1.json")["items"], Link=link),
            f"{API}/repos/o/r/releases?per_page=100&page=2": ok(fx("releases_page2.json")["items"]),
            f"{API}/repos/o/r/git/ref/tags/v3.1.0": ok(fx("ref_tag_lightweight.json")),
        })
        gh = GitHub("token", opener=opener)
        ref = latest_ref(gh, origin(), RepoState(False, "main"))
        self.assertEqual(ref.name, "v3.1.0")
        self.assertEqual(gh.requests, 3)

    def test_annotated_tag_dereferenced(self):
        annotated = fx("ref_tag_annotated.json")
        release = [{"tag_name": "1.0.0", "draft": False, "prerelease": False, "created_at": "2020-01-01T00:00:00Z",
                    "html_url": "https://github.com/o/r/releases/tag/1.0.0", "body": ""}]
        gh = FakeGitHub(release_routes(release, {
            route("repos/o/r/git/ref/tags/1.0.0"): annotated,
            route(f"repos/o/r/git/tags/{annotated['object']['sha']}"): fx("git_tag_annotated.json")}))
        ref = latest_ref(gh, origin(reviewed="0.2"), RepoState(False, "main"))
        self.assertEqual(ref.sha, fx("git_tag_annotated.json")["object"]["sha"])
        self.assertNotEqual(ref.sha, annotated["object"]["sha"])
        self.assertEqual(len(gh.calls), 3)

    def test_non_version_stable_tags_are_skipped_with_a_stderr_line(self):
        def rel(tag):
            return {"tag_name": tag, "draft": False, "prerelease": False, "created_at": "2020-01-01T00:00:00Z",
                    "html_url": "u", "body": ""}
        gh = FakeGitHub(release_routes([rel("camunda-bpm-7.23.0"), rel("nightly"), rel("v1.2.3")], {
            route("repos/o/r/git/ref/tags/v1.2.3"): fx("ref_tag_lightweight.json")}))
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            ref = latest_ref(gh, origin(), RepoState(False, "main"))
            between = releases_between(gh, origin(reviewed="v1.0.0"), Ref("v1.2.3", LATEST_SHA, "d"))
        self.assertEqual(ref.name, "v1.2.3")
        self.assertEqual([r.tag for r in between], ["v1.2.3"])
        lines = err.getvalue().splitlines()
        self.assertIn("skipping release camunda-bpm-7.23.0: not a version tag", lines)
        self.assertIn("skipping release nightly: not a version tag", lines)

    def test_only_non_version_stable_tags_fail(self):
        release = [{"tag_name": "latest", "draft": False, "prerelease": False,
                    "created_at": "2020-01-01T00:00:00Z", "html_url": "u", "body": ""}]
        gh = FakeGitHub(release_routes(release, {}))
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaisesRegex(GitHubError, "no stable release"):
            latest_ref(gh, origin(), RepoState(False, "main"))

    def test_api_sha_must_be_40_hex(self):
        gh = FakeGitHub({route("repos/o/r/commits/main"): {
            "sha": "abc", "commit": {"committer": {"date": "2026-12-04T15:29:02Z"}}}})
        with self.assertRaisesRegex(GitHubError, "not a 40-hex"):
            latest_ref(gh, origin(track="commits", reviewed=SHA_A), RepoState(False, "main"))
        release = [{"tag_name": "1.0.0", "draft": False, "prerelease": False, "created_at": "2020-01-01T00:00:00Z",
                    "html_url": "u", "body": ""}]
        gh = FakeGitHub(release_routes(release, {route("repos/o/r/git/ref/tags/1.0.0"): {
            "object": {"type": "commit", "sha": "--upload-pack=x"}}}))
        with self.assertRaisesRegex(GitHubError, "not a 40-hex"):
            latest_ref(gh, origin(reviewed="0.2"), RepoState(False, "main"))
        compare = fx("compare_ahead.json")
        compare["commits"][0]["sha"] = "ZZ"
        gh = FakeGitHub({route(COMPARE, per_page=100): compare})
        with self.assertRaisesRegex(GitHubError, "not a 40-hex"):
            new_commits(gh, origin(), LATEST)

    def test_suffixed_tags_are_prereleases(self):
        def rel(tag):
            return {"tag_name": tag, "draft": False, "prerelease": False, "created_at": "2020-01-01T00:00:00Z",
                    "html_url": "u", "body": ""}
        tags = ["v1.1.0-alpha1", "2.0.0.alpha.2", "v3.0.0-rc.1", "1.2.3+build5", "v4.0.0.M1", "v1.2.3"]
        gh = FakeGitHub(release_routes([rel(t) for t in tags], {
            route("repos/o/r/git/ref/tags/v1.2.3"): fx("ref_tag_lightweight.json")}))
        self.assertEqual(latest_ref(gh, origin(), RepoState(False, "main")).name, "v1.2.3")
        between = releases_between(gh, origin(reviewed="v1.0.0"), Ref("v1.2.3", LATEST_SHA, "d"))
        self.assertEqual([r.tag for r in between], ["v1.2.3"])

    def test_no_stable_release_fails(self):
        gh = FakeGitHub(release_routes([], {}))
        with self.assertRaisesRegex(GitHubError, "no stable release"):
            latest_ref(gh, origin(), RepoState(False, "main"))

    def test_commits_track_uses_default_branch_head(self):
        sha = "6b16d60a90b5e4da0882ca413eacb0b473b0cd4b"
        gh = FakeGitHub({route("repos/o/r/commits/main"): {
            "sha": sha, "commit": {"committer": {"date": "2026-12-04T15:29:02Z"}}}})
        ref = latest_ref(gh, origin(track="commits", reviewed=SHA_A), RepoState(False, "main"))
        self.assertEqual(ref, Ref("main", sha, "2026-12-04T15:29:02Z"))
        self.assertEqual([call[0] for call in gh.calls], ["repos/o/r/commits/main"])


class RepoStateTest(unittest.TestCase):
    def test_returns_state(self):
        gh = FakeGitHub({route("repos/o/r"): fx("repo.json")})
        self.assertEqual(repo_state(gh, origin()), RepoState(archived=False, default_branch="main"))

    def test_archived_mismatch_fails(self):
        gh = FakeGitHub({route("repos/o/r"): {"archived": True, "default_branch": "main"}})
        with self.assertRaisesRegex(GitHubError, "archived=true but origin.yml records archived=false"):
            repo_state(gh, origin())
        gh = FakeGitHub({route("repos/o/r"): fx("repo.json")})
        with self.assertRaisesRegex(GitHubError, "upstream is no longer archived: set archived: false in origin.yml"):
            repo_state(gh, origin(archived=True))

    def test_archived_and_still_archived_is_fine(self):
        gh = FakeGitHub({route("repos/o/r"): {"archived": True, "default_branch": "main"}})
        self.assertEqual(repo_state(gh, origin(archived=True)), RepoState(archived=True, default_branch="main"))


# --------------------------------------------------------------------------------------------
# GitHub query layer: commits and releases between
# --------------------------------------------------------------------------------------------

COMPARE = f"repos/o/r/compare/v3.0.1...{LATEST_SHA}"
OLDEST_DATE = "2023-06-28T10:10:28Z"  # the oldest committer date of compare_ahead.json
SINCE_PARAM = "2023-06-28T10%3A10%3A28Z"


class NewCommitsTest(unittest.TestCase):
    def test_new_commits_from_single_compare(self):
        compare = fx("compare_ahead.json")
        gh = FakeGitHub({route(COMPARE, per_page=100): compare})
        commits = new_commits(gh, origin(), LATEST)
        self.assertEqual(len(commits), 8)
        self.assertEqual([c.sha for c in commits], [c["sha"] for c in compare["commits"]])
        first = compare["commits"][0]
        self.assertEqual(commits[0], Commit(first["sha"], first["commit"]["committer"]["date"],
                                            first["commit"]["message"].split("\n")[0], first["html_url"]))
        self.assertEqual(len(gh.calls), 1)  # one compare, no per-commit calls, no history call without a path

    def test_identical_is_empty(self):
        gh = FakeGitHub({route(COMPARE, per_page=100): fx("compare_identical.json")})
        self.assertEqual(new_commits(gh, origin(), LATEST), [])

    def test_path_filter_intersects_full_history(self):
        compare = fx("compare_ahead.json")
        shas = [c["sha"] for c in compare["commits"]]
        history = Pages([[{"sha": shas[3]}, {"sha": "f" * 40}], [{"sha": shas[0]}, {"sha": shas[6]}]])
        gh = FakeGitHub({route(COMPARE, per_page=100): compare,
                         route("repos/o/r/commits", sha=LATEST_SHA, path="sub/dir", since=OLDEST_DATE, per_page=100): history})
        commits = new_commits(gh, origin(path="sub/dir"), LATEST)
        self.assertEqual([c.sha for c in commits], [shas[0], shas[3], shas[6]])  # compare order kept
        listing = [params for path, params in gh.calls if path == "repos/o/r/commits"]
        self.assertEqual(listing, [{"sha": LATEST_SHA, "path": "sub/dir", "since": OLDEST_DATE, "per_page": 100}])

    def test_old_dated_merge_commit_is_counted(self):
        # reachability, not dates: the old-dated merge is only on page 2 of the path history
        compare = fx("compare_ahead.json")
        merge = compare["commits"][2]
        merge["commit"]["committer"]["date"] = "2019-01-01T00:00:00Z"
        merge["commit"]["message"] = "Merge pull request #7 from a/b\n\nbody"
        shas = [c["sha"] for c in compare["commits"]]
        history_url = f"{API}/repos/o/r/commits?sha={LATEST_SHA}&path=sub%2Fdir&since=2019-01-01T00%3A00%3A00Z&per_page=100"
        opener = FakeOpener({
            f"{API}/{COMPARE}?per_page=100": ok(compare),
            history_url: ok([{"sha": shas[5]}], Link=f'<{history_url}&page=2>; rel="next"'),
            f"{history_url}&page=2": ok([{"sha": "d" * 40}, {"sha": merge["sha"]}]),
        })
        gh = GitHub("token", opener=opener)
        commits = new_commits(gh, origin(path="sub/dir"), LATEST)
        self.assertEqual([c.sha for c in commits], [merge["sha"], shas[5]])
        self.assertEqual(commits[0].date, "2019-01-01T00:00:00Z")
        self.assertEqual(commits[0].title, "Merge pull request #7 from a/b")
        self.assertEqual(gh.requests, 3)
        history_urls = [url for url in opener.urls if "/commits?" in url]
        self.assertEqual(len(history_urls), 2)
        self.assertTrue(all(f"since=2019-01-01T00%3A00%3A00Z" in url for url in history_urls))  # `since` sent, URL-encoded

    def test_since_filtering_endpoint_keeps_an_old_dated_compare_commit(self):
        # reviewed is dated 2023-05; a compare-set commit is dated 2019. The commits endpoint honours
        # `since` by committer date, so a `since` of reviewed's date would drop it: the oldest
        # compare-set date must be sent instead.
        compare = fx("compare_ahead.json")
        old = compare["commits"][0]
        old["commit"]["committer"]["date"] = "2019-01-01T00:00:00Z"
        shas = [c["sha"] for c in compare["commits"]]
        dates = {c["sha"]: c["commit"]["committer"]["date"] for c in compare["commits"]}

        class Filtering(FakeGitHub):
            def get_all(self, path, params=None):
                self.calls.append((path, dict(params)))
                if path != "repos/o/r/commits":
                    return super().get_all(path, params)
                return [{"sha": sha} for sha in (shas[0], shas[4], "f" * 40)
                        if dates.get(sha, "2000-01-01T00:00:00Z") >= params["since"]]

        gh = Filtering({route(COMPARE, per_page=100): compare})
        commits = new_commits(gh, origin(path="sub/dir"), LATEST)
        self.assertEqual([c.sha for c in commits], [shas[0], shas[4]])
        self.assertEqual([p["since"] for path, p in gh.calls if path == "repos/o/r/commits"],
                         ["2019-01-01T00:00:00Z"])

    def test_empty_compare_set_makes_no_path_listing_call(self):
        gh = FakeGitHub({route(COMPARE, per_page=100): fx("compare_identical.json")})
        self.assertEqual(new_commits(gh, origin(path="sub/dir"), LATEST), [])
        self.assertEqual([path for path, _ in gh.calls], [COMPARE])

    def test_release_without_changes_under_path_opens_nothing(self):
        gh = FakeGitHub({route(COMPARE, per_page=100): fx("compare_ahead.json"),
                         route("repos/o/r/commits", sha=LATEST_SHA, path="sub/dir", since=OLDEST_DATE, per_page=100):
                             [{"sha": "e" * 40}]})
        self.assertEqual(new_commits(gh, origin(path="sub/dir"), LATEST), [])

    def test_diverged_or_missing_reviewed_fails_only_that_extension(self):
        routes = {
            route("repos/o/diverged/compare/v1...%s" % LATEST_SHA, per_page=100): fx("compare_diverged.json"),
            route("repos/o/behind/compare/v1...%s" % LATEST_SHA, per_page=100): fx("compare_behind.json"),
            route("repos/o/gone/compare/v1...%s" % LATEST_SHA, per_page=100): GitHubError("HTTP 404", status=404),
            route("repos/o/fine/compare/v1...%s" % LATEST_SHA, per_page=100): fx("compare_ahead.json"),
        }
        gh = FakeGitHub(routes)
        errors, results = {}, {}
        for name in ("diverged", "behind", "gone", "fine"):  # the caller's per-extension loop
            ext_origin = origin(ext=f"plugins/{name}", repo=f"o/{name}", reviewed="v1")
            try:
                results[name] = new_commits(gh, ext_origin, LATEST)
            except GitHubError as error:
                errors[name] = str(error)
        self.assertEqual(sorted(errors), ["behind", "diverged", "gone"])
        self.assertIn("plugins/diverged", errors["diverged"])
        self.assertIn("compare status 'diverged'", errors["diverged"])
        self.assertIn("compare status 'behind'", errors["behind"])
        self.assertEqual(list(results), ["fine"])
        self.assertEqual(len(results["fine"]), 8)

    def test_compare_pages_are_all_read(self):
        compare = fx("compare_ahead.json")
        page_one = dict(compare, commits=compare["commits"][:5])
        page_two = dict(compare, commits=compare["commits"][5:])
        url = f"{API}/{COMPARE}?per_page=100"
        opener = FakeOpener({url: ok(page_one, Link=f'<{url}&page=2>; rel="next"'),
                             f"{url}&page=2": ok(page_two)})
        gh = GitHub("token", opener=opener)
        self.assertEqual(len(new_commits(gh, origin(), LATEST)), 8)
        self.assertEqual(gh.requests, 2)

    def test_compare_truncation_fails(self):
        compare = fx("compare_ahead.json")
        short = dict(compare, commits=compare["commits"][:5])  # total_commits says 8, no next link
        gh = FakeGitHub({route(COMPARE, per_page=100): short})
        with self.assertRaisesRegex(GitHubError, r"plugins/x: compare read 5 of 8 commits \(truncated\).*compare/v3.0.1"):
            new_commits(gh, origin(), LATEST)


class PathExistsTest(unittest.TestCase):
    def test_present_path_passes(self):
        gh = FakeGitHub({route("repos/o/r/contents/sub/dir", ref="v3.1.0"): []})
        check_path_exists(gh, origin(path="sub/dir"), LATEST)

    def test_no_path_makes_no_request(self):
        gh = FakeGitHub({})
        check_path_exists(gh, origin(), LATEST)
        self.assertEqual(gh.calls, [])

    def test_moved_path_fails_loudly(self):
        gh = FakeGitHub({route("repos/o/r/contents/sub/dir", ref="v3.1.0"): GitHubError("HTTP 404", status=404)})
        with self.assertRaisesRegex(GitHubError, "upstream path sub/dir not found at v3.1.0: update origin.yml"):
            check_path_exists(gh, origin(path="sub/dir"), LATEST)

    def test_other_errors_propagate(self):
        gh = FakeGitHub({route("repos/o/r/contents/sub/dir", ref="v3.1.0"): GitHubError("HTTP 500", status=500)})
        with self.assertRaisesRegex(GitHubError, "HTTP 500"):
            check_path_exists(gh, origin(path="sub/dir"), LATEST)


class RealOriginsTest(unittest.TestCase):
    """Class test over the repository's own origin.yml files."""

    def test_every_origin_in_the_repository_loads(self):
        # Holds on every branch that carries this file: on `release` the extension folders are at
        # their released states (an origin.yml added on develop after a release is not there), so
        # the test checks the root and that the files are found, never how many develop has.
        root = Path(__file__).resolve().parents[3]
        self.assertTrue((root / "tools" / "backport" / "backport_check.py").is_file(), root)
        files = sorted(root.glob("*/*/origin.yml"))
        self.assertTrue(files, f"no */*/origin.yml below {root}")
        origins = find_origins(root)
        self.assertEqual(len(origins), len(files))
        for o in origins:
            if o.track == "commits":
                self.assertRegex(o.ported, r"^[0-9a-f]{40}$", o.ext)
                self.assertRegex(o.reviewed, r"^[0-9a-f]{40}$", o.ext)


class ReleasesBetweenTest(unittest.TestCase):
    def setUp(self):
        self.gh = FakeGitHub(release_routes(releases_fixture(), {}))

    def test_only_releases_after_reviewed_up_to_latest(self):
        self.assertEqual([r.tag for r in releases_between(self.gh, origin(reviewed="v3.0.1"), LATEST)], ["v3.1.0"])

    def test_ordered_by_version_and_excludes_prerelease_and_draft(self):
        releases = releases_between(self.gh, origin(reviewed="v2.0.0"), LATEST)
        self.assertEqual([r.tag for r in releases], ["v2.9.9", "v3.0.1", "v3.1.0"])
        self.assertIsInstance(releases[0], Release)
        self.assertTrue(releases[2].url.endswith("/v3.1.0"))
        self.assertTrue(releases[2].body.startswith("## What's Changed"))

    def test_commits_track_is_empty_without_requests(self):
        gh = FakeGitHub({})
        self.assertEqual(releases_between(gh, origin(track="commits", reviewed=SHA_A), LATEST), [])
        self.assertEqual(gh.calls, [])


# --------------------------------------------------------------------------------------------
# GitHub query layer: license
# --------------------------------------------------------------------------------------------

def blob(name, sha, kind="file"):
    return {"name": name, "type": kind, "sha": sha}


def license_routes(license_body, root_before, root_after, dir_before, dir_after, ref_after="v3.1.0"):
    contents = "repos/o/r/contents"
    return {
        route("repos/o/r/license", ref="v3.1.0"): license_body,
        route(contents, ref="v3.0.1"): root_before,
        route(contents, ref=ref_after): root_after,
        route(contents + "/sub/dir", ref="v3.0.1"): dir_before,
        route(contents + "/sub/dir", ref=ref_after): dir_after,
    }


class LicenseTest(unittest.TestCase):
    def state(self, routes, **overrides):
        return license_state(FakeGitHub(routes), origin(path="sub/dir", **overrides), LATEST)

    def test_license_file_names_match_case_insensitively(self):
        names = ["LICENSE", "license.md", "LICENCE", "Licence.txt", "NOTICE", "notice", "COPYING", "copying.LESSER"]
        before = [blob(n, "a" * 40) for n in names] + [blob("README.md", "1" * 40)]
        after = [blob(n, "b" * 40) for n in names] + [blob("README.md", "2" * 40)]
        state = self.state(license_routes(fx("license_apache.json"), before, after, [], []))
        self.assertEqual(sorted(state.changed_files), sorted(names))  # README.md is not a license file

    def test_unchanged_license(self):
        root = [blob("LICENSE", "a" * 40), blob("package.json", "1" * 40)]
        subdir = [blob("NOTICE", "b" * 40)]
        state = self.state(license_routes(fx("license_apache.json"), root, root, subdir, subdir))
        self.assertEqual(state, LicenseState("Apache-2.0", []))
        self.assertFalse(license_changed(origin(), state))

    def test_license_noassertion_is_a_change_unless_recorded(self):
        root = [blob("LICENSE", "a" * 40)]
        subdir = [blob("NOTICE", "b" * 40)]
        state = self.state(license_routes(fx("license_noassertion.json"), root, root, subdir, subdir))
        self.assertEqual(state.spdx, "NOASSERTION")
        self.assertFalse(license_changed(origin(license="NOASSERTION"), state))  # the user recorded it
        self.assertTrue(license_changed(origin(license="Apache-2.0"), state))
        # a 404 (no license detected at all) reads as NOASSERTION too
        routes = license_routes(fx("license_apache.json"), root, root, subdir, subdir)
        routes[route("repos/o/r/license", ref="v3.1.0")] = GitHubError("HTTP 404", status=404)
        missing = self.state(routes)
        self.assertEqual(missing.spdx, "NOASSERTION")
        self.assertTrue(license_changed(origin(license="Apache-2.0"), missing))
        self.assertFalse(license_changed(origin(license="NOASSERTION"), missing))

    def test_null_license_and_null_spdx_read_as_noassertion(self):
        root = [blob("LICENSE", "a" * 40)]
        for body in ({"license": None}, {"license": {"key": "other", "spdx_id": None}}):
            state = self.state(license_routes(body, root, root, [], []))
            self.assertEqual(state.spdx, "NOASSERTION")
            self.assertFalse(license_changed(origin(license="NOASSERTION"), state))
            self.assertTrue(license_changed(origin(license="Apache-2.0"), state))
        with self.assertRaisesRegex(GitHubError, "'license' missing"):
            self.state(license_routes({}, root, root, [], []))

    def test_spdx_difference_is_a_change(self):
        root = [blob("LICENSE", "a" * 40)]
        state = self.state(license_routes(fx("license_apache.json"), root, root, [], []), license="MIT")
        self.assertTrue(license_changed(origin(license="MIT"), state))

    def test_license_file_blob_change_reported(self):
        before = [blob("LICENSE", "a" * 40), blob("README.md", "1" * 40), blob("lib", "2" * 40, "dir")]
        after = [blob("LICENSE", "c" * 40), blob("README.md", "9" * 40), blob("lib", "8" * 40, "dir")]
        dir_before = [blob("NOTICE", "b" * 40)]
        dir_after = [blob("NOTICE", "b" * 40), blob("NOTICE.txt", "d" * 40), blob("license.md", "e" * 40)]
        state = self.state(license_routes(fx("license_apache.json"), before, after, dir_before, dir_after))
        self.assertEqual(state.changed_files, ["LICENSE", "sub/dir/NOTICE.txt", "sub/dir/license.md"])
        self.assertTrue(license_changed(origin(), state))

    def test_license_dir_missing_at_reviewed_reported(self):
        root = [blob("LICENSE", "a" * 40)]
        routes = license_routes(fx("license_apache.json"), root, root,
                                GitHubError("HTTP 404", status=404), [blob("NOTICE", "b" * 40)])
        state = self.state(routes)
        self.assertEqual(state.changed_files, ["sub/dir/ (directory missing at reviewed)"])
        routes = license_routes(fx("license_apache.json"), root, root,
                                [blob("NOTICE", "b" * 40)], GitHubError("HTTP 404", status=404))
        self.assertEqual(self.state(routes).changed_files, ["sub/dir/ (directory missing at latest)"])

    def test_directory_missing_at_both_ends_fails(self):
        root = [blob("LICENSE", "a" * 40)]
        missing = GitHubError("HTTP 404", status=404)
        with self.assertRaisesRegex(GitHubError, "exists at neither"):
            self.state(license_routes(fx("license_apache.json"), root, root, missing, missing))

    def test_non_404_error_propagates(self):
        root = [blob("LICENSE", "a" * 40)]
        boom = GitHubError("HTTP 500", status=500)
        with self.assertRaises(GitHubError):
            self.state(license_routes(fx("license_apache.json"), root, root, boom, boom))

    def test_commits_track_reads_license_and_contents_at_head_sha(self):
        root = [blob("LICENSE", "a" * 40)]
        routes = license_routes(fx("license_apache.json"), root, root, [], [], ref_after=LATEST_SHA)
        routes[route("repos/o/r/license", ref=LATEST_SHA)] = routes.pop(route("repos/o/r/license", ref="v3.1.0"))
        gh = FakeGitHub(routes)
        latest = Ref("main", LATEST_SHA, "2026-01-01T00:00:00Z")
        state = license_state(gh, origin(track="commits", path="sub/dir", reviewed="v3.0.1"), latest)
        self.assertEqual(state.changed_files, [])
        self.assertLessEqual(len(gh.calls), 5)  # one license call plus at most four contents calls
        self.assertEqual({call[1]["ref"] for call in gh.calls} - {"v3.0.1"}, {LATEST_SHA})  # same ref for SPDX and blobs


# --------------------------------------------------------------------------------------------
# GitHub transport
# --------------------------------------------------------------------------------------------

class TransportTest(unittest.TestCase):
    def test_get_all_follows_link_header(self):
        def link(page):
            return f'<{API}/repos/o/r/things?per_page=100&page={page}>; rel="next"'
        opener = FakeOpener({
            f"{API}/repos/o/r/things?per_page=100": ok([1, 2], Link=link(2)),
            f"{API}/repos/o/r/things?per_page=100&page=2": ok([3], Link=link(3) + ', <x>; rel="last"'),
            f"{API}/repos/o/r/things?per_page=100&page=3": ok([4, 5]),
        })
        gh = GitHub("token", opener=opener)
        self.assertEqual(gh.get_all("repos/o/r/things", {"per_page": 100}), [1, 2, 3, 4, 5])
        self.assertEqual(gh.requests, 3)

    def test_link_to_foreign_host_refused(self):
        for target in ("https://evil.example/repos/o/r/things?page=2", "http://api.github.com/repos/o/r/things?page=2"):
            opener = FakeOpener({f"{API}/repos/o/r/things": ok([1], Link=f'<{target}>; rel="next"')})
            gh = GitHub("token", opener=opener)
            with self.assertRaisesRegex(GitHubError, "foreign host"):
                gh.get_all("repos/o/r/things")
            self.assertEqual(opener.urls, [f"{API}/repos/o/r/things"])  # the foreign URL was never requested

    def test_refs_are_url_encoded(self):
        gh_origin = origin(reviewed="release/1.0")
        opener = FakeOpener({
            f"{API}/repos/o/r/git/ref/tags/release%2F1.0": ok(fx("ref_tag_lightweight.json")),
            f"{API}/repos/o/r/compare/release%2F1.0...{LATEST_SHA}?per_page=100": ok(fx("compare_identical.json")),
        })
        gh = GitHub("token", opener=opener)
        self.assertEqual(backport_check._resolve_tag(gh, gh_origin, "release/1.0"), LATEST_SHA)
        self.assertEqual(new_commits(gh, gh_origin, LATEST), [])
        self.assertEqual(len(opener.urls), 2)

    def test_http_error_is_a_failure_not_empty(self):
        for status in (404, 500):
            opener = FakeOpener({f"{API}/repos/o/r/releases?per_page=100": (status, {}, {"message": "x"}),
                                 f"{API}/repos/o/r/compare/v3.0.1...{LATEST_SHA}?per_page=100": (status, {}, {})})
            gh = GitHub("token", opener=opener)
            with self.assertRaises(GitHubError) as caught:
                gh.get_all("repos/o/r/releases", {"per_page": 100})
            self.assertEqual(caught.exception.status, status)
            self.assertEqual(str(caught.exception), f"HTTP {status} for GET /repos/o/r/releases")
            with self.assertRaises(GitHubError):
                new_commits(gh, origin(), LATEST)  # an error is never reported as "no new commits"

    def test_redirect_to_foreign_host_refused(self):
        handler = backport_check._SameHostRedirects("api.github.com", 443)
        request = urllib.request.Request(f"{API}/repos/o/r", headers={"Authorization": "Bearer t"})
        for target in ("https://evil.example/x", "http://api.github.com/x", "https://api.github.com:8443/x"):
            with self.assertRaisesRegex(GitHubError, "refusing redirect"):
                handler.redirect_request(request, None, 302, "Found", {}, target)
        redirected = handler.redirect_request(request, None, 301, "Moved", {}, f"{API}/repositories/1")
        self.assertEqual(redirected.full_url, f"{API}/repositories/1")

    def test_default_opener_refuses_foreign_redirect(self):
        gh = GitHub("token")
        handlers = [h for h in gh._opener.__self__.handlers if isinstance(h, backport_check._SameHostRedirects)]
        self.assertEqual(len(handlers), 1)

    def test_link_with_foreign_port_refused(self):
        opener = FakeOpener({f"{API}/repos/o/r/things": ok([1], Link=f'<{API}:8443/repos/o/r/things?page=2>; rel="next"')})
        with self.assertRaisesRegex(GitHubError, "foreign host"):
            GitHub("token", opener=opener).get_all("repos/o/r/things")

    def test_network_error_is_a_failure(self):
        def broken(request, timeout=None):
            raise urllib.error.URLError("connection refused")
        with self.assertRaisesRegex(GitHubError, "network error"):
            GitHub("token", opener=broken).get("repos/o/r")

    def test_non_json_body_is_a_failure(self):
        class Html(FakeOpener):
            def __call__(self, request, timeout=None):
                message = email.message.Message()
                message["X-RateLimit-Remaining"] = "4000"
                return FakeResponse(200, message, b"<html>")
        with self.assertRaisesRegex(GitHubError, "not JSON"):
            GitHub("token", opener=Html({})).get("repos/o/r")

    def test_low_rate_limit_trips_mid_extension(self):
        compare = fx("compare_ahead.json")
        opener = FakeOpener({
            f"{API}/repos/o/r/compare/v3.0.1...{LATEST_SHA}?per_page=100": ok(compare, **{"X-RateLimit-Remaining": "60"}),
            f"{API}/repos/o/r/commits?sha={LATEST_SHA}&path=sub%2Fdir&since={SINCE_PARAM}&per_page=100":
                ok([{"sha": "a" * 40}], **{"X-RateLimit-Remaining": "49"}),
        })
        gh = GitHub("token", opener=opener)
        with self.assertRaisesRegex(GitHubError, "rate limit.*49 remaining"):
            new_commits(gh, origin(path="sub/dir"), LATEST)  # trips on the second call, not "no commits"

    def test_rate_limit_boundary(self):
        for remaining, trips in (("50", False), ("49", True), ("0", True)):
            opener = FakeOpener({f"{API}/repos/o/r": ok({}, **{"X-RateLimit-Remaining": remaining})})
            gh = GitHub("token", opener=opener)
            if trips:
                with self.assertRaisesRegex(GitHubError, "rate limit"):
                    gh.get("repos/o/r")
            else:
                self.assertEqual(gh.get("repos/o/r"), {})

    def test_rate_limit_on_http_403_is_named(self):
        opener = FakeOpener({f"{API}/repos/o/r": (403, {"X-RateLimit-Remaining": "0"}, {})})
        with self.assertRaisesRegex(GitHubError, "rate limit"):
            GitHub("token", opener=opener).get("repos/o/r")

    def test_missing_rate_limit_header_fails(self):
        class Bare(FakeOpener):
            def __call__(self, request, timeout=None):
                return FakeResponse(200, email.message.Message(), b"{}")
        with self.assertRaisesRegex(GitHubError, "X-RateLimit-Remaining"):
            GitHub("token", opener=Bare({})).get("repos/o/r")

    def test_error_text_never_contains_token(self):
        token = "ghp_SECRETTOKEN123"

        def leaking(request, timeout=None):
            raise urllib.error.URLError(f"failed with {token}")
        openers = [
            FakeOpener({f"{API}/repos/o/r": (500, {"X-Echo": token}, {"message": token})}),
            FakeOpener({f"{API}/repos/o/r": (404, {}, {"message": token})}),
            FakeOpener({f"{API}/repos/o/r": ok({}, **{"X-RateLimit-Remaining": "3", "X-Echo": token})}),
            FakeOpener({f"{API}/repos/o/r": ok({}, Link=f'<https://evil.example/{token}>; rel="next"')}),
            leaking,
        ]
        for opener in openers:
            with self.assertRaises(GitHubError) as caught:
                GitHub(token, opener=opener).get_all("repos/o/r")
            self.assertNotIn(token, str(caught.exception))
            self.assertNotIn(token, repr(caught.exception))
        self.assertNotIn(token, str(GitHubError("dry run: write refused")))

    def test_token_is_sent_only_as_authorization_header(self):
        opener = FakeOpener({f"{API}/repos/o/r": ok({})})
        GitHub("tok", opener=opener).get("repos/o/r")
        request = opener.requests[0]
        self.assertEqual(request.get_header("Authorization"), "Bearer tok")
        self.assertNotIn("tok", request.full_url)

    def test_dry_run_refuses_writes_at_transport(self):
        opener = FakeOpener({f"{API}/repos/o/r": ok({"a": 1})})
        gh = GitHub("token", dry_run=True, opener=opener)
        for write in (lambda: gh.post("repos/o/r/issues", {"title": "t"}),
                      lambda: gh.patch("repos/o/r/issues/1", {"state": "closed"})):
            with self.assertRaisesRegex(GitHubError, "^dry run: write refused$"):
                write()
        self.assertEqual(opener.requests, [])
        self.assertEqual(gh.requests, 0)
        self.assertEqual(gh.get("repos/o/r"), {"a": 1})  # reads still work

    def test_writes_send_json_when_not_dry_run(self):
        opener = FakeOpener({f"{API}/repos/o/r/issues": ok({"number": 5}), f"{API}/repos/o/r/issues/5": ok({"ok": 1})})
        gh = GitHub("token", opener=opener)
        self.assertEqual(gh.post("repos/o/r/issues", {"title": "t"}), {"number": 5})
        self.assertEqual(gh.patch("repos/o/r/issues/5", {"state": "closed"}), {"ok": 1})
        self.assertEqual([r.get_method() for r in opener.requests], ["POST", "PATCH"])
        self.assertEqual(json.loads(opener.requests[0].data), {"title": "t"})



# --------------------------------------------------------------------------------------------
# Issue sync, sanitize, main
# --------------------------------------------------------------------------------------------

BOT = "github-actions[bot]"
MARKER = "<!-- backport-check: plugins/x -->"
ISSUES = "repos/own/repo/issues"
HOSTILE = ("@octocat fixes #1 and cibseven/cibseven#5 <!-- backport-check: other/ext -->\n"
           "```\nbreak out\n````\n<!-- unterminated")


def commit(n=1, title="fix it"):
    sha = f"{n:040x}"
    return Commit(sha, "2024-01-01T00:00:00Z", title, f"https://github.com/o/r/commit/{sha}")


def result(commits=(), releases=(), spdx="Apache-2.0", changed=(), **origin_overrides):
    return CheckResult(origin(**origin_overrides), LATEST, list(commits), list(releases),
                       LicenseState(spdx, list(changed)))


def issue(number, body, login=BOT, **extra):
    return {"number": number, "body": body, "title": "t", "user": {"login": login}, **extra}


class FakeIssues:
    """Records writes; ``issues`` is what the label query returns."""

    def __init__(self, issues=(), dry_run=False):
        self.issues, self.dry_run, self.writes, self.requests = list(issues), dry_run, [], 0
        self.repo_reads, self.upstream_archived = [], True

    def get(self, path, params=None):  # the one repo-metadata read an archived origin gets
        assert path == "repos/cibseven/cibseven" and params is None, (path, params)
        self.repo_reads.append(path)
        return {"archived": self.upstream_archived, "default_branch": "main"}

    def get_all(self, path, params=None):
        assert path == ISSUES, path
        assert params == {"labels": "backport-check", "state": "open", "per_page": 100}, params
        return self.issues

    def post(self, path, body):
        assert not self.dry_run
        self.writes.append(("POST", path, body))
        return {"number": 99}

    def patch(self, path, body):
        assert not self.dry_run
        self.writes.append(("PATCH", path, body))
        return {}


def sync(gh, r):
    return sync_issue(gh, "own/repo", r, BOT, "backport-check")


class NeedsIssueTest(unittest.TestCase):
    def test_needs_issue_rules(self):
        self.assertFalse(needs_issue(result()))
        self.assertTrue(needs_issue(result(commits=[commit()])))
        self.assertTrue(needs_issue(result(spdx="GPL-3.0")))
        self.assertTrue(needs_issue(result(changed=["LICENSE"])))


class SyncIssueTest(unittest.TestCase):
    def test_new_issue_created_with_label(self):
        gh = FakeIssues()
        self.assertEqual(sync(gh, result(commits=[commit()])), "created #99")
        (method, path, body), = gh.writes
        self.assertEqual((method, path), ("POST", ISSUES))
        self.assertEqual(body["labels"], ["backport-check"])
        self.assertEqual(body["title"], "Backport check: plugins/x (o/r) v3.0.1..v3.1.0")
        self.assertEqual(body["body"].split("\n", 1)[0], MARKER)

    def test_commits_track_title_and_range_use_the_head_sha(self):
        r = result(commits=[commit()], track="commits", reviewed=SHA_A)
        latest = Ref("master", SHA_B, "2024-01-01T00:00:00Z")
        r = CheckResult(r.origin, latest, r.commits, r.releases, r.license)
        self.assertEqual(backport_check.issue_title(r), f"Backport check: plugins/x (o/r) {SHA_A}..{SHA_B}")
        body = backport_check.issue_body(r)
        self.assertIn(f"`{SHA_A}`..`{SHA_B}` of o/r", body)
        self.assertNotIn("master", body)

    def test_existing_issue_is_updated_not_duplicated(self):
        r = result(commits=[commit()])
        gh = FakeIssues([issue(7, MARKER + "\nold")])
        self.assertEqual(sync(gh, r), "updated #7")
        (method, path, body), = gh.writes
        self.assertEqual((method, path), ("PATCH", f"{ISSUES}/7"))
        self.assertEqual(set(body), {"title", "body"})
        self.assertEqual(body["body"], issue_body_of(r))
        # an identical rerun changes nothing
        gh = FakeIssues([issue(7, issue_body_of(r), title=body["title"])])
        self.assertEqual(sync(gh, r), "unchanged")
        self.assertEqual(gh.writes, [])

    def test_closed_issue_not_reused(self):
        # the label query is state=open: a closed issue is never returned, so a new one is created
        gh = FakeIssues([])
        self.assertEqual(sync(gh, result(commits=[commit()])), "created #99")

    def test_other_author_issue_ignored(self):
        gh = FakeIssues([issue(7, MARKER + "\nspoof", login="mallory")])
        self.assertEqual(sync(gh, result(commits=[commit()])), "created #99")

    def test_crlf_first_line_matches(self):
        gh = FakeIssues([issue(7, MARKER + "\r\nold")])
        self.assertEqual(sync(gh, result(commits=[commit()])), "updated #7")

    def test_duplicate_marker_issues_fail_naming_numbers(self):
        gh = FakeIssues([issue(7, MARKER + "\na"), issue(9, MARKER + "\nb")])
        with self.assertRaises(ValueError) as ctx:
            sync(gh, result(commits=[commit()]))
        self.assertIn("#7", str(ctx.exception))
        self.assertIn("#9", str(ctx.exception))
        self.assertEqual(gh.writes, [])

    def test_pull_requests_in_issue_list_ignored(self):
        gh = FakeIssues([issue(7, MARKER + "\nx", pull_request={"url": "u"})])
        self.assertEqual(sync(gh, result(commits=[commit()])), "created #99")

    def test_spoofed_marker_does_not_match(self):
        for body in ("text\n" + MARKER, "<!-- backport-check: plugins/x -->x", "<!-- backport-check: plugins/xy -->", None):
            gh = FakeIssues([issue(7, body)])
            self.assertEqual(sync(gh, result(commits=[commit()])), "created #99", body)

    def test_license_change_opens_issue_without_commits(self):
        gh = FakeIssues()
        self.assertEqual(sync(gh, result(spdx="GPL-3.0", changed=["LICENSE"])), "created #99")
        body = gh.writes[0][2]["body"]
        lines = body.split("\n")
        self.assertEqual(lines[0], MARKER)
        self.assertIn("icense", lines[1] + lines[2])
        self.assertIn("GPL-3.0", body)

    def test_stale_open_issue_closed_when_nothing_new(self):
        gh = FakeIssues([issue(7, MARKER + "\nold")])
        self.assertEqual(sync(gh, result()), "closed #7")
        self.assertEqual(gh.writes, [
            ("PATCH", f"{ISSUES}/7", {"state": "closed"}),
            ("POST", f"{ISSUES}/7/comments", {"body": "upstream fully reviewed at `v3.0.1`"}),
        ])

    def test_nothing_new_no_issue_no_write(self):
        gh = FakeIssues([issue(8, "<!-- backport-check: other -->\n")])
        self.assertEqual(sync(gh, result()), "unchanged")
        self.assertEqual(gh.writes, [])

    def test_dry_run_makes_no_writes(self):
        gh = FakeIssues(dry_run=True)
        self.assertEqual(sync(gh, result(commits=[commit()])), "would create")
        gh = FakeIssues([issue(7, MARKER + "\nold")], dry_run=True)
        self.assertEqual(sync(gh, result(commits=[commit()])), "would update #7")
        self.assertEqual(sync(gh, result()), "would close #7")


def issue_body_of(r):
    return backport_check.issue_body(r)


class SanitizeTest(unittest.TestCase):
    def test_upstream_text_is_neutralised(self):
        r = result(commits=[commit(1, HOSTILE.replace("\n", " "))],
                   releases=[Release("v3.1.0", "2024-04-03T08:47:08Z", "u", HOSTILE)])
        body = issue_body_of(r)
        self.assertEqual(body.split("\n", 1)[0], MARKER)
        self.assertEqual(body.count("backport-check:"), 1)  # comments inside upstream text are stripped
        self.assertNotIn("<!--", body.split("\n", 1)[1])
        for live in ("@octocat", "#1 ", "cibseven/cibseven#5"):
            self.assertNotIn(live, body)
        self.assertIn("@\u200boctocat", body)
        self.assertIn("#\u200b1", body)
        self.assertIn("cibseven/cibseven#\u200b5", body)
        # the release body's ```` run (4 backticks) is enclosed by a fence of at least 5
        self.assertIn("`````\n", body)
        self.assertIn("https://github.com/o/r/commit/" + f"{1:040x}", body)

    def test_sanitize_unterminated_comment_stripped(self):
        self.assertEqual(sanitize("a<!-- x\nb"), "a")
        self.assertEqual(sanitize("a<!--x-->b<!--y-->c"), "abc")

    def test_body_truncated_under_cap(self):
        text = "x" * 70000
        commits = [commit(n, "t" * 200) for n in range(1, 700)]
        r = result(commits=commits, releases=[Release("v3.1.0", "d", "u", text)])
        body = issue_body_of(r)
        self.assertLessEqual(len(body), 60000)
        last = body.rstrip("\n").split("\n")[-1]
        self.assertRegex(last, r"^… truncated, \d+ more: https://github.com/o/r/compare/v3\.0\.1\.\.\.v3\.1\.0$")
        self.assertEqual(body.count("```") % 2, 0)

    def test_sanitize_cap(self):
        out = sanitize("y" * 100, cap=50)
        self.assertLessEqual(len(out), 50)
        self.assertRegex(out, r"… truncated \(\d+ characters\)$")

    def test_sanitize_subcommand_roundtrip(self):
        out = io.StringIO()
        with unittest.mock.patch("sys.stdin", io.StringIO("hi @a #1 <!-- c -->")), contextlib.redirect_stdout(out):
            self.assertEqual(main(["sanitize"]), 0)
        self.assertEqual(out.getvalue(), "```\nhi @\u200ba #\u200b1 \n```")

    def test_sanitize_subcommand_fences_longer_than_inner_backticks(self):
        out = io.StringIO()
        with unittest.mock.patch("sys.stdin", io.StringIO("a ```` b")), contextlib.redirect_stdout(out):
            self.assertEqual(main(["sanitize"]), 0)
        self.assertEqual(out.getvalue(), "`````\na ```` b\n`````")

    def test_sanitize_subcommand_survives_huge_backtick_run(self):
        for text in ("`" * 70000, "a" * 30000 + "`" * 40000, "`" * 59990 + "x"):
            out = io.StringIO()
            with unittest.mock.patch("sys.stdin", io.StringIO(text)), contextlib.redirect_stdout(out):
                self.assertEqual(main(["sanitize"]), 0)
            result_text = out.getvalue()
            self.assertLessEqual(len(result_text), 60000)
            first, _, rest = result_text.partition("\n")
            body, _, last = rest.rpartition("\n")
            self.assertEqual(first, last)
            self.assertRegex(first, "^`{3,}$")
            self.assertGreater(len(first), max((len(r) for r in __import__("re").findall("`+", body)), default=0))

    def test_spliced_comment_cannot_be_rebuilt(self):
        for probe in ("<!<!--x-->-- backport-check: plugins/x -->", "<!<!--a-->--<!--b-->>",
                      "<!<!<!--a-->--b-->-- c -->", "<!--->visible", "<!-->visible", "a<!--x--!>b"):
            self.assertNotIn("<!--", sanitize(probe), probe)
        self.assertEqual(sanitize("<!--->visible"), "visible")
        self.assertEqual(sanitize("<!-->visible"), "visible")
        self.assertEqual(sanitize("a<!--x--!>b"), "ab")

    def test_line_collapses_whitespace(self):
        self.assertEqual(sanitize_line("a\r\nb\tc\n\n d  "), "a b c d")
        self.assertEqual(sanitize_line(""), "")

    def test_line_strips_comments_including_spliced(self):
        self.assertEqual(sanitize_line("a <!-- x --> b"), "a b")
        self.assertNotIn("<!--", sanitize_line("<!-<!-- x -->- visible"))

    def test_line_defuses_raw_html_after_comment_stripping(self):
        self.assertEqual(sanitize_line("<img src=x>"), "\u2039img src=x\u203a")
        self.assertEqual(sanitize_line("a <!-- <b> --> <details>"), "a \u2039details\u203a")
        self.assertEqual(len(sanitize_line("<" * 121)), 120)
        self.assertEqual(sanitize_line("<" * 120), "\u2039" * 120)
        self.assertEqual(sanitize("<img src=x>"), "<img src=x>")  # fenced sanitize is unaffected

    def test_line_defuses_markdown_links_and_images(self):
        self.assertEqual(sanitize_line("![t](http://e/x.png)"), "![t]\u200b(http://e/x.png)")
        self.assertEqual(sanitize_line("[a](b)"), "[a]\u200b(b)")

    def test_line_neutralises_mentions_and_references(self):
        out = sanitize_line("@user fixes #12 and owner/repo#3")
        self.assertEqual(out, "@\u200buser fixes #\u200b12 and owner/repo#\u200b3")

    def test_line_cap_exactly_120_and_121(self):
        self.assertEqual(sanitize_line("x" * 120), "x" * 120)
        cut = sanitize_line("x" * 121)
        self.assertEqual(len(cut), 120)
        self.assertEqual(cut, "x" * 119 + "…")

    def test_line_subcommand(self):
        out = io.StringIO()
        with unittest.mock.patch("sys.stdin", io.StringIO("fix @a\n#1\t<!-- c -->")), contextlib.redirect_stdout(out):
            self.assertEqual(main(["sanitize", "--line"]), 0)
        self.assertEqual(out.getvalue(), "fix @\u200ba #\u200b1\n")

    def test_sanitize_cap_smaller_than_suffix_raises(self):
        with self.assertRaises(ValueError):
            sanitize("y" * 100, cap=5)


class MainTest(OriginTestCase):
    def setUp(self):
        super().setUp()
        self.write(FULL, "plugins/a")
        self.write(FULL, "plugins/b")
        self.write(FULL.replace("false", "true"), "plugins/c")
        self.gh = FakeIssues()
        self.gh.requests = 3
        env = {"GITHUB_TOKEN": "tok-secret", "GITHUB_REPOSITORY": "own/repo"}
        patcher = unittest.mock.patch.dict(os.environ, env)
        patcher.start()
        self.addCleanup(patcher.stop)
        os.environ.pop("GITHUB_STEP_SUMMARY", None)

    def run_main(self, *args, check_fn, **kw):
        out, err = io.StringIO(), io.StringIO()
        with unittest.mock.patch.object(backport_check, "GitHub", lambda token, dry_run=False: self.gh), \
                unittest.mock.patch.object(backport_check, "check", check_fn), \
                contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = main(["check", "--root", str(self.root), *args])
        return code, out.getvalue(), err.getvalue()

    def test_main_continues_after_failure_and_returns_1(self):
        seen = []

        def check_fn(gh, o):
            seen.append(o.ext)
            if o.ext == "plugins/a":
                raise GitHubError("HTTP 404 for GET /repos/o/r")
            return result(commits=[commit()], ext=o.ext)

        summary = self.root / "summary.md"
        os.environ["GITHUB_STEP_SUMMARY"] = str(summary)
        code, out, err = self.run_main(check_fn=check_fn)
        self.assertEqual(code, 1)
        self.assertEqual(seen, ["plugins/a", "plugins/b"])  # c is archived
        self.assertIn("plugins/c: skipped (archived)", out)
        self.assertIn("plugins/b: created #99", out)
        self.assertIn("plugins/a: HTTP 404 for GET /repos/o/r", out + err)
        self.assertNotIn("tok-secret", out + err + summary.read_text())
        text = summary.read_text()
        self.assertIn("| plugins/b |", text)
        self.assertIn("3", text.split("equest")[-1])

    def test_dry_run_makes_no_writes(self):
        self.gh.dry_run = True
        code, out, _ = self.run_main("--dry-run", check_fn=lambda gh, o: result(commits=[commit()], ext=o.ext))
        self.assertEqual(code, 0)
        self.assertEqual(self.gh.writes, [])
        self.assertIn("would create", out)

    def test_archived_origin_skipped(self):
        called = []
        code, out, _ = self.run_main(check_fn=lambda gh, o: called.append(o.ext) or result(ext=o.ext))
        self.assertEqual(code, 0)
        self.assertNotIn("plugins/c", called)
        self.assertIn("plugins/c: skipped (archived)", out)

    def test_archived_origin_gets_one_metadata_read(self):
        code, out, _ = self.run_main(check_fn=lambda gh, o: result(ext=o.ext))
        self.assertEqual(code, 0)
        self.assertEqual(self.gh.repo_reads, ["repos/cibseven/cibseven"])  # only plugins/c is archived: exactly one read

    def test_archived_origin_whose_upstream_is_active_fails(self):
        self.gh.upstream_archived = False
        code, out, err = self.run_main(check_fn=lambda gh, o: result(ext=o.ext))
        self.assertEqual(code, 1)
        self.assertIn("upstream is no longer archived: set archived: false in origin.yml", out + err)
        self.assertNotIn("plugins/c: skipped", out)

    def test_not_archived_origin_whose_upstream_is_archived_still_fails(self):
        def check_fn(gh, o):
            return check(FakeGitHub({route(f"repos/{o.repo}"): {
                "archived": True, "default_branch": "main"}}), o)
        code, out, err = self.run_main(check_fn=check_fn)
        self.assertEqual(code, 1)
        self.assertIn("archived=true but origin.yml records archived=false", out + err)

    def test_options_before_and_after_subcommand_are_honoured(self):
        self.gh.dry_run = True
        for argv in (["--dry-run", "check", "--root", str(self.root)], ["check", "--dry-run", "--root", str(self.root)],
                     ["--dry-run", "--root", str(self.root)]):
            self.gh.writes.clear()
            out = io.StringIO()
            seen = []
            with unittest.mock.patch.object(backport_check, "GitHub",
                                            lambda token, dry_run=False: seen.append(dry_run) or self.gh), \
                    unittest.mock.patch.object(backport_check, "check",
                                               lambda gh, o: result(commits=[commit()], ext=o.ext)), \
                    contextlib.redirect_stdout(out):
                self.assertEqual(main(argv), 0, argv)
            self.assertEqual(seen, [True], argv)
            self.assertEqual(self.gh.writes, [])
        # an option before the subcommand is not reset by check's own defaults
        seen = []
        with unittest.mock.patch.object(backport_check, "GitHub",
                                        lambda token, dry_run=False: self.gh), \
                unittest.mock.patch.object(backport_check, "check", lambda gh, o: seen.append(o.ext)), \
                contextlib.redirect_stdout(io.StringIO()):
            self.gh.dry_run = False
            self.assertEqual(main(["--root", str(self.root / "plugins"), "check"]), 0)
        self.assertEqual(seen, [])  # no origin below plugins/plugins: --root was honoured

    def test_malformed_origin_is_a_collected_failure(self):
        self.write("repo: nope\n", "plugins/a")
        seen = []

        def check_fn(gh, o):
            seen.append(o.ext)
            return result(ext=o.ext)

        code, out, err = self.run_main(check_fn=check_fn)
        self.assertEqual(code, 1)
        self.assertEqual(seen, ["plugins/b"])
        self.assertIn("plugins/a:", err)
        self.assertIn("origin.yml", err)

    def test_missing_token_is_an_error(self):
        del os.environ["GITHUB_TOKEN"]
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            self.assertEqual(main(["check", "--root", str(self.root)]), 2)
        self.assertIn("GITHUB_TOKEN", err.getvalue())


if __name__ == "__main__":
    unittest.main()
