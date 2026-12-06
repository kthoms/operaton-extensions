#!/usr/bin/env python3
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Tests of the manifest parser, the manifest check, the released-version recording (ext.py) and
the catalog Status column (tools/generate-catalog.py). Standard library only.

Run from the repository root: python3 -m unittest discover -s .github/scripts -p 'test_*.py'
"""
import importlib.util
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / ".github" / "scripts"))
import ext  # noqa: E402

_spec = importlib.util.spec_from_file_location("generate_catalog", ROOT / "tools" / "generate-catalog.py")
catalog = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(catalog)

GROUP = "io.github.kthoms.operaton.connector.demo"
MANIFEST = f"""\
id: demo
kind: connector
title: "Demo Connector"
shortDescription: "Does demo things, with a comma."
icon: "🔌"
buildSystem: maven
compatibility: [2.0, 2.1, 2.2]
since: 2.2
status: incubating
operatonVersion: "2.2"
requires: "Operaton 2.0, 2.1, 2.2"
tags:
  - {{ label: "Java", category: runtime }}
  - {{ label: "Incubating", category: concept }}
coordinates:
  - {{ type: maven, groupId: "{GROUP}", artifactId: demo-connector }}
  - {{ type: maven, groupId: "{GROUP}", artifactId: demo-connector-spring-boot-starter, label: "Spring Boot starter" }}
authors:
  - {{ name: "Karsten Thoms", url: "https://github.com/kthoms" }}
license: "Apache-2.0"
documentationUrl: "https://github.com/kthoms/operaton-extensions/blob/develop/connectors/demo/README.md"
"""
README = f"""\
# Demo

```xml
<dependency>
  <groupId>{GROUP}</groupId>
  <artifactId>demo-connector</artifactId>
  <version>VERSION</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
  <version>2.2.0</version>
</dependency>
```

