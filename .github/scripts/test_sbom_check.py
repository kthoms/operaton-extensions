# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Tests of sbom_check.py: python3 -m unittest discover -s .github/scripts -p 'test_*.py'"""

import json
import os
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import sbom_check  # noqa: E402

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "sbom_check.py")


def bom(root=None, components=(), **extra):
    doc = {"bomFormat": "CycloneDX", "specVersion": "1.6", "version": 1,
           "metadata": {"component": root if root is not None else
                        {"type": "library", "name": "kafka-connector-parent", "version": "1.3.0",
                         "purl": "pkg:maven/io.github.kthoms.operaton.connector.kafka/kafka-connector-parent@1.3.0?type=pom"}},
           "components": list(components)}
    doc.update(extra)
    return doc


class KeyTest(unittest.TestCase):
    # one purl per ecosystem the generators emit; the key ignores the version and the qualifiers
    CASES = [
        ("pkg:maven/org.junit.jupiter/junit-jupiter-api@5.11.0?type=jar", "maven:org.junit.jupiter/junit-jupiter-api"),
        ("pkg:npm/%40vitest/runner@3.2.4", "npm:@vitest/runner"),
        ("pkg:npm/vitest@3.2.4", "npm:/vitest"),
        ("pkg:pypi/typing_extensions@4.15.0", "pypi:/typing-extensions"),
        ("pkg:pypi/Typing.Extensions@4.15.0", "pypi:/typing-extensions"),
        ("pkg:cargo/wiremock@0.6.3", "cargo:/wiremock"),
        ("pkg:nuget/xunit.core@2.9.2", "nuget:/xunit.core"),
        ("pkg:nuget/XUnit.Core@2.9.2", "nuget:/xunit.core"),
        ("pkg:golang/github.com/stretchr/testify@v1.10.0", "golang:github.com/stretchr/testify"),
        ("pkg:composer/phpunit/phpunit@11.5.0", "composer:phpunit/phpunit"),
        ("pkg:gem/minitest@5.25.5", "gem:/minitest"),
    ]

    def test_every_ecosystem_key(self):
        for purl, key in self.CASES:
            with self.subTest(purl=purl):
                self.assertEqual(sbom_check.purl_key(purl), key)

    EDGE_CASES = [
        ("pkg:golang/github.com/BurntSushi/toml@v1.3.2", "golang:github.com/burntsushi/toml"),  # gomods lowercases too
        ("pkg:npm/%40Vitest/Runner@1", "npm:@vitest/runner"),
        ("pkg:composer/PHPUnit/PHPUnit@1", "composer:phpunit/phpunit"),
        ("pkg:maven/org.Foo/Bar@1", "maven:org.Foo/Bar"),  # Maven coordinates are case-sensitive
        ("pkg:golang/github.com/a/b@v1#sub/pkg", "golang:github.com/a/b"),  # subpath
        ("pkg:maven/g/a@1?repository_url=https://u@h", "maven:g/a"),  # a qualifier holding @
        ("pkg:pypi/Zope.Interface__x@1", "pypi:/zope-interface-x"),
    ]

    def test_edge_case_keys(self):
        for purl, key in self.EDGE_CASES:
            with self.subTest(purl=purl):
                self.assertEqual(sbom_check.purl_key(purl), key)

    def test_not_a_purl(self):
        for purl in (None, "", "maven:junit", "pkg:", "pkg:maven", "pkg:maven/", "pkg:npm/@vitest/runner"):
            with self.subTest(purl=purl):
                self.assertIsNone(sbom_check.purl_key(purl))

    def test_empty_version(self):
        self.assertEqual(sbom_check.parse_purl("pkg:npm/foo@")[3], "")

    def test_normalize_key(self):
        # a key read from a file compares the way dev_only_key builds it (idempotent on its own output)
        for purl, key in self.CASES + self.EDGE_CASES:
            with self.subTest(key=key):
                self.assertEqual(sbom_check.normalize_key(key), key)
        self.assertEqual(sbom_check.normalize_key("pypi:/Typing_Extensions"), "pypi:/typing-extensions")
        for bad in ("junit", "maven:junit", "maven:g/", ":g/a"):
            with self.subTest(bad=bad), self.assertRaisesRegex(ValueError, "not a `<type>:<namespace>/<name>` key"):
                sbom_check.normalize_key(bad)


