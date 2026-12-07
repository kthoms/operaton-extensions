# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Tests for tools/backport/backport_check.py (origin.yml loading)."""

import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import backport_check  # noqa: E402
from backport_check import Origin, find_origins, load_origin  # noqa: E402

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


if __name__ == "__main__":
    unittest.main()