Put `demo-connector-VERSION.jar` into `lib/`.
"""
POM = "<project><artifactId>{}</artifactId><packaging>jar</packaging></project>"


class Repo:
    """A throwaway repository root with connectors/demo, entered as the current directory."""

    def __enter__(self):
        self.old = os.getcwd()
        self.dir = Path(tempfile.mkdtemp())
        demo = self.dir / "connectors" / "demo"
        for module in ("demo-connector", "demo-connector-spring-boot-starter"):
            (demo / module).mkdir(parents=True)
            (demo / module / "pom.xml").write_text(POM.format(module))
        (demo / "extension.yml").write_text(MANIFEST, encoding="utf-8")
        (demo / "README.md").write_text(README, encoding="utf-8")
        (demo / "CHANGELOG.md").write_text("<version>0.0.1</version> demo-connector-0.0.1.jar\n")
        os.chdir(self.dir)
        return self

    def __exit__(self, *exc):
        os.chdir(self.old)
        shutil.rmtree(self.dir)

    def path(self, rel):
        return self.dir / "connectors" / "demo" / rel


def parse(text):
    with tempfile.NamedTemporaryFile("w", suffix=".yml", delete=False, encoding="utf-8") as f:
        f.write(text)
    try:
        return ext.parse_manifest(f.name)
    finally:
        os.unlink(f.name)


class ParserTest(unittest.TestCase):
    def test_flow_mapping_items_and_quoted_commas(self):
        data = parse(MANIFEST)
        self.assertEqual(data["shortDescription"], "Does demo things, with a comma.")
        self.assertEqual(data["compatibility"], ["2.0", "2.1", "2.2"])
        self.assertEqual(data["coordinates"][1], {"type": "maven", "groupId": GROUP,
                                                  "artifactId": "demo-connector-spring-boot-starter",
                                                  "label": "Spring Boot starter"})

    def test_minor_2_10_stays_a_string(self):
        self.assertEqual(parse("compatibility: [2.9, 2.10]\n")["compatibility"], ["2.9", "2.10"])

    def test_rejected_shapes(self):
        for text in ("a: x\n  b: 1\n",                       # nested structure
                     "a: { b: c }\n",                        # flow mapping outside a list
                     "a:\n  - { b: [c] }\n",                 # nested flow collection
                     "a:\n  - { b: c, b: d }\n",             # duplicate key
                     "a:\n  - { b }\n",                      # not key: value
                     'a:\n  - { b: "c\\"d" }\n',             # escaped quote: would not round-trip
                     "a:\n  - { b: c\n",                     # unterminated
                     "a: [b, , c]\n",                        # empty element
                     "- x\n"):                               # list item without a key
            with self.subTest(text=text), self.assertRaises(ValueError):
                parse(text)

    def test_trailing_comment_ignored(self):
        self.assertEqual(parse("a:\n  - { b: c } # note\n")["a"], [{"b": "c"}])


class ManifestCheckTest(unittest.TestCase):
    def test_valid(self):
        with Repo():
            self.assertEqual(ext.manifest_errors("connectors/demo"), [])

    def assert_error(self, old, new, fragment):
        with Repo() as repo:
            path = repo.path("extension.yml")
            text = path.read_text(encoding="utf-8")
            self.assertIn(old, text)
            path.write_text(text.replace(old, new), encoding="utf-8")
            errors = "\n".join(ext.manifest_errors("connectors/demo"))
            self.assertIn(fragment, errors)

    def test_inconsistent_and_wrong_values(self):
        cases = [
            ('requires: "Operaton 2.0, 2.1, 2.2"', 'requires: "Operaton 2.2"', "requires"),
            ('operatonVersion: "2.2"', 'operatonVersion: "2.1"', "operatonVersion"),
            ('  - { label: "Incubating", category: concept }\n', "", "Incubating"),
            ("artifactId: demo-connector }", "artifactId: other-connector }", "artifactId must be"),
            (f'groupId: "{GROUP}", artifactId: demo-connector }}', 'groupId: "x.y", artifactId: demo-connector }',
             "groupId must be"),
            ("artifactId: demo-connector }", 'artifactId: demo-connector, version: "0.1.0" }', "same released version"),
            ("artifactId: demo-connector }", 'artifactId: demo-connector, version: "0.1.0-SNAPSHOT" }',
             "not a release version"),
            ("type: maven, groupId", "type: npm, groupId", "must be 'maven'"),
            ("documentationUrl: \"https://github.com/kthoms/operaton-extensions/blob/develop/connectors/demo",
             "documentationUrl: \"https://example.org/connectors/demo", "documentationUrl"),
            ("id: demo", "id: other", "must equal the folder name"),
            ("kind: connector", "kind: client", "not one of plugin, connector, client-sdk"),
            ("buildSystem: maven", "buildSystem: gradle", "buildSystem 'gradle'"),
        ]
        for old, new, fragment in cases:
            with self.subTest(fragment=fragment):
                self.assert_error(old, new, fragment)

    def test_every_required_key(self):
        for key in ext.REQUIRED_KEYS:
            with self.subTest(key=key), Repo() as repo:
                path = repo.path("extension.yml")
                lines = path.read_text(encoding="utf-8").split("\n")
                out, skipping = [], False
                for line in lines:  # drop the key and its block list items
                    if re.match(r"^[A-Za-z]", line):
                        skipping = line.split(":", 1)[0] == key
                    if not skipping:
                        out.append(line)
                path.write_text("\n".join(out), encoding="utf-8")
                self.assertIn(f"'{key}' is missing", "\n".join(ext.manifest_errors("connectors/demo")))

    def test_published_module_without_coordinate(self):
        with Repo() as repo:
            module = repo.path("demo-connector-test")
            module.mkdir()
            (module / "pom.xml").write_text(POM.format("demo-connector-test"))
            self.assertIn("demo-connector-test has no maven coordinate",
                          "\n".join(ext.manifest_errors("connectors/demo")))
            (module / "pom.xml").write_text("<project><properties><maven.deploy.skip>true</maven.deploy.skip>"
                                            "</properties></project>")
            self.assertEqual(ext.manifest_errors("connectors/demo"), [])

    def test_documentation_versions(self):
        for bad in ("<version><version></version>", "<version>${v}</version>", "<version>&lt;version&gt;</version>"):
            with self.subTest(bad=bad), Repo() as repo:
                readme = repo.path("README.md")
                readme.write_text(readme.read_text().replace("<version>VERSION</version>", bad))
                self.assertTrue(ext.manifest_errors("connectors/demo"))
        with Repo() as repo:
            repo.path("README.md").write_text("# no install section\n")
            self.assertIn("no <dependency> block", "\n".join(ext.manifest_errors("connectors/demo")))


class ReleaseVersionTest(unittest.TestCase):
    def test_records_and_rewrites_only_own_snippets(self):
        with Repo() as repo:
            self.assertIsNone(ext.released_version("connectors/demo"))
            ext.set_release_version("connectors/demo", "0.1.0")
            self.assertEqual(ext.released_version("connectors/demo"), "0.1.0")
            readme = repo.path("README.md").read_text()
            self.assertIn("<version>0.1.0</version>", readme)
            self.assertIn("<version>2.2.0</version>", readme)  # another groupId: untouched
            self.assertIn("demo-connector-0.1.0.jar", readme)
            self.assertIn("0.0.1", repo.path("CHANGELOG.md").read_text())  # CHANGELOG excluded
            manifest = repo.path("extension.yml").read_text(encoding="utf-8")
            self.assertIn('label: "Spring Boot starter", version: "0.1.0" }', manifest)
            self.assertEqual(ext.manifest_errors("connectors/demo"), [])
            # the next release replaces the recorded version, and repeating it changes nothing
            ext.set_release_version("connectors/demo", "0.2.0")
            ext.set_release_version("connectors/demo", "0.2.0")
            readme = repo.path("README.md").read_text()
            self.assertNotIn("0.1.0", readme + repo.path("extension.yml").read_text())
            self.assertEqual(readme.count("0.2.0"), 2)

    def test_failure_changes_nothing(self):
        with Repo() as repo:
            repo.path("README.md").write_text("# no install section\n")
            before = repo.path("extension.yml").read_text(encoding="utf-8")
            with self.assertRaises(SystemExit):
                ext.set_release_version("connectors/demo", "0.1.0")
            self.assertEqual(repo.path("extension.yml").read_text(encoding="utf-8"), before)

    def test_rejects_non_release_versions(self):
        for version in ("0.1", "0.1.0-SNAPSHOT", "v0.1.0", ""):
            with self.subTest(version=version), Repo(), self.assertRaises(SystemExit):
                ext.set_release_version("connectors/demo", version)

    def test_comment_on_a_coordinate_line_refused(self):
        with Repo() as repo:
            path = repo.path("extension.yml")
            path.write_text(path.read_text(encoding="utf-8").replace(
                "artifactId: demo-connector }", "artifactId: demo-connector } # main jar"), encoding="utf-8")
            with self.assertRaises(SystemExit):
                ext.set_release_version("connectors/demo", "0.1.0")


class StatusLabelTest(unittest.TestCase):
    def label(self, version, status="incubating"):
        coordinate = {"type": "maven"} if version is None else {"type": "maven", "version": version}
        return catalog.status_label({"coordinates": [coordinate], "status": status, "folder": "x"})

    def test_labels(self):
        self.assertEqual(self.label(None), "Incubating")
        self.assertEqual(self.label(None, "stable"), "Stable")
        self.assertEqual(self.label("0.1.0"), "0.1.0 - Incubating")
        self.assertEqual(self.label("0.10.2", "stable"), "0.10.2 - Incubating")
        self.assertEqual(self.label("1.0.0", "stable"), "1.0.0")
        self.assertEqual(self.label("1.2.0", "deprecated"), "1.2.0 - Deprecated")
        self.assertEqual(self.label("0.3.0", "deprecated"), "0.3.0 - Incubating - Deprecated")


class ManifestKeyReadersTest(unittest.TestCase):
    """Every manifest key a script reads exists in the schema: a renamed key with a reader left
    behind fails here, not in a release."""

    def test_readers_use_schema_keys(self):
        known = set(ext.REQUIRED_KEYS)
        pattern = re.compile(r"""(?:manifest_get|ext_py manifest|ext\.py manifest)\s+"?\$?\{?\w+\}?"?\s+"?([A-Za-z]+)""")
        found = []
        for folder in (ROOT / ".github", ROOT / "tools", ROOT / ".claude"):
            for path in folder.rglob("*"):
                if path.is_file() and path.suffix in (".sh", ".yml", ".yaml", ".py", ".md") and path.name != "test_ext.py":
                    for key in pattern.findall(path.read_text(encoding="utf-8", errors="replace")):
                        found.append((path.relative_to(ROOT).as_posix(), key))
        self.assertTrue(found, "no manifest readers found: the pattern is stale")
        unknown = [f"{p}: {k}" for p, k in found if k not in known]
        self.assertEqual(unknown, [])

    def test_every_manifest_passes(self):
        os.chdir(ROOT)
        for manifest in sorted(ROOT.glob("*/*/extension.yml")):
            ext_path = manifest.parent.relative_to(ROOT).as_posix()
            with self.subTest(ext=ext_path):
                self.assertEqual(ext.manifest_errors(ext_path), [])


class ReleaseInfoTest(unittest.TestCase):
    def test_released_version_at_ref(self):
        out = subprocess.run([sys.executable, str(ROOT / ".github/scripts/ext.py"), "released-version",
                              "connectors/s3", "HEAD"], cwd=ROOT, capture_output=True, text=True)
        self.assertIn(out.returncode, (0, 3))
        if out.returncode == 0:
            self.assertRegex(out.stdout.strip(), r"^[0-9]+\.[0-9]+\.[0-9]+$")


if __name__ == "__main__":
    unittest.main()