class CheckTest(unittest.TestCase):
    def test_clean_sbom_passes(self):
        doc = bom(components=[{"name": "kafka-clients", "purl": "pkg:maven/org.apache.kafka/kafka-clients@4.0.0?type=jar"}])
        self.assertEqual(sbom_check.check(doc, "1.3.0", set()), [])

    def test_dev_only_component_fails_in_every_ecosystem(self):
        # the class: a test/dev-only package of any ecosystem, at any nesting depth, is found
        for purl, key in KeyTest.CASES:
            with self.subTest(purl=purl):
                nested = bom(components=[{"name": "outer", "purl": "pkg:maven/a/b@1",
                                          "components": [{"name": "x", "purl": purl}]}])
                self.assertEqual(sbom_check.check(nested, "1.3.0", {key}),
                                 [f"test/dev-only dependency in the SBOM: {purl}"])

    def test_test_library_with_runtime_scope_passes(self):
        # mockito-helpers needs mockito at runtime: only the scope data decides, never the name
        doc = bom(components=[{"name": "mockito-core", "purl": "pkg:maven/org.mockito/mockito-core@5.0.0?type=jar"}])
        self.assertEqual(sbom_check.check(doc, "1.3.0", {"maven:org.junit.jupiter/junit-jupiter-api"}), [])

    def test_wrong_version_fails(self):
        self.assertEqual(sbom_check.check(bom(), "1.3.1", set()), [
            "root component 'kafka-connector-parent' has version '1.3.0', expected '1.3.1'",
            "root component purl 'pkg:maven/io.github.kthoms.operaton.connector.kafka/kafka-connector-parent@1.3.0?type=pom'"
            " does not name version '1.3.1'"])

    def test_snapshot_version_fails(self):
        root = {"name": "x", "version": "1.3.0-SNAPSHOT", "purl": "pkg:maven/g/x@1.3.0-SNAPSHOT"}
        self.assertEqual(sbom_check.check(bom(root=root), "1.3.0", set()), [
            "root component 'x' has version '1.3.0-SNAPSHOT', expected '1.3.0'",
            "root component purl 'pkg:maven/g/x@1.3.0-SNAPSHOT' does not name version '1.3.0'"])

    def test_build_metadata_compares_exactly(self):
        root = {"name": "x", "version": "1.3.0+build", "purl": "pkg:maven/g/x@1.3.0"}
        self.assertEqual(sbom_check.check(bom(root=root), "1.3.0", set()),
                         ["root component 'x' has version '1.3.0+build', expected '1.3.0'"])

    def test_v_prefix_is_go_only(self):
        root = {"name": "x", "version": "v1.3.0", "purl": "pkg:maven/g/x@v1.3.0"}
        self.assertEqual(sbom_check.check(bom(root=root), "1.3.0", set()), [
            "root component 'x' has version 'v1.3.0', expected '1.3.0'",
            "root component purl 'pkg:maven/g/x@v1.3.0' does not name version '1.3.0'"])
        # a root without a purl has no ecosystem: no prefix either
        self.assertEqual(sbom_check.check(bom(root={"name": "x", "version": "v1.3.0"}), "1.3.0", set()),
                         ["root component 'x' has version 'v1.3.0', expected '1.3.0'"])

    def test_go_version_with_v_prefix_passes(self):
        root = {"name": "github.com/kthoms/operaton-extensions/clients/go", "version": "v0.3.0",
                "purl": "pkg:golang/github.com/kthoms/operaton-extensions/clients/go@v0.3.0?type=module"}
        self.assertEqual(sbom_check.check(bom(root=root), "0.3.0", set()), [])

    def test_root_without_purl_is_checked_by_version(self):
        self.assertEqual(sbom_check.check(bom(root={"name": "x", "version": "1.0.0"}), "1.0.0", set()), [])
        self.assertEqual(sbom_check.check(bom(root={"name": "x", "version": "0.9.0"}), "1.0.0", set()),
                         ["root component 'x' has version '0.9.0', expected '1.0.0'"])

    def test_missing_root_fails(self):
        doc = bom()
        del doc["metadata"]["component"]
        self.assertEqual(sbom_check.check(doc, "1.3.0", set()), ["no root component (metadata.component)"])

    def test_not_cyclonedx_fails(self):
        doc = bom()
        doc["bomFormat"] = "SPDX"
        self.assertEqual(sbom_check.check(doc, "1.3.0", set()), ["not a CycloneDX document (bomFormat/specVersion missing)"])

    def test_vulnerabilities_section_fails(self):
        self.assertEqual(sbom_check.check(bom(vulnerabilities=[]), "1.3.0", set()),
                         ["the SBOM has a vulnerabilities section (an SBOM is an inventory only)"])

    def test_maven_test_scope_fails(self):
        doc = bom()
        for value in ("compile,provided,runtime,system,test", "compile, test", " test "):
            with self.subTest(value=value):
                doc["metadata"]["properties"] = [{"name": "maven.scopes", "value": value}]
                self.assertEqual(sbom_check.check(doc, "1.3.0", set()),
                                 [f"generated with Maven test scope (maven.scopes={value})"])
        doc["metadata"]["properties"] = [{"name": "maven.scopes", "value": "compile, provided,runtime ,system"}]
        self.assertEqual(sbom_check.check(doc, "1.3.0", set()), [])

    def test_unparseable_or_missing_purl_is_reported(self):
        # a component that cannot be compared with the dev-only list is a problem, never skipped
        doc = bom(components=[
            {"name": "runner", "purl": "pkg:npm/@vitest/runner"},  # @ not encoded, no version: no name left
            {"bom-ref": "no-purl", "name": "something"},
            {"name": "outer", "purl": "pkg:maven/a/b@1", "components": [{"name": "inner", "purl": "maven:junit"}]}])
        self.assertEqual(sbom_check.check(doc, "1.3.0", {"npm:@vitest/runner"}), [
            "runner: no parseable purl (pkg:npm/@vitest/runner)",
            "no-purl: no parseable purl (none)",
            "inner: no parseable purl (maven:junit)"])

    def test_root_purl_prefix(self):
        prefix = "pkg:maven/io.github.kthoms.operaton.connector.kafka/kafka-connector-parent@"
        self.assertEqual(sbom_check.check(bom(), "1.3.0", set(), root_purl=prefix), [])
        self.assertEqual(sbom_check.check(bom(), "1.3.0", set(), root_purl="pkg:maven/other/"), [
            "root purl pkg:maven/io.github.kthoms.operaton.connector.kafka/kafka-connector-parent@1.3.0?type=pom"
            " does not start with pkg:maven/other/"])
        self.assertEqual(sbom_check.check(bom(root={"name": "x", "version": "1.3.0"}), "1.3.0", set(), root_purl=prefix),
                         [f"root purl none does not start with {prefix}"])

    def test_expect_runtime(self):
        doc = bom(components=[{"name": "outer", "purl": "pkg:maven/a/b@1",
                               "components": [{"name": "inner", "purl": "pkg:npm/%40Vitest/Runner@1"}]}])
        root_key = "maven:io.github.kthoms.operaton.connector.kafka/kafka-connector-parent"
        # nested components and the root count; an empty set (no runtime dependencies) passes
        self.assertEqual(sbom_check.check(doc, "1.3.0", set(), expect_runtime={"maven:a/b", "npm:@vitest/runner", root_key}), [])
        self.assertEqual(sbom_check.check(doc, "1.3.0", set(), expect_runtime=set()), [])
        self.assertEqual(sbom_check.check(doc, "1.3.0", set(), expect_runtime={"maven:a/b", "pypi:/requests", "cargo:/h2"}), [
            "cargo:/h2: a runtime dependency the build tool resolves is not in the SBOM",
            "pypi:/requests: a runtime dependency the build tool resolves is not in the SBOM"])


class NormalizeTest(unittest.TestCase):
    def trivy_bom(self):
        # the shape trivy writes for a composer.lock: the scanned folder as root, the package itself
        # as one more component, and the dependency graph between them
        return {"bomFormat": "CycloneDX", "specVersion": "1.6", "version": 1,
                "metadata": {"component": {"type": "application", "name": "/work", "bom-ref": "root-ref"}},
                "components": [
                    {"bom-ref": "lock-ref", "type": "application", "name": "composer.lock"},
                    {"bom-ref": "self-ref", "type": "library", "name": "kthoms/operaton-external-task-client",
                     "purl": "pkg:composer/kthoms/operaton-external-task-client"},
                    {"bom-ref": "log-ref", "type": "library", "name": "psr/log", "purl": "pkg:composer/psr/log@3.0.2"}],
                "dependencies": [
                    {"ref": "root-ref", "dependsOn": ["lock-ref"]},
                    {"ref": "lock-ref", "dependsOn": ["self-ref"]},
                    {"ref": "self-ref", "dependsOn": ["log-ref"]},
                    {"ref": "log-ref", "dependsOn": []}],
                "vulnerabilities": []}

    IDENTITY = {"type": "library", "group": "kthoms", "name": "operaton-external-task-client",
                "purl": "pkg:composer/kthoms/operaton-external-task-client@0.2.0"}

    def test_drops_vulnerabilities(self):
        out = sbom_check.normalize(bom(vulnerabilities=[{"id": "CVE-1"}]), "1.3.0")
        self.assertNotIn("vulnerabilities", out)

    def test_identity_replaces_the_scanned_folder(self):
        out = sbom_check.normalize(self.trivy_bom(), "0.2.0", self.IDENTITY)
        root = out["metadata"]["component"]
        self.assertEqual((root["name"], root["group"], root["version"]), ("operaton-external-task-client", "kthoms", "0.2.0"))
        self.assertEqual(root["bom-ref"], "root-ref")
        self.assertEqual([c["bom-ref"] for c in out["components"]], ["log-ref"])  # lockfile and self folded in
        refs = {d["ref"]: d["dependsOn"] for d in out["dependencies"]}
        self.assertEqual(refs["root-ref"], ["log-ref"])  # the package's own dependencies hang off the root
        self.assertNotIn("self-ref", json.dumps(out["dependencies"]))
        self.assertNotIn("lock-ref", json.dumps(out["dependencies"]))
        self.assertEqual(sbom_check.check(out, "0.2.0", set()), [])

    def test_root_version_read_by_the_generator_is_checked(self):
        # npm sbom: the root carries package.json's version, the identity only renames it
        doc = bom(root={"bom-ref": "r", "type": "library", "name": "js", "version": "0.1.0"})
        with self.assertRaisesRegex(ValueError, "version '0.1.0', expected '0.2.0'"):
            sbom_check.normalize(doc, "0.2.0", self.IDENTITY)
        doc["metadata"]["component"]["version"] = "0.2.0"
        out = sbom_check.normalize(doc, "0.2.0", self.IDENTITY)
        self.assertEqual(out["metadata"]["component"]["name"], "operaton-external-task-client")

    def test_own_component_at_another_version_fails(self):
        # the ruby client: the runtime-only lockfile names the gem's version, which must be the release's
        doc = self.trivy_bom()
        doc["components"][1]["purl"] = "pkg:composer/kthoms/operaton-external-task-client@0.1.0"
        with self.assertRaisesRegex(ValueError, "version '0.1.0', expected '0.2.0'"):
            sbom_check.normalize(doc, "0.2.0", self.IDENTITY)

    def test_v_prefix_is_accepted_for_go_only(self):
        go = {"type": "library", "name": "go", "purl": "pkg:golang/github.com/kthoms/x/clients/go@v0.3.0"}
        out = sbom_check.normalize(bom(root={"bom-ref": "r", "name": "go", "version": "v0.3.0"}), "0.3.0", go)
        self.assertEqual(out["metadata"]["component"]["version"], "0.3.0")
        with self.assertRaisesRegex(ValueError, "version 'v0.2.0', expected '0.2.0'"):
            sbom_check.normalize(bom(root={"bom-ref": "r", "name": "x", "version": "v0.2.0"}), "0.2.0", self.IDENTITY)

    def test_root_without_bom_ref_takes_the_identity_purl(self):
        doc = bom(root={"type": "library", "name": "x", "version": "0.2.0"},
                  components=[{"bom-ref": "own", "purl": "pkg:composer/kthoms/operaton-external-task-client@0.2.0"},
                              {"bom-ref": "d", "purl": "pkg:composer/psr/log@3"}],
                  dependencies=[{"ref": "own", "dependsOn": ["d"]}])
        out = sbom_check.normalize(doc, "0.2.0", self.IDENTITY)
        purl = self.IDENTITY["purl"]
        self.assertEqual(out["metadata"]["component"]["bom-ref"], purl)
        self.assertEqual(out["dependencies"], [{"ref": purl, "dependsOn": ["d"]}])
        self.assertEqual([c["bom-ref"] for c in out["components"]], ["d"])

    def test_dependencies_are_merged_and_deduplicated(self):
        doc = bom(root={"bom-ref": "root", "name": "x", "version": "0.2.0"},
                  components=[{"bom-ref": "own", "purl": "pkg:composer/kthoms/operaton-external-task-client@0.2.0"},
                              {"bom-ref": "d", "purl": "pkg:composer/psr/log@3"},
                              {"bom-ref": "e", "purl": "pkg:composer/psr/container@2"}],
                  dependencies=[{"ref": "root", "dependsOn": ["own", "d"]}, {"ref": "own", "dependsOn": ["d", "root"]},
                                {"ref": "d", "dependsOn": ["e"]}, {"ref": "d", "dependsOn": ["e"]}])
        out = sbom_check.normalize(doc, "0.2.0", self.IDENTITY)
        self.assertEqual(out["dependencies"], [{"ref": "root", "dependsOn": ["d"]}, {"ref": "d", "dependsOn": ["e"]}])

    def test_only_a_lockfile_application_without_purl_is_folded(self):
        doc = self.trivy_bom()
        doc["components"] += [{"bom-ref": "lib-ref", "type": "library", "name": "vendored"},
                              {"bom-ref": "app-ref", "type": "application", "name": "some-tool"}]
        doc["dependencies"].append({"ref": "root-ref", "dependsOn": ["lib-ref", "app-ref"]})
        out = sbom_check.normalize(doc, "0.2.0", self.IDENTITY)
        self.assertEqual([c["bom-ref"] for c in out["components"]], ["log-ref", "lib-ref", "app-ref"])
        self.assertEqual({d["ref"]: d["dependsOn"] for d in out["dependencies"]}["root-ref"], ["log-ref", "lib-ref", "app-ref"])
        # what stays without a purl is reported by check
        self.assertEqual(sbom_check.check(out, "0.2.0", set()), ["lib-ref: no parseable purl (none)",
                                                                  "app-ref: no parseable purl (none)"])

    def test_every_lockfile_name_is_folded(self):
        for name in sorted(sbom_check.LOCKFILE_NAMES):
            with self.subTest(name=name):
                doc = self.trivy_bom()
                doc["components"][0]["name"] = name
                out = sbom_check.normalize(doc, "0.2.0", self.IDENTITY)
                self.assertEqual([c["bom-ref"] for c in out["components"]], ["log-ref"])

    def test_nested_own_component_is_folded(self):
        doc = self.trivy_bom()
        own = doc["components"].pop(1)
        own["components"] = [{"bom-ref": "part", "name": "part", "purl": "pkg:composer/kthoms/part@0.2.0"}]
        doc["components"][1]["components"] = [own]  # psr/log -> own -> part
        out = sbom_check.normalize(doc, "0.2.0", self.IDENTITY)
        self.assertEqual(out["components"], [{"bom-ref": "log-ref", "type": "library", "name": "psr/log",
                                              "purl": "pkg:composer/psr/log@3.0.2", "components": [
                                                  {"bom-ref": "part", "name": "part", "purl": "pkg:composer/kthoms/part@0.2.0"}]}])
        self.assertNotIn("self-ref", json.dumps(out["dependencies"]))

    def test_nested_own_component_at_another_version_fails(self):
        doc = self.trivy_bom()
        own = doc["components"].pop(1)
        own["purl"] = "pkg:composer/kthoms/operaton-external-task-client@0.1.0"
        doc["components"][1]["components"] = [own]
        with self.assertRaisesRegex(ValueError, "version '0.1.0', expected '0.2.0'"):
            sbom_check.normalize(doc, "0.2.0", self.IDENTITY)


class PruneTest(unittest.TestCase):
    def test_keep_drops_what_the_build_tool_does_not_resolve(self):
        doc = bom(components=[
            {"bom-ref": "a", "name": "reqwest", "purl": "pkg:cargo/reqwest@0.13.6"},
            {"bom-ref": "b", "name": "indexmap", "purl": "pkg:cargo/indexmap@2.15.0"},
            {"bom-ref": "c", "name": "hashbrown", "purl": "pkg:cargo/hashbrown@0.12.3"},
            {"bom-ref": "d", "name": "hashbrown", "purl": "pkg:cargo/hashbrown@0.17.2"}],
            dependencies=[{"ref": "a", "dependsOn": ["b", "d"]}, {"ref": "b", "dependsOn": ["c"]},
                          {"ref": "c", "dependsOn": []}, {"ref": "d", "dependsOn": []}])
        out = sbom_check.normalize(doc, "1.3.0", keep={"cargo:/reqwest@0.13.6", "cargo:/hashbrown@0.17.2"})
        self.assertEqual([c["bom-ref"] for c in out["components"]], ["a", "d"])  # per version, not per name
        self.assertEqual(out["dependencies"], [{"ref": "a", "dependsOn": ["d"]}, {"ref": "d", "dependsOn": []}])

    def test_build_metadata_in_the_version(self):
        # wasi comes through getrandom with --target all; its version carries build metadata (+ encoded as %2B)
        doc = bom(components=[{"bom-ref": "w", "purl": "pkg:cargo/wasi@0.11.0%2Bwasi-snapshot-preview1"},
                              {"bom-ref": "v", "purl": "pkg:cargo/wasi@0.11.0"}])
        out = sbom_check.normalize(doc, "1.3.0", keep={"cargo:/wasi@0.11.0+wasi-snapshot-preview1"})
        self.assertEqual([c["bom-ref"] for c in out["components"]], ["w"])

    def test_nested_components_are_pruned(self):
        doc = bom(components=[
            {"bom-ref": "a", "purl": "pkg:cargo/reqwest@0.13.6", "components": [
                {"bom-ref": "h", "purl": "pkg:cargo/h2@0.4.0"}, {"bom-ref": "b", "purl": "pkg:cargo/bytes@1.0.0"}]},
            {"bom-ref": "x", "purl": "pkg:cargo/hyper@1.0.0", "components": [
                {"bom-ref": "y", "purl": "pkg:cargo/http@1.0.0"}, {"bom-ref": "z", "purl": "pkg:cargo/indexmap@2.0.0"}]}],
            dependencies=[{"ref": "a", "dependsOn": ["h", "b", "x"]}, {"ref": "h", "dependsOn": []}, {"ref": "z", "dependsOn": []}])
        out = sbom_check.normalize(doc, "1.3.0", keep={"cargo:/reqwest@0.13.6", "cargo:/bytes@1.0.0", "cargo:/http@1.0.0"})
        # a kept child of a pruned component takes its place; the others go with their dependency entries
        self.assertEqual(out["components"], [
            {"bom-ref": "a", "purl": "pkg:cargo/reqwest@0.13.6", "components": [{"bom-ref": "b", "purl": "pkg:cargo/bytes@1.0.0"}]},
            {"bom-ref": "y", "purl": "pkg:cargo/http@1.0.0"}])
        self.assertEqual(out["dependencies"], [{"ref": "a", "dependsOn": ["b"]}])

    CARGO_IDENTITY = {"type": "library", "name": "rust-client", "purl": "pkg:cargo/rust-client@0.3.0"}

    def cargo_bom(self):
        return bom(root={"bom-ref": "c", "name": "sbom-consumer", "version": "0.3.0"},
                   components=[{"bom-ref": "own", "purl": "pkg:cargo/rust-client@0.3.0?download_url=file:///x"},
                               {"bom-ref": "r", "purl": "pkg:cargo/reqwest@0.13.6"},
                               {"bom-ref": "h", "purl": "pkg:cargo/h2@0.4.0"}],
                   dependencies=[{"ref": "c", "dependsOn": ["own"]}, {"ref": "own", "dependsOn": ["r", "h"]}])

    def test_keep_and_identity_together(self):
        # the cargo path: the own crate is folded into the root first, so keep never removes it,
        # whether or not cargo tree lists it
        for keep in ({"cargo:/rust-client@0.3.0", "cargo:/reqwest@0.13.6"}, {"cargo:/reqwest@0.13.6"}):
            with self.subTest(keep=sorted(keep)):
                out = sbom_check.normalize(self.cargo_bom(), "0.3.0", self.CARGO_IDENTITY, keep)
                self.assertEqual(out["components"], [{"bom-ref": "r", "purl": "pkg:cargo/reqwest@0.13.6"}])
                self.assertEqual(out["dependencies"], [{"ref": "c", "dependsOn": ["r"]}])
                self.assertNotIn('"h"', json.dumps(out))
                self.assertEqual(out["metadata"]["component"]["name"], "rust-client")
                self.assertEqual(sbom_check.check(out, "0.3.0", set()), [])


class MavenTestOnlyTest(unittest.TestCase):
    def write(self, tree):
        fd, path = tempfile.mkstemp(suffix=".json")
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            json.dump(tree, fh)
        self.addCleanup(os.remove, path)
        return path

    @staticmethod
    def node(group, artifact, scope="", children=()):
        return {"groupId": group, "artifactId": artifact, "version": "1", "scope": scope, "children": list(children)}

    def test_test_only_in_every_deployed_module(self):
        n = self.node
        connector = self.write(n("g", "kafka-connector", children=[
            n("org.apache.kafka", "kafka-clients", "compile"),
            n("org.junit.jupiter", "junit-jupiter", "test", [n("org.junit.jupiter", "junit-jupiter-api", "test")]),
            n("org.mockito", "mockito-core", "test"),
            n("org.assertj", "assertj-core", "test")]))
        # the Spring Boot starter: logback declared for its tests, and reached by consumers through
        # spring-boot-starter-logging (verbose tree: both paths are there); mockito at runtime
        starter = self.write(n("g", "kafka-connector-spring-boot-starter", children=[
            n("org.springframework.boot", "spring-boot-starter", "provided", [
                n("org.springframework.boot", "spring-boot-starter-logging", "provided", [
                    n("ch.qos.logback", "logback-classic", "provided")])]),  # omitted node: not expanded
            n("ch.qos.logback", "logback-classic", "test", [n("ch.qos.logback", "logback-core", "test")]),
            n("org.mockito", "mockito-core", "compile")]))
        example = self.write(n("g", "kafka-connector-example", children=[n("org.assertj", "assertj-core", "compile")]))
        keys = sbom_check.maven_test_only([("kafka-connector", connector), ("kafka-connector-spring-boot-starter", starter),
                                           ("kafka-connector-example", example)],  # not deployed: does not count
                                          {"kafka-connector", "kafka-connector-spring-boot-starter"})
        self.assertEqual(keys, ["maven:org.assertj/assertj-core", "maven:org.junit.jupiter/junit-jupiter",
                                "maven:org.junit.jupiter/junit-jupiter-api"])

    def test_deployed_module_used_only_in_tests_is_runtime(self):
        # module a tests with module b; b is deployed, so it is in the SBOM and must not be dev-only
        n = self.node
        a = self.write(n("g", "a", children=[n("g", "b", "test")]))
        b = self.write(n("g", "b"))
        self.assertEqual(sbom_check.maven_test_only([("a", a), ("b", b)], {"a", "b"}), [])
        # not deployed: then it is test-only
        self.assertEqual(sbom_check.maven_test_only([("a", a), ("b", b)], {"a"}), ["maven:g/b"])

    def test_exclusion_false_negative_is_pinned(self):
        # KNOWN FALSE NEGATIVE: A is a runtime dependency that excludes D; a test path brings A again
        # with D under it. The closure over edges is global, so D counts as runtime and check misses
        # it. Pinned so that a change to this behaviour is deliberate.
        n = self.node
        connector = self.write(n("g", "connector", children=[
            n("g", "A", "compile"), n("g", "T", "test", [n("g", "A", "test", [n("g", "D", "test")])])]))
        self.assertEqual(sbom_check.maven_test_only([("connector", connector)], {"connector"}), ["maven:g/T"])

    def test_deployed_module_without_a_tree_fails(self):
        a = self.write(self.node("g", "a"))
        with self.assertRaisesRegex(ValueError, "without a dependency tree in the module list: b, c"):
            sbom_check.maven_test_only([("a", a)], {"a", "b", "c"})


class CliTest(unittest.TestCase):
    def test_check_exit_codes(self):
        with tempfile.TemporaryDirectory() as tmp:
            sbom_path = os.path.join(tmp, "bom.json")
            dev = os.path.join(tmp, "dev.txt")
            with open(sbom_path, "w", encoding="utf-8") as fh:
                json.dump(bom(components=[{"name": "junit", "purl": "pkg:maven/junit/junit@4.13.2?type=jar"}]), fh)
            with open(dev, "w", encoding="utf-8") as fh:
                fh.write("maven:junit/junit\n")
            failed = subprocess.run([sys.executable, SCRIPT, "check", sbom_path, "--version", "1.3.0", "--dev-only", dev],
                                    capture_output=True, text=True)
            self.assertEqual(failed.returncode, 1)
            self.assertIn("pkg:maven/junit/junit@4.13.2", failed.stderr)
            with open(dev, "w", encoding="utf-8") as fh:
                fh.write("")
            passed = subprocess.run([sys.executable, SCRIPT, "check", sbom_path, "--version", "1.3.0", "--dev-only", dev],
                                    capture_output=True, text=True)
            self.assertEqual(passed.returncode, 0, passed.stderr)

    def run_script(self, *args):
        return subprocess.run([sys.executable, SCRIPT, *args], capture_output=True, text=True)

    def write(self, tmp, name, content):
        path = os.path.join(tmp, name)
        with open(path, "w", encoding="utf-8") as fh:
            fh.write(content if isinstance(content, str) else json.dumps(content))
        return path

    def test_check_root_purl_and_expect_runtime(self):
        with tempfile.TemporaryDirectory() as tmp:
            sbom_path = self.write(tmp, "bom.json", bom(components=[{"name": "k", "purl": "pkg:maven/org.apache.kafka/kafka-clients@4"}]))
            dev = self.write(tmp, "dev.txt", "")
            runtime = self.write(tmp, "runtime.txt", "maven:org.apache.kafka/kafka-clients\n")
            prefix = "pkg:maven/io.github.kthoms.operaton.connector.kafka/"
            ok = self.run_script("check", sbom_path, "--version", "1.3.0", "--dev-only", dev,
                                 "--root-purl", prefix, "--expect-runtime", runtime)
            self.assertEqual((ok.returncode, ok.stderr), (0, ""))
            empty = self.write(tmp, "empty.txt", "")
            ok = self.run_script("check", sbom_path, "--version", "1.3.0", "--dev-only", dev, "--expect-runtime", empty)
            self.assertEqual((ok.returncode, ok.stderr), (0, ""))
            self.write(tmp, "runtime.txt", "maven:org.apache.kafka/kafka-clients\npypi:/Typing_Extensions\n")
            failed = self.run_script("check", sbom_path, "--version", "1.3.0", "--dev-only", dev,
                                     "--root-purl", "pkg:npm/", "--expect-runtime", runtime)
            self.assertEqual(failed.returncode, 1)
            self.assertEqual(failed.stderr.splitlines(), [
                f"{sbom_path}: root purl pkg:maven/io.github.kthoms.operaton.connector.kafka/kafka-connector-parent@1.3.0?type=pom"
                " does not start with pkg:npm/",
                f"{sbom_path}: pypi:/typing-extensions: a runtime dependency the build tool resolves is not in the SBOM"])
            self.write(tmp, "runtime.txt", "kafka-clients\n")
            bad = self.run_script("check", sbom_path, "--version", "1.3.0", "--dev-only", dev, "--expect-runtime", runtime)
            self.assertEqual(bad.returncode, 1)
            self.assertIn("not a `<type>:<namespace>/<name>` key: 'kafka-clients'", bad.stderr)

    def test_normalize(self):
        with tempfile.TemporaryDirectory() as tmp:
            raw = self.write(tmp, "raw.json", bom(root={"bom-ref": "r", "name": "x", "version": "0.1.0"}, vulnerabilities=[]))
            out = os.path.join(tmp, "out.json")
            identity = json.dumps(NormalizeTest.IDENTITY)
            failed = self.run_script("normalize", raw, out, "--version", "0.2.0", "--identity", identity)
            self.assertEqual(failed.returncode, 1)
            self.assertTrue(failed.stderr.startswith(f"{raw}: "), failed.stderr)
            self.assertIn("version '0.1.0', expected '0.2.0'", failed.stderr)
            self.assertFalse(os.path.exists(out))
            passed = self.run_script("normalize", raw, out, "--version", "0.1.0", "--identity", identity)
            self.assertEqual((passed.returncode, passed.stderr), (0, ""))
            with open(out, encoding="utf-8") as fh:
                written = json.load(fh)
            self.assertNotIn("vulnerabilities", written)
            self.assertEqual(written["metadata"]["component"]["purl"], NormalizeTest.IDENTITY["purl"])

    def test_maven_test_only(self):
        n = MavenTestOnlyTest.node
        with tempfile.TemporaryDirectory() as tmp:
            a = self.write(tmp, "a.json", n("g", "a", children=[n("z", "zeta", "test"), n("b", "beta", "test"),
                                                                n("c", "runtime", "compile")]))
            b = self.write(tmp, "b.json", n("g", "b"))
            deployed = self.write(tmp, "deployed.txt", "a\nb\n")
            modules = self.write(tmp, "modules.txt", f"a\t{a}\nb\t{b}\n")
            ok = self.run_script("maven-test-only", modules, "--deployed", deployed)
            self.assertEqual((ok.returncode, ok.stdout, ok.stderr), (0, "maven:b/beta\nmaven:z/zeta\n", ""))
            self.write(tmp, "modules.txt", f"a\t{a}\nb {b}\n")
            no_tab = self.run_script("maven-test-only", modules, "--deployed", deployed)
            self.assertEqual((no_tab.returncode, no_tab.stdout), (1, ""))
            self.assertIn("line 2 is not `<artifactId>\\t<file>`", no_tab.stderr)
            self.write(tmp, "modules.txt", f"a\t{a}\n")
            missing = self.run_script("maven-test-only", modules, "--deployed", deployed)
            self.assertEqual((missing.returncode, missing.stdout), (1, ""))
            self.assertIn("deployed module(s) without a dependency tree in the module list: b", missing.stderr)


if __name__ == "__main__":
    unittest.main()
