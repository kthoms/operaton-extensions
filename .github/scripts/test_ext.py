#!/usr/bin/env python3
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Tests of the manifest parser, the manifest check, the released-version recording (ext.py) and
the catalog Status column (tools/generate-catalog.py), of the REST API client generation (tools/rest-client/generate.sh). Standard library only.

Run from the repository root: python3 -m unittest discover -s .github/scripts -p 'test_*.py'
"""
import contextlib
import hashlib
import io
import importlib.util
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import textwrap
import unittest
import zipfile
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
technologies:
  - {{ name: "Demo Service" }}
  - {{ name: "Demo client", version: "3.9", property: demo-client.version }}
tags:
  - {{ label: "Java", category: runtime }}
  - {{ label: "Incubating", category: concept }}
coordinates:
  - {{ type: maven, groupId: "{GROUP}", artifactId: demo-connector }}
  - {{ type: maven, groupId: "{GROUP}", artifactId: demo-connector-spring-boot-starter, label: "Spring Boot starter" }}
authors:
  - {{ name: "Karsten Thoms", url: "https://github.com/kthoms" }}
license: "Apache-2.0"
documentationUrl: "https://github.com/kthoms/operaton-extensions/blob/HEAD/connectors/demo/README.md"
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
CLIENT_POM = ("<project><artifactId>demo-connector</artifactId><packaging>jar</packaging>"
              "<properties><demo-client.version>3.9.1</demo-client.version></properties></project>")


class Repo:
    """A throwaway repository root with connectors/demo, entered as the current directory."""

    def __enter__(self):
        self.old = os.getcwd()
        self.dir = Path(tempfile.mkdtemp())
        demo = self.dir / "connectors" / "demo"
        for module in ("demo-connector", "demo-connector-spring-boot-starter"):
            (demo / module).mkdir(parents=True)
            (demo / module / "pom.xml").write_text(CLIENT_POM if module == "demo-connector" else POM.format(module))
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

    def test_maven_client(self):
        # clients/java-rest: kind client-sdk, <kind> "client" in the Maven coordinates
        with Repo() as repo:
            demo = repo.dir / "clients" / "java-rest"
            (demo / "java-rest-client").mkdir(parents=True)
            (demo / "java-rest-client" / "pom.xml").write_text(POM.format("java-rest-client"))
            group = "io.github.kthoms.operaton.client.java-rest"
            text = MANIFEST.replace("kind: connector", "kind: client-sdk").replace("id: demo", "id: java-rest")
            text = text.replace(GROUP, group).replace("connectors/demo", "clients/java-rest")
            text = re.sub(r"(?m)^technologies:\n(?:[ \t]+.*\n)+", "", text)
            text = re.sub(r"(?m)^.*spring-boot-starter.*\n", "", text).replace("demo-connector", "java-rest-client")
            (demo / "extension.yml").write_text(text, encoding="utf-8")
            (demo / "README.md").write_text(README.replace(GROUP, group), encoding="utf-8")
            self.assertEqual(ext.manifest_errors("clients/java-rest"), [])
            (demo / "extension.yml").write_text(text.replace(group, GROUP), encoding="utf-8")
            self.assertIn(f"groupId must be {group}", "\n".join(ext.manifest_errors("clients/java-rest")))
            (demo / "extension.yml").write_text(text.replace("java-rest-client }", "java-rest-lib }"), encoding="utf-8")
            self.assertIn("artifactId must be java-rest-client", "\n".join(ext.manifest_errors("clients/java-rest")))
            # maven is the build of java-rest alone, and java-rest has no other
            (demo / "extension.yml").write_text(text.replace("buildSystem: maven", "buildSystem: npm"), encoding="utf-8")
            self.assertIn("java-rest is built with maven, not 'npm'", "\n".join(ext.manifest_errors("clients/java-rest")))

    def test_only_rest_clients_below_2_0(self):
        # SCOPE-4: every kind of extension, so that a new kind is caught too
        for folder, name, allowed in (("connectors", "demo", False), ("plugins", "demo", False), ("plugins", "demo-rest", False),
                                      ("clients", "js", False), ("clients", "js-rest", True), ("clients", "java-rest", True)):
            for minor in ("0.9", "1.0", "1.1"):
                with self.subTest(ext=f"{folder}/{name}", minor=minor), Repo() as repo:
                    demo = repo.dir / folder / name
                    demo.mkdir(parents=True, exist_ok=True)
                    text = re.sub(r"(?m)^compatibility: .*$", f"compatibility: [{minor}, 2.2]", MANIFEST)
                    (demo / "extension.yml").write_text(text, encoding="utf-8")
                    found = "below 2.0 (SCOPE-4)" in "\n".join(ext.manifest_errors(f"{folder}/{name}"))
                    self.assertEqual(found, not allowed)

    def test_inconsistent_and_wrong_values(self):
        cases = [
            ('operatonVersion: "2.2"\n', 'operatonVersion: "2.2"\nrequires: "Operaton 2.0, 2.1, 2.2"\n',
             "'requires' is no longer part of the manifest"),
            ('version: "3.9", property', 'version: "3.8", property', "version '3.8' must be '3.9'"),
            ('version: "3.9", property', 'version: "3.9.1", property', "is not major.minor"),
            ("property: demo-client.version", "property: other.version", "'other.version' is not set"),
            (', property: demo-client.version }', ' }', "version and property go together"),
            ('{ name: "Demo Service" }', '{ name: "Demo Service", vendor: "x" }', "unknown keys vendor"),
            ('{ name: "Demo Service" }', '{ label: "Demo Service" }', "needs a name"),
            ('  - { name: "Demo Service" }\n', '  - plain\n', "technologies entry 1 must be"),
            ('operatonVersion: "2.2"', 'operatonVersion: "2.1"', "operatonVersion"),
            ('  - { label: "Incubating", category: concept }\n', "", "Incubating"),
            ("artifactId: demo-connector }", "artifactId: other-connector }", "artifactId must be"),
            (f'groupId: "{GROUP}", artifactId: demo-connector }}', 'groupId: "x.y", artifactId: demo-connector }',
             "groupId must be"),
            ("artifactId: demo-connector }", 'artifactId: demo-connector, version: "0.1.0" }', "same released version"),
            ("artifactId: demo-connector }", 'artifactId: demo-connector, version: "0.1.0-SNAPSHOT" }',
             "not a release version"),
            ("type: maven, groupId", "type: npm, groupId", "must be 'maven'"),
            ("documentationUrl: \"https://github.com/kthoms/operaton-extensions/blob/HEAD/connectors/demo",
             "documentationUrl: \"https://example.org/connectors/demo", "documentationUrl"),
            ("id: demo", "id: other", "must equal the folder name"),
            ("kind: connector", "kind: client", "not one of plugin, connector, client-sdk"),
            ("buildSystem: maven", "buildSystem: gradle", "buildSystem 'gradle'"),
        ]
        for old, new, fragment in cases:
            with self.subTest(fragment=fragment):
                self.assert_error(old, new, fragment)

    def test_every_required_key(self):
        for key in ext.REQUIRED_KEYS + ext.CONNECTOR_KEYS:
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

    def test_technology_property_must_agree_across_poms_but_example_is_ignored(self):
        with Repo() as repo:
            example = repo.path("example")
            example.mkdir()
            (example / "pom.xml").write_text("<project><properties><demo-client.version>9.9.9"
                                             "</demo-client.version></properties></project>")
            self.assertEqual(ext.manifest_errors("connectors/demo"), [])
            starter = repo.path("demo-connector-spring-boot-starter") / "pom.xml"
            starter.write_text(starter.read_text().replace(
                "<packaging>jar</packaging>",
                "<packaging>jar</packaging><properties><demo-client.version>4.0.0</demo-client.version></properties>"))
            self.assertIn("'demo-client.version' has different values", "\n".join(ext.manifest_errors("connectors/demo")))

    def test_technology_version_from_the_aggregator_pom_and_release_suffix(self):
        with Repo() as repo:
            module = repo.path("demo-connector") / "pom.xml"
            module.write_text(POM.format("demo-connector"))
            repo.path("pom.xml").write_text("<project><packaging>pom</packaging><properties>"
                                            "<demo-client.version>3.9.0.RELEASE</demo-client.version>"
                                            "</properties></project>")
            self.assertEqual(ext.manifest_errors("connectors/demo"), [])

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


class BuildInputsTest(unittest.TestCase):
    """What the build takes from ext.py, which is not a build-selecting script: the Operaton patch
    pinned for each compatibility folder, and the build keys of every manifest."""

    def test_pinned_patch_per_compatibility_folder(self):
        folders = sorted((ROOT / "compatibility").glob("operaton-*/pom.xml"))
        self.assertTrue(folders)
        for pom in folders:
            minor = pom.parent.name.removeprefix("operaton-")
            with self.subTest(minor=minor):
                version = ext.compat_version(str(pom))
                self.assertRegex(version, r"^" + re.escape(minor) + r"\.[0-9]+$")

    def test_build_keys_of_every_manifest(self):
        for manifest in sorted(ROOT.glob("*/*/extension.yml")):
            with self.subTest(ext=manifest.parent.name):
                data = ext.parse_manifest(manifest)
                self.assertIn(data["buildSystem"], ext.BUILDS)
                self.assertTrue(all(ext.MINOR_RE.match(m) for m in data["compatibility"]))


class DotnetVersionTest(unittest.TestCase):
    """The dotnet build keeps its version in Directory.Build.props <Version>; set-version rewrites
    exactly that element and project_version reads it back (the release version and the next
    development version both go through it)."""

    PROPS = "<Project>\n  <PropertyGroup>\n    <Version>0.1.0-SNAPSHOT</Version>\n    <Other>0.1.0-SNAPSHOT</Other>\n  </PropertyGroup>\n</Project>\n"

    def make(self, props):
        tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, tmp)
        dest = tmp / "clients" / "dotnet"
        dest.mkdir(parents=True)
        shutil.copy(ROOT / "clients" / "dotnet" / "extension.yml", dest / "extension.yml")
        (dest / "Directory.Build.props").write_text(props, encoding="utf-8")
        return dest

    def test_set_version_rewrites_only_the_version_element(self):
        dest = self.make(self.PROPS)
        self.assertEqual(ext.project_version(dest), "0.1.0-SNAPSHOT")
        ext.set_version(dest, "0.1.0")
        text = (dest / "Directory.Build.props").read_text(encoding="utf-8")
        self.assertIn("<Version>0.1.0</Version>", text)
        self.assertIn("<Other>0.1.0-SNAPSHOT</Other>", text)
        self.assertEqual(ext.project_version(dest), "0.1.0")

    def test_missing_version_element_fails_loudly(self):
        dest = self.make("<Project/>\n")
        self.assertIsNone(ext.project_version(dest))
        with self.assertRaises(SystemExit):
            ext.set_version(dest, "0.1.0")


class BashVersionTest(unittest.TestCase):
    """The bash build keeps its version in the line ETC_VERSION="<version>" (column 0) of
    operaton-etc.sh; set-version rewrites exactly that line and fails loudly when there is not
    exactly one, and project_version reads it back."""

    LIB = '#!/usr/bin/env bash\n# ETC_VERSION="9.9.9" in a comment is not the version line\nETC_VERSION="0.1.0-SNAPSHOT"\nETC_OTHER="0.1.0-SNAPSHOT"\n  ETC_VERSION="indented"\n'

    def make(self, lib):
        tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, tmp)
        dest = tmp / "clients" / "bash"
        dest.mkdir(parents=True)
        shutil.copy(ROOT / "clients" / "bash" / "extension.yml", dest / "extension.yml")
        (dest / "operaton-etc.sh").write_text(lib, encoding="utf-8")
        return dest

    def test_set_version_rewrites_only_the_version_line(self):
        dest = self.make(self.LIB)
        self.assertEqual(ext.project_version(dest), "0.1.0-SNAPSHOT")
        ext.set_version(dest, "0.1.0")
        text = (dest / "operaton-etc.sh").read_text(encoding="utf-8")
        self.assertIn('\nETC_VERSION="0.1.0"\n', text)
        self.assertIn('# ETC_VERSION="9.9.9" in a comment', text)
        self.assertIn('ETC_OTHER="0.1.0-SNAPSHOT"', text)
        self.assertIn('  ETC_VERSION="indented"', text)
        self.assertEqual(ext.project_version(dest), "0.1.0")

    def test_missing_version_line_fails_loudly(self):
        dest = self.make("#!/usr/bin/env bash\n")
        self.assertIsNone(ext.project_version(dest))
        with self.assertRaises(SystemExit):
            ext.set_version(dest, "0.1.0")

    def test_two_version_lines_fail_loudly(self):
        dest = self.make('ETC_VERSION="0.1.0-SNAPSHOT"\nETC_VERSION="0.2.0"\n')
        with self.assertRaises(SystemExit):
            ext.set_version(dest, "0.1.0")
        self.assertIn('ETC_VERSION="0.1.0-SNAPSHOT"', (dest / "operaton-etc.sh").read_text(encoding="utf-8"))


class RubyVersionTest(unittest.TestCase):
    """The ruby build keeps its version in the line  VERSION = "<version>"  (module-indented) of
    lib/operaton/external_task_client/version.rb; set-version rewrites exactly that line and
    project_version and set-version fail loudly when there is not exactly one."""

    LIB = ('# frozen_string_literal: true\n\n# VERSION = "9.9.9" in a comment is not the version line\n'
           'module Operaton\n  module ExternalTaskClient\n    VERSION = "0.1.0.pre"\n  end\nend\n')

    def make(self, lib):
        tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, tmp)
        dest = tmp / "clients" / "ruby"
        (dest / "lib" / "operaton" / "external_task_client").mkdir(parents=True)
        shutil.copy(ROOT / "clients" / "ruby" / "extension.yml", dest / "extension.yml")
        (dest / "lib" / "operaton" / "external_task_client" / "version.rb").write_text(lib, encoding="utf-8")
        return dest

    def version_file(self, dest):
        return dest / "lib" / "operaton" / "external_task_client" / "version.rb"

    def test_set_version_rewrites_only_the_version_line(self):
        dest = self.make(self.LIB)
        self.assertEqual(ext.project_version(dest), "0.1.0.pre")
        ext.set_version(dest, "0.1.0")
        text = self.version_file(dest).read_text(encoding="utf-8")
        self.assertIn('\n    VERSION = "0.1.0"\n', text)
        self.assertIn('# VERSION = "9.9.9" in a comment', text)
        self.assertEqual(ext.project_version(dest), "0.1.0")

    def test_missing_version_line_fails_loudly(self):
        dest = self.make("module Operaton\nend\n")
        with self.assertRaises(SystemExit):
            ext.project_version(dest)
        with self.assertRaises(SystemExit):
            ext.set_version(dest, "0.1.0")

    def test_two_version_lines_fail_loudly(self):
        dest = self.make('module A\n  VERSION = "0.1.0.pre"\n  VERSION = "0.2.0"\nend\n')
        with self.assertRaises(SystemExit):
            ext.project_version(dest)
        with self.assertRaises(SystemExit):
            ext.set_version(dest, "0.1.0")
        self.assertIn('VERSION = "0.1.0.pre"', self.version_file(dest).read_text(encoding="utf-8"))

    def test_set_version_rewrites_the_gem_line_of_the_lock_files(self):
        dest = self.make(self.LIB)
        (dest / "example").mkdir()
        lock = ("PATH\n  remote: .\n  specs:\n    operaton-external-task-client (0.1.0.pre)\n\nGEM\n  remote: https://rubygems.org/\n  specs:\n"
                "    other-gem (0.1.0.pre)\n\nCHECKSUMS\n  operaton-external-task-client (0.1.0.pre)\n  other-gem (0.1.0.pre) sha256=abc\n\nBUNDLED WITH\n   2.6.9\n")
        (dest / "Gemfile.lock").write_text(lock, encoding="utf-8")
        (dest / "example" / "Gemfile.lock").write_text(lock.replace("remote: .\n", "remote: ..\n"), encoding="utf-8")
        ext.set_version(dest, "0.1.0")
        for path in (dest / "Gemfile.lock", dest / "example" / "Gemfile.lock"):
            text = path.read_text(encoding="utf-8")
            self.assertIn("    operaton-external-task-client (0.1.0)\n", text)
            self.assertIn("    other-gem (0.1.0.pre)\n", text)
            # the CHECKSUMS entry of the path gem follows too: a frozen install fails on a stale one
            self.assertIn("\n  operaton-external-task-client (0.1.0)\n", text)
            self.assertIn("\n  other-gem (0.1.0.pre) sha256=abc\n", text)

    def lock_text(self, path_gem=True, checksum_gem=True):
        return ("PATH\n  remote: .\n  specs:\n" + ("    operaton-external-task-client (0.1.0.pre)\n" if path_gem else "") +
                "\nGEM\n  remote: https://rubygems.org/\n  specs:\n    other-gem (0.1.0.pre)\n\nCHECKSUMS\n" +
                ("  operaton-external-task-client (0.1.0.pre)\n" if checksum_gem else "") + "  other-gem (0.1.0.pre) sha256=abc\n\nBUNDLED WITH\n   2.6.9\n")

    def test_a_lock_without_the_path_entry_fails_loudly(self):
        dest = self.make(self.LIB)
        (dest / "Gemfile.lock").write_text(self.lock_text(path_gem=False), encoding="utf-8")
        with self.assertRaises(SystemExit) as cm, contextlib.redirect_stderr(io.StringIO()) as err:
            ext.set_version(dest, "0.1.0")
        self.assertEqual(cm.exception.code, 2)
        self.assertIn(str(dest / "Gemfile.lock"), err.getvalue())
        self.assertIn("PATH", err.getvalue())

    def test_a_lock_without_the_checksums_entry_fails_loudly(self):
        dest = self.make(self.LIB)
        (dest / "Gemfile.lock").write_text(self.lock_text(checksum_gem=False), encoding="utf-8")
        with self.assertRaises(SystemExit) as cm, contextlib.redirect_stderr(io.StringIO()) as err:
            ext.set_version(dest, "0.1.0")
        self.assertEqual(cm.exception.code, 2)
        self.assertIn(str(dest / "Gemfile.lock"), err.getvalue())
        self.assertIn("CHECKSUMS", err.getvalue())


class PhpVersionTest(unittest.TestCase):
    """The composer build keeps its version in the constant VERSION of src/Version.php (composer.json
    has none: Packagist reads the tag); set-version rewrites exactly that line and fails loudly when
    there is not exactly one, and project_version reads it back."""

    SRC = "final class Version\n{\n    // public const VERSION = '9.9.9'; in a comment is not the version line\n    public const VERSION = '0.1.0-SNAPSHOT';\n    public const OTHER = '0.1.0-SNAPSHOT';\n}\n"

    def make(self, src):
        tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, tmp)
        dest = tmp / "clients" / "php"
        (dest / "src").mkdir(parents=True)
        shutil.copy(ROOT / "clients" / "php" / "extension.yml", dest / "extension.yml")
        (dest / "src" / "Version.php").write_text(src, encoding="utf-8")
        return dest

    def test_set_version_rewrites_only_the_version_line(self):
        dest = self.make(self.SRC)
        self.assertEqual(ext.project_version(dest), "0.1.0-SNAPSHOT")
        ext.set_version(dest, "0.1.0")
        text = (dest / "src" / "Version.php").read_text(encoding="utf-8")
        self.assertIn("\n    public const VERSION = '0.1.0';\n", text)
        self.assertIn("// public const VERSION = '9.9.9'; in a comment", text)
        self.assertIn("public const OTHER = '0.1.0-SNAPSHOT';", text)
        self.assertEqual(ext.project_version(dest), "0.1.0")

    def test_missing_version_line_fails_loudly(self):
        dest = self.make("final class Version\n{\n}\n")
        self.assertIsNone(ext.project_version(dest))
        with self.assertRaises(SystemExit):
            ext.set_version(dest, "0.1.0")

    def test_missing_version_file_fails_loudly_naming_the_file(self):
        dest = self.make(self.SRC)
        (dest / "src" / "Version.php").unlink()
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr), self.assertRaises(SystemExit) as raised:
            ext.project_version(dest)
        self.assertEqual(raised.exception.code, 2)
        self.assertIn("Version.php", stderr.getvalue())
        self.assertIn("not found", stderr.getvalue())

    def test_two_version_lines_fail_loudly(self):
        dest = self.make("    public const VERSION = '0.1.0-SNAPSHOT';\n    public const VERSION = '0.2.0';\n")
        with self.assertRaises(SystemExit):
            ext.set_version(dest, "0.1.0")
        self.assertIn("'0.1.0-SNAPSHOT'", (dest / "src" / "Version.php").read_text(encoding="utf-8"))


class MvnRetryTest(unittest.TestCase):
    """mvn-retry.sh retries a failed download of the Maven distribution (the wrapper's own fetch),
    and its mirror attempts point the wrapper at the mirror too."""

    def run_retry(self, failures, text="wget: Failed to fetch https://repo.maven.apache.org/maven2/org/apache/maven/"
                                       "apache-maven/3.10.2/apache-maven-3.10.2-bin.zip"):
        with tempfile.TemporaryDirectory() as tmp:
            calls = Path(tmp) / "calls"
            fake = Path(tmp) / "mvn"
            fake.write_text(f"""#!/usr/bin/env bash
echo "${{MVNW_REPOURL:-central}} $*" >> "{calls}"
n=$(wc -l < "{calls}")
if [ "$n" -le {failures} ]; then echo "{text}"; exit 1; fi
echo ok
""")
            fake.chmod(0o755)
            settings = Path(tmp) / "settings.xml"
            settings.write_text("<settings/>")
            env = dict(os.environ, MVN_CMD=str(fake), MVN_RETRY_PAUSE="0", MVN_MIRROR_SETTINGS=str(settings))
            env.pop("MVNW_REPOURL", None)
            r = subprocess.run(["bash", str(ROOT / ".github/scripts/mvn-retry.sh"), "verify"], env=env,
                               capture_output=True, text=True)
            return r.returncode, calls.read_text().splitlines()

    def test_distribution_download_is_retried_on_the_mirror(self):
        rc, calls = self.run_retry(failures=2)
        self.assertEqual(rc, 0)
        self.assertEqual(len(calls), 3)
        self.assertTrue(calls[0].startswith("central -s "))     # attempt 1: dependency mirror, wrapper as is
        self.assertTrue(calls[1].startswith("central -U "))     # attempt 2: Central
        self.assertTrue(calls[2].startswith("https://maven-central.storage-download.googleapis.com/maven2 -s "))

    def test_other_failures_are_not_retried(self):
        rc, calls = self.run_retry(failures=1, text="[ERROR] Tests run: 3, Failures: 1")
        self.assertEqual(rc, 1)
        self.assertEqual(len(calls), 1)


class GeneratorDownloadTest(unittest.TestCase):
    """tools/rest-client/generate.sh falls back to the mirror when Maven Central refuses a download,
    and still trusts only the checksum. A fake curl stands in for the network."""

    def run_generate(self, refused):
        with tempfile.TemporaryDirectory() as tmp:
            calls = Path(tmp) / "calls"
            bin_dir = Path(tmp) / "bin"
            bin_dir.mkdir()
            curl = bin_dir / "curl"
            curl.write_text(f"""#!/usr/bin/env bash
while [ $# -gt 1 ]; do [ "$1" != -o ] || out="$2"; shift; done
echo "$1" >> "{calls}"
case "$1" in {refused}) exit 22 ;; esac
echo "not the pinned file" > "$out"
""")
            for tool in ("java", "unzip"):
                (bin_dir / tool).write_text("#!/usr/bin/env bash\nexit 1\n")
            for tool in bin_dir.iterdir():
                tool.chmod(0o755)
            env = dict(os.environ, PATH=f"{bin_dir}{os.pathsep}{os.environ['PATH']}", REST_CLIENT_CACHE=f"{tmp}/cache",
                       MAVEN_CENTRAL="https://central.test", MAVEN_CENTRAL_MIRROR="https://mirror.test")
            r = subprocess.run(["bash", str(ROOT / "tools/rest-client/generate.sh"), "clients/js-rest", "--check"],
                               env=env, capture_output=True, text=True)
            left = [p.name for p in (Path(tmp) / "cache").iterdir()]
            return r, [c.split("/")[2] for c in calls.read_text().splitlines()], left

    def test_mirror_after_central_and_checksum_still_checked(self):
        r, hosts, left = self.run_generate("https://central.test/*")
        self.assertEqual(hosts, ["central.test", "mirror.test"])
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("has sha256", r.stderr)  # the mirror's file is not trusted without its checksum
        self.assertEqual(left, [])

    def test_central_alone_when_it_answers(self):
        self.assertEqual(self.run_generate("none")[1], ["central.test"])

    def test_fails_when_both_refuse(self):
        r, hosts, left = self.run_generate("https://*")
        self.assertEqual(hosts, ["central.test", "mirror.test"])
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("cannot download org/openapitools/", r.stderr)
        self.assertEqual(left, [])


class PublishNpmChoiceTest(unittest.TestCase):
    """The extension dropdown of publish-npm.yml is a static list: it must offer exactly the npm extensions."""

    PLACEHOLDER = "choose a client"

    def test_the_dropdown_lists_every_npm_extension(self):
        workflow = (ROOT / ".github/workflows/publish-npm.yml").read_text(encoding="utf-8")
        block = re.search(r"(?m)^      extension:\n((?:        .*\n)+)", workflow).group(1)
        options = re.findall(r"(?m)^          - (\S+)$", block)
        npm = [str(m.parent.relative_to(ROOT)) for m in ROOT.glob("*/*/extension.yml")
               if re.search(r"(?m)^buildSystem: npm\b", m.read_text(encoding="utf-8"))]
        self.assertEqual(sorted(options), sorted(npm))
        self.assertIn(f"        default: '{self.PLACEHOLDER}'\n", block)
        self.assertIn(f"        options:\n          - '{self.PLACEHOLDER}'\n", block)

    def test_the_run_rejects_the_placeholder(self):
        workflow = (ROOT / ".github/workflows/publish-npm.yml").read_text(encoding="utf-8")
        script = re.search(r"(?ms)- name: Check the inputs\n.*?        run: \|\n(.*?)\n\n", workflow).group(1)
        env = {"PATH": os.environ["PATH"], "EXT": self.PLACEHOLDER, "VERSION": "1.0.0", "RELEASE_RUN": "1",
               "REF_NAME": "main", "DRY_RUN": "true", "OTP": "", "GITHUB_OUTPUT": os.devnull}
        out = subprocess.run(["bash", "-e", "-c", textwrap.dedent(script)], env=env, capture_output=True, text=True)
        self.assertEqual(out.returncode, 1)
        self.assertIn("choose a client in the extension input", out.stdout)
        env["EXT"] = "clients/js-rest"
        out = subprocess.run(["bash", "-e", "-c", textwrap.dedent(script)], env=env, capture_output=True, text=True)
        self.assertEqual(out.returncode, 0, out.stdout + out.stderr)


class ReleaseInfoTest(unittest.TestCase):
    def test_released_version_at_ref(self):
        out = subprocess.run([sys.executable, str(ROOT / ".github/scripts/ext.py"), "released-version",
                              "connectors/s3", "HEAD"], cwd=ROOT, capture_output=True, text=True)
        self.assertIn(out.returncode, (0, 3))
        if out.returncode == 0:
            self.assertRegex(out.stdout.strip(), r"^[0-9]+\.[0-9]+\.[0-9]+$")


class ReleaseVersionSuffixTest(unittest.TestCase):
    """release-info.sh: the .pre suffix is the ruby build's development form and nothing else's;
    only the ruby client's own version files count as version files."""

    INFO = str(ROOT / ".github/scripts/release-info.sh")

    def release_version(self, *args):
        return subprocess.run(["bash", self.INFO, "release-version", *args], capture_output=True, text=True)

    def test_pre_is_stripped_for_ruby_only(self):
        out = self.release_version("0.1.0.pre", "ruby")
        self.assertEqual((out.returncode, out.stdout.strip()), (0, "0.1.0"), out.stderr)
        for build in ("maven", "npm", "python", "cargo", "dotnet", "bash", ""):
            args = ["0.1.0.pre", build] if build else ["0.1.0.pre"]
            out = self.release_version(*args)
            self.assertNotEqual(out.returncode, 0, f"build {build!r} accepted .pre: {out.stdout}")
            self.assertIn("not a SemVer version", out.stdout + out.stderr)

    def test_the_other_development_suffixes_are_unchanged(self):
        for version, build in (("0.1.0-SNAPSHOT", "maven"), ("0.1.0.dev0", "python"), ("0.1.0-SNAPSHOT", "ruby"), ("0.1.0", "ruby")):
            out = self.release_version(version, build)
            self.assertEqual((out.returncode, out.stdout.strip()), (0, "0.1.0"), f"{version} {build}: {out.stderr}")

    def matches_version_file(self, path):
        script = f'eval "$(grep -m1 "^VERSION_FILES_RE=" {self.INFO})"; [[ "$1" =~ $VERSION_FILES_RE ]]'
        return subprocess.run(["bash", "-c", script, "_", path]).returncode == 0

    def test_version_files_of_ruby_are_anchored_to_the_ruby_client(self):
        for path in ("clients/ruby/lib/operaton/external_task_client/version.rb", "clients/ruby/Gemfile.lock",
                     "clients/ruby/example/Gemfile.lock", "connectors/s3/pom.xml", "clients/js/package.json"):
            self.assertTrue(self.matches_version_file(path), path)
        for path in ("clients/php/lib/version.rb", "connectors/s3/src/version.rb", "connectors/s3/Gemfile.lock",
                     "clients/ruby/lib/other/version.rb", "plugins/x/example/Gemfile.lock"):
            self.assertFalse(self.matches_version_file(path), path)


class NormalizeManifestTest(unittest.TestCase):
    """ext.py normalize-manifest: the schema-only keys leave, everything else stays (release-info.sh)."""

    def normalize(self, text, version=""):
        out = subprocess.run([sys.executable, str(ROOT / ".github/scripts/ext.py"), "normalize-manifest", version],
                             input=text, capture_output=True, text=True, check=True)
        return out.stdout

    def test_schema_only_blocks_leave(self):
        base = "id: x\ntitle: X\ntags: [a]\n"
        for name, text in (
            ("requires", 'id: x\nrequires: "Operaton 2.0"\ntitle: X\ntags: [a]\n'),
            ("technologies", 'id: x\ntechnologies:\n  - { name: K, version: "4.4", property: p }\ntitle: X\ntags: [a]\n'),
            ("both", 'id: x\nrequires: "a"\ntechnologies:\n  - { name: K }\n  - { name: L }\ntitle: X\ntags: [a]\n'),
            ("a blank line after the block", 'id: x\ntechnologies:\n  - { name: K }\n\ntitle: X\ntags: [a]\n'),
            ("the last key, no trailing newline", 'id: x\ntitle: X\ntags: [a]\ntechnologies:\n  - { name: K }'),
        ):
            with self.subTest(name):
                self.assertEqual(self.normalize(text), base)

    def test_other_keys_and_versions(self):
        text = "id: x\nversion: 1.2.0\ntechnologies:\n  - { name: K }\ntags: [a]\n"
        # no released version recorded: nothing is replaced, every other key stays
        self.assertEqual(self.normalize(text), "id: x\nversion: 1.2.0\ntags: [a]\n")
        self.assertEqual(self.normalize(text, "1.2.0"), "id: x\nversion: @VERSION@\ntags: [a]\n")
        # a key that only starts like a schema-only key is kept
        self.assertEqual(self.normalize("requiresX: 1\ntechnologies2: 2\n"), "requiresX: 1\ntechnologies2: 2\n")


class RestClientGenerateTest(unittest.TestCase):
    """tools/rest-client/generate.sh offline: a file:// repository and a stub java that copies the document
    into the generated folder, so that every guard runs without the real generator."""

    GENERATED = "clients/demo-rest/src/generated"

    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.dir)
        script = self.dir / "tools/rest-client/generate.sh"
        script.parent.mkdir(parents=True)
        shutil.copy(ROOT / "tools/rest-client/generate.sh", script)
        jar = self.dir / "m2/org/operaton/bpm/operaton-engine-rest-openapi/2.2.3/operaton-engine-rest-openapi-2.2.3.jar"
        cli = self.dir / "m2/org/openapitools/openapi-generator-cli/7.0.0/openapi-generator-cli-7.0.0.jar"
        jar.parent.mkdir(parents=True)
        cli.parent.mkdir(parents=True)
        with zipfile.ZipFile(jar, "w") as z:
            z.writestr("openapi.json", '{"openapi": "3.0.2"}')
        cli.write_bytes(b"generator")
        self.keys = {"version": "2.2.3", "sha256": hashlib.sha256(jar.read_bytes()).hexdigest(),
                     "generator.version": "7.0.0", "generator.sha256": hashlib.sha256(cli.read_bytes()).hexdigest(),
                     "output": "src/generated"}
        self.ext = self.dir / "clients/demo-rest"
        (self.ext / "openapi").mkdir(parents=True)
        (self.ext / "openapi/config.yaml").write_text("generatorName: stub\n", encoding="utf-8")
        java = self.dir / "bin/java"
        java.parent.mkdir()
        java.write_text("#!/usr/bin/env bash\nset -eu\nwhile [ $# -gt 0 ]; do case \"$1\" in -i) in=$2 ;; -o) out=$2 ;; esac; shift; done\n"
                        "mkdir -p \"$out/src/generated\"\ncp \"$in\" \"$out/src/generated/api.txt\"\n", encoding="utf-8")
        java.chmod(0o755)

    def generate(self, *args, ext_path="clients/demo-rest", extra="", **keys):
        lines = [f"{k}={v}" for k, v in {**self.keys, **keys}.items() if v is not None]
        (self.ext / "openapi/spec.properties").write_text("\n".join(lines) + "\n" + extra, encoding="utf-8")
        env = {**os.environ, "PATH": f"{self.dir}/bin:{os.environ['PATH']}", "MAVEN_CENTRAL": f"file://{self.dir}/m2",
               "MAVEN_CENTRAL_MIRROR": f"file://{self.dir}/no-mirror",  # stays offline
               "REST_CLIENT_CACHE": str(self.dir / "cache")}
        return subprocess.run(["bash", str(self.dir / "tools/rest-client/generate.sh"), ext_path, *args], env=env,
                              capture_output=True, text=True, check=False)

    def assert_refused(self, message, *args, **kwargs):
        out = self.generate(*args, **kwargs)
        self.assertEqual(out.returncode, 1, out.stderr)
        self.assertIn(message, out.stderr)

    def test_generate_and_check(self):
        self.assert_refused("not up to date", "--check")  # nothing generated yet, and nothing written
        self.assertFalse((self.dir / self.GENERATED).exists())
        self.assertEqual(self.generate().returncode, 0)
        generated = self.dir / self.GENERATED / "api.txt"
        self.assertEqual(generated.read_text(encoding="utf-8"), '{"openapi": "3.0.2"}')
        self.assertEqual(self.generate("--check").returncode, 0)
        # left beside the sources by a local build
        (generated.parent / "__pycache__").mkdir()
        self.assertEqual(self.generate("--check").returncode, 0)
        generated.write_text("edited", encoding="utf-8")
        self.assert_refused("not up to date", "--check")
        self.assertEqual(generated.read_text(encoding="utf-8"), "edited")
        self.assertEqual(self.generate().returncode, 0)
        (generated.parent / "stale.txt").write_text("", encoding="utf-8")  # the generator no longer writes it
        self.assert_refused("stale.txt", "--check")
        self.assertEqual(self.generate().returncode, 0)
        self.assertFalse((generated.parent / "stale.txt").exists())

    def test_checksums(self):
        for key in ("sha256", "generator.sha256"):
            with self.subTest(key):
                self.assert_refused("expected 00", **{key: "00"})
                self.assertFalse((self.dir / self.GENERATED).exists())
        # a cached file is checked again
        self.assertEqual(self.generate().returncode, 0)
        cached = self.dir / "cache/openapi-generator-cli-7.0.0.jar"
        cached.write_bytes(b"tampered")
        self.assert_refused("has sha256")
        self.assertFalse(cached.exists())

    def test_output_stays_inside_the_extension(self):
        outside = self.dir / "outside"
        outside.mkdir()
        (outside / "keep").write_text("", encoding="utf-8")
        for output in ("../../outside", "/outside", "src/../../../outside", ".", "src/generated ../../outside"):
            with self.subTest(output):
                self.assert_refused("is not a relative path inside", output=output)
        (self.ext / "src").symlink_to(outside)
        self.assert_refused("is a symbolic link")
        self.assertTrue((outside / "keep").exists())

    def test_nothing_is_replaced_when_an_output_is_missing(self):
        self.assertEqual(self.generate().returncode, 0)
        marker = self.dir / self.GENERATED / "marker"
        marker.write_text("", encoding="utf-8")
        self.assert_refused("produced no 'docs'", output="src/generated docs")
        self.assertTrue(marker.exists())

    def test_wrong_properties_and_paths(self):
        for key in self.keys:
            with self.subTest(missing=key):
                self.assert_refused(f"'{key}' is missing", **{key: None})
        self.assert_refused("'output' is there more than once", extra="output=docs\n")
        self.assert_refused("is not a release", version="2.3.0-M1")
        self.assert_refused("is not a REST API client", ext_path="clients/js")

    def test_postprocess(self):
        script = self.ext / "openapi/postprocess.sh"
        script.write_text('echo patched > "$1/src/generated/api.txt"\n', encoding="utf-8")
        self.assertEqual(self.generate().returncode, 0)
        self.assertEqual((self.dir / self.GENERATED / "api.txt").read_text(encoding="utf-8"), "patched\n")
        script.write_text("false\ntrue\n", encoding="utf-8")  # a failure in the middle
        self.assert_refused("postprocess.sh failed")


class JreleaserConfigTest(unittest.TestCase):
    def test_client_tag(self):
        template = str(ROOT / ".github/jreleaser/jreleaser-client.yml")
        for name, tag in (("js", "external task client"), ("js-rest", "rest api client")):
            with self.subTest(name), tempfile.TemporaryDirectory() as tmp:
                # a repository of its own: clients/js-rest need not exist
                root = Path(tmp)
                shutil.copytree(ROOT / ".github/scripts", root / ".github/scripts", ignore=shutil.ignore_patterns("__pycache__"))
                manifest = root / "clients" / name / "extension.yml"
                manifest.parent.mkdir(parents=True)
                manifest.write_text(MANIFEST, encoding="utf-8")
                subprocess.run(["git", "init", "-q", tmp], check=True)
                subprocess.run(["bash", str(root / ".github/scripts/jreleaser-config.sh"), template, f"clients/{name}", str(root / "out.yml")],
                               cwd=tmp, check=True, capture_output=True)
                text = (root / "out.yml").read_text(encoding="utf-8")
                self.assertIn(f'- "{tag}"', text)
                self.assertIsNone(re.search(r"__[A-Z_]+__", text))


class BuildSelectionTest(unittest.TestCase):
    """changed-extensions.sh, compat-matrix.sh and check-structure.sh on commits in a throwaway clone
    of this repository with the work tree's scripts: which changes select a build, which minors a
    pull request builds, and which structure deviations fail on `release` (--since)."""

    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        subprocess.run(["git", "clone", "-q", "--no-hardlinks", str(ROOT), str(cls.dir)], check=True)
        # The clone carries the repository's real release tags, which grow with every release (connectors/s3/v0.2.0
        # once collided with a tag a test sets). The tests set the tags they need themselves, so none is kept.
        tags = cls.git("tag", "--list").split()
        if tags:
            cls.git("tag", "-d", *tags)
        shutil.copytree(ROOT / ".github" / "scripts", cls.dir / ".github" / "scripts", dirs_exist_ok=True,
                        ignore=shutil.ignore_patterns("__pycache__"))
        # The minor tests expect connectors/s3 to declare exactly 2.0, 2.1 and 2.2; pin that in the clone so that a
        # new minor added to the real manifest does not change what the tests see.
        manifest = cls.dir / "connectors/s3/extension.yml"
        text = manifest.read_text(encoding="utf-8")
        pinned = re.sub(r"(?m)^compatibility: \[[^\]]*\]$", "compatibility: [2.0, 2.1, 2.2]", text, count=1)
        if "compatibility: [2.0, 2.1, 2.2]" not in pinned:
            raise AssertionError("connectors/s3/extension.yml has no compatibility line to pin")
        manifest.write_text(pinned, encoding="utf-8")
        # Its version too: it moves with every release and differs between main and release.
        subprocess.run(["bash", ".github/scripts/set-version.sh", "connectors/s3", "0.3.0-SNAPSHOT"], cwd=cls.dir,
                       check=True, capture_output=True, text=True)
        for minor in ("2.0", "2.1", "2.2"):
            if not (cls.dir / f"compatibility/operaton-{minor}/pom.xml").is_file():
                raise AssertionError(f"compatibility/operaton-{minor}/pom.xml is missing; the minor tests need it")
        cls.git("add", "-A")
        cls.git("commit", "-q", "--allow-empty", "-m", "base")
        cls.base = cls.git("rev-parse", "HEAD").strip()

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.dir)

    @classmethod
    def git(cls, *args):
        return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", *args],
                              cwd=cls.dir, check=True, capture_output=True, text=True).stdout

    def test_the_clone_carries_no_release_tags(self):
        # every test starts from the same tag-free state, whatever the repository has released so far
        self.assertEqual(self.git("tag", "--list").split(), [])

    def tearDown(self):
        self.git("reset", "-q", "--hard", self.base)
        self.git("clean", "-q", "-fd")

    def change(self, edits):
        for rel, transform in edits.items():
            path = self.dir / rel
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(transform(path.read_text(encoding="utf-8") if path.exists() else ""), encoding="utf-8")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "change")

    def selected(self, base=None):
        out = subprocess.run(["bash", ".github/scripts/changed-extensions.sh", base or self.base, "HEAD"], cwd=self.dir,
                             check=True, capture_output=True, text=True).stdout
        return json.loads(out)

    def test_selection(self):
        append = lambda text: (lambda old: old + text)  # noqa: E731
        s3 = "connectors/s3/extension.yml"
        cases = [
            ("README and docs/", {"connectors/s3/README.md": append("x\n"),
                                  "connectors/s3/docs/diagram.png": append("x")}, []),
            ("metadata keys", {s3: lambda t: t.replace('title: "S3 Connector"', 'title: "S3"')}, []),
            ("release tooling", {".github/scripts/release-metadata.sh": append("# x\n"),
                                 ".github/scripts/ext.py": append("# x\n"),
                                 "tools/generate-catalog.py": append("# x\n")}, []),
            ("compatibility", {s3: lambda t: t.replace("compatibility: [2.0, 2.1, 2.2]", "compatibility: [2.1, 2.2]")},
             ["connectors/s3"]),
            ("buildSystem", {s3: lambda t: t.replace("buildSystem: maven", "buildSystem: npm")}, ["connectors/s3"]),
            ("a pom", {"connectors/s3/s3-connector/pom.xml": append("\n")}, ["connectors/s3"]),
            ("Markdown under src/", {"connectors/s3/s3-connector/src/main/resources/prompt.md": append("x")},
             ["connectors/s3"]),
            ("a client's packaged README", {"clients/python/README.md": append("x\n")}, ["clients/python"]),
            ("a client's docs", {"clients/python/docs/guide.md": append("x\n")}, []),
            ("origin.yml (upstream record, metadata only)",
             {"connectors/s3/origin.yml": append("reviewed: " + "a" * 40 + "\n")}, []),
            ("the extension's Maven Wrapper (a build input)",
             {"connectors/s3/mvnw": append("# x\n")}, ["connectors/s3"]),
            ("origin.yml next to a source change",
             {"connectors/s3/origin.yml": append("x: y\n"), "connectors/s3/s3-connector/pom.xml": append("\n")},
             ["connectors/s3"]),
            # the module line together with the new extension's manifest, as tools/new-extension.sh writes them: only
            # the new extension is built (a module line with no extension fails, see the aggregator test below)
            ("a module added to connectors/pom.xml (module list only, as tools/new-extension.sh does)",
             {"connectors/pom.xml": lambda t: t.replace("<module>s3</module>", "<module>s3</module>\n    <module>zz-test</module>"),
              "connectors/zz-test/extension.yml": lambda t: "id: zz-test\nkind: connector\nbuildSystem: maven\ncompatibility: [2.2]\n"},
             ["connectors/zz-test"]),
            ("a module added to plugins/pom.xml (module list only)",
             {"plugins/pom.xml": lambda t: t.replace("  </modules>", "    <module>zz-test</module>\n  </modules>"),
              "plugins/zz-test/extension.yml": lambda t: "id: zz-test\nkind: plugin\nbuildSystem: maven\ncompatibility: [2.2]\n"},
             ["plugins/zz-test"]),
            ("a module added to clients/pom.xml (module list only)",
             {"clients/pom.xml": lambda t: t.replace("  </modules>", "    <module>zz-test</module>\n  </modules>"),
              "clients/zz-test/extension.yml": lambda t: "id: zz-test\nkind: client-sdk\nbuildSystem: maven\ncompatibility: [2.2]\n"},
             ["clients/zz-test"]),
        ]
        for name, edits, expected in cases:
            with self.subTest(name):
                self.change(edits)
                self.assertEqual(self.selected(), expected)
                self.tearDown()
        # every extension of the clone, not a count of main's: this also runs on `release`
        every = sorted(str(m.parent.relative_to(self.dir)) for m in self.dir.glob("*/*/extension.yml"))
        self.assertTrue(every)
        for script in ("lib.sh", "compat-matrix.sh", "extension-matrix.sh", "changed-extensions.sh"):
            with self.subTest(script):
                self.change({f".github/scripts/{script}": append("# x\n")})
                self.assertEqual(sorted(self.selected()), every)
                self.tearDown()
        # a non-module edit to an aggregator POM (a property, a comment) still selects the whole kind,
        # even together with a module-list edit in the same diff
        for file, prefix in (("connectors/pom.xml", "connectors/"), ("plugins/pom.xml", "plugins/")):
            with self.subTest(file):
                self.change({file: lambda t: t.replace("<maven.deploy.skip>true</maven.deploy.skip>",
                                                       "<maven.deploy.skip>true</maven.deploy.skip>\n  <!-- x -->")
                             .replace("  </modules>", "    <module>zz-test</module>\n  </modules>")})
                self.assertEqual(sorted(self.selected()), [e for e in every if e.startswith(prefix)])
                self.tearDown()
        # a client built with Maven (clients/java-rest) goes with the Maven scripts, not the client scripts
        self.add_rest_clients()
        base = self.git("rev-parse", "HEAD").strip()
        every = sorted(str(m.parent.relative_to(self.dir)) for m in self.dir.glob("*/*/extension.yml"))
        maven = [e for e in every if ext.parse_manifest(self.dir / e / "extension.yml")["buildSystem"] == "maven"]
        other = [e for e in every if e not in maven]
        self.assertIn("clients/java-rest", maven)
        self.assertIn("clients/python-rest", other)
        for file, expected in ((".github/scripts/client-build.sh", other), (".github/scripts/operaton-engine.sh", other),
                               (".github/scripts/mvn-retry.sh", maven),
                               ("clients/pom.xml", [e for e in maven if e.startswith("clients/")]),
                               ("tools/rest-client/generate.sh", [e for e in other if e.endswith("-rest")])):
            with self.subTest(file):
                self.change({file: append("# x\n")})
                self.assertEqual(sorted(self.selected(base)), expected)
                self.git("reset", "-q", "--hard", base)

    def test_aggregator_module_lines_select_only_those_extensions(self):
        # registering or unregistering an extension changes only <module> lines of its kind's aggregator: that
        # selects the extension alone (a deleted one: nothing), never every extension of the kind; any other change
        # to an aggregator still selects every extension it builds
        end = "    <!-- extensions:end -->\n"
        for aggregator, kind in (("plugins/pom.xml", "plugin"), ("connectors/pom.xml", "connector"),
                                 ("clients/pom.xml", "client-sdk")):
            kinds = aggregator.split("/")[0]
            text = (self.dir / aggregator).read_text(encoding="utf-8")
            self.assertEqual(text.count(end), 1, aggregator)
            registered = re.findall(r"(?m)^\s*<module>([^<]+)</module>\s*$", text)
            self.assertTrue(registered, aggregator)
            every = sorted(str(m.parent.relative_to(self.dir)) for m in self.dir.glob(f"{kinds}/*/extension.yml"))
            if kinds == "clients":  # only the clients built with Maven are in clients/pom.xml
                every = [e for e in every if ext.parse_manifest(self.dir / e / "extension.yml")["buildSystem"] == "maven"]
            new_manifest = f"id: demo-new\nkind: {kind}\nbuildSystem: maven\ncompatibility: [2.2]\n"
            gone = registered[0]
            cases = [
                ("register", {aggregator: lambda t: t.replace(end, "    <module>demo-new</module>\n" + end),
                              f"{kinds}/demo-new/extension.yml": lambda t: new_manifest}, [f"{kinds}/demo-new"]),
                ("unregister and delete", {aggregator: lambda t: t.replace(f"    <module>{gone}</module>\n", "")},
                 []),
                ("a blank line", {aggregator: lambda t: t.replace(end, "\n" + end)}, []),
                ("a module line and a comment", {aggregator: lambda t: t.replace(
                    end, "    <!-- x -->\n    <module>demo-new</module>\n" + end),
                    f"{kinds}/demo-new/extension.yml": lambda t: new_manifest}, sorted(every + [f"{kinds}/demo-new"])),
                ("a module outside the kind folder", {aggregator: lambda t: t.replace(
                    end, "    <module>../demo-new</module>\n" + end)}, every),
                ("anything else", {aggregator: lambda t: t + "\n<!-- x -->\n"}, every),
                ("a commented-out module", {aggregator: lambda t: t.replace(
                    end, "    <!-- <module>demo-new</module> -->\n" + end)}, every),
                # a content line that looks like a diff header (---, +++) is a change like any other
                ("a module line next to a header-like line", {aggregator: lambda t: t.replace(
                    end, "    <module>demo-new</module>\n-- x\n" + end),
                    f"{kinds}/demo-new/extension.yml": lambda t: new_manifest}, sorted(every + [f"{kinds}/demo-new"])),
            ]
            with self.subTest(aggregator=aggregator, case="a module of no extension fails the selection"):
                try:
                    self.change({aggregator: lambda t: t.replace(end, "    <module>demo-missing</module>\n" + end)})
                    with self.assertRaises(subprocess.CalledProcessError) as raised:
                        self.selected()
                    self.assertIn("demo-missing/extension.yml does not exist", raised.exception.stderr)
                finally:
                    self.tearDown()
            for name, edits, expected in cases:
                with self.subTest(aggregator=aggregator, case=name):
                    try:
                        if name == "unregister and delete":
                            shutil.rmtree(self.dir / kinds / gone)
                        self.change(edits)
                        self.assertEqual(sorted(self.selected()), expected)
                    finally:  # a failing case must not leave its commit for the next one
                        self.tearDown()

    def test_bridge_generator_selects_the_bridge_plugins(self):
        # tools/bridge-generator/ generates code of every plugins/*-bridge: a code change selects them all
        # (and nothing else), a Markdown-only change selects nothing
        for name in ("demo-bridge", "other-bridge"):
            manifest = self.dir / "plugins" / name / "extension.yml"
            manifest.parent.mkdir(parents=True)
            manifest.write_text(f"id: {name}\nkind: plugin\nbuildSystem: maven\ncompatibility: [2.2]\n", encoding="utf-8")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "bridge plugins")
        base = self.git("rev-parse", "HEAD").strip()
        # every plugins/*-bridge of the clone (the repository's own bridges and the two added above), not a list of
        # main's: a bridge added to the repository must not break this test
        bridges = sorted(str(m.parent.relative_to(self.dir)) for m in self.dir.glob("plugins/*-bridge/extension.yml"))
        self.assertIn("plugins/demo-bridge", bridges)
        self.assertIn("plugins/other-bridge", bridges)
        cases = [
            ("a source file", {"tools/bridge-generator/src/main/java/Generator.java": lambda t: t + "// x\n"}, bridges),
            ("a POM", {"tools/bridge-generator/pom.xml": lambda t: t + "\n"}, bridges),
            ("Markdown only", {"tools/bridge-generator/scan/README.md": lambda t: t + "x\n",
                               "tools/bridge-generator/docs/design.md": lambda t: t + "x\n"}, []),
            ("Markdown under src/ (a build input)",
             {"tools/bridge-generator/src/main/resources/template.md": lambda t: t + "x\n"}, bridges),
            ("Markdown and code", {"tools/bridge-generator/README.md": lambda t: t + "x\n",
                                   "tools/bridge-generator/Generator.java": lambda t: t + "// x\n"}, bridges),
        ]
        for name, edits, expected in cases:
            with self.subTest(name):
                self.change(edits)
                self.assertEqual(sorted(self.selected(base)), expected)
                self.git("reset", "-q", "--hard", base)

    def test_root_pom_tool_module_lines_select_nothing(self):
        # registering a tool (tools/<name>) in the root reactor selects nothing by itself: the tool's own path rules
        # decide what it builds; any other change to the root POM still selects every extension
        every = sorted(str(m.parent.relative_to(self.dir)) for m in self.dir.glob("*/*/extension.yml"))
        modules_end = "  </modules>\n"
        self.assertEqual((self.dir / "pom.xml").read_text(encoding="utf-8").count(modules_end), 1)
        with self.subTest("a tool module to nowhere fails the selection"):
            try:
                self.change({"pom.xml": lambda t: t.replace(modules_end, "    <module>tools/demo-tool</module>\n" + modules_end)})
                with self.assertRaises(subprocess.CalledProcessError) as raised:
                    self.selected()
                self.assertIn("tools/demo-tool/pom.xml does not exist", raised.exception.stderr)
            finally:
                self.tearDown()
        self.change({"tools/demo-tool/pom.xml": lambda t: "<project/>\n"})
        base = self.git("rev-parse", "HEAD").strip()
        cases = [
            ("a tool module", lambda t: t.replace(modules_end, "    <module>tools/demo-tool</module>\n" + modules_end), []),
            ("a tool module and a comment", lambda t: t.replace(
                modules_end, "    <!-- x -->\n    <module>tools/demo-tool</module>\n" + modules_end), every),
            ("an extension kind module", lambda t: t.replace(modules_end, "    <module>demo</module>\n" + modules_end),
             every),
            ("a module outside tools/", lambda t: t.replace(
                modules_end, "    <module>tools/../parent</module>\n" + modules_end), every),
        ]
        for name, edit, expected in cases:
            with self.subTest(name):
                try:
                    self.change({"pom.xml": edit})
                    self.assertEqual(sorted(self.selected(base)), expected)
                finally:
                    self.git("reset", "-q", "--hard", base)
        # removing the tool again selects nothing either
        self.change({"pom.xml": lambda t: t.replace(modules_end, "    <module>tools/demo-tool</module>\n" + modules_end)})
        registered = self.git("rev-parse", "HEAD").strip()
        self.change({"pom.xml": lambda t: t.replace("    <module>tools/demo-tool</module>\n", "")})
        self.assertEqual(self.selected(registered), [])

    def add_rest_clients(self):
        """Commits a Java and a Python REST API client (manifests only) where the repository has none."""
        for name, build in (("java-rest", "maven"), ("python-rest", "python")):
            manifest = self.dir / "clients" / name / "extension.yml"
            if not manifest.is_file():
                manifest.parent.mkdir(parents=True)
                manifest.write_text(f"id: {name}\nkind: client-sdk\nbuildSystem: {build}\ncompatibility: [2.2]\n",
                                    encoding="utf-8")
        self.git("add", "-A")
        self.git("commit", "-q", "--allow-empty", "-m", "REST API clients")

    def test_scaffolded_rest_clients(self):
        # tools/new-extension.sh accepts the REST API clients; the Java one is a Maven extension
        for name in ("java-rest", "python-rest"):
            shutil.rmtree(self.dir / "clients" / name, ignore_errors=True)
            pom = self.dir / "clients/pom.xml"
            pom.write_text(pom.read_text(encoding="utf-8").replace(f"    <module>{name}</module>\n", ""), encoding="utf-8")
            subprocess.run(["bash", "tools/new-extension.sh", "client", name], cwd=self.dir, check=True, capture_output=True)
        java = ext.parse_manifest(self.dir / "clients/java-rest/extension.yml")
        self.assertEqual((java["kind"], java["buildSystem"]), ("client-sdk", "maven"))
        self.assertEqual({c["groupId"] for c in java["coordinates"]}, {"io.github.kthoms.operaton.client.java-rest"})
        self.assertTrue((self.dir / "clients/java-rest/java-rest-client/pom.xml").is_file())
        self.assertEqual((self.dir / "clients/pom.xml").read_text(encoding="utf-8").count("<module>java-rest</module>"), 1)
        self.assertNotIn("python-rest", (self.dir / "clients/pom.xml").read_text(encoding="utf-8"))
        out = self.structure(ext="clients/java-rest").stdout
        # only the placeholders of the template and the generator's configuration are left to fill in
        self.assertEqual([line.split(" is missing")[0].strip() for line in out.splitlines() if "✗" in line and "TODO" not in line],
                         ["✗ openapi/config.yaml"])
        self.assertIn("✓ package io/github/kthoms/operaton/client/javarest", out)
        out = self.structure(ext="clients/python-rest").stdout
        self.assertIn("✗ openapi/spec.properties is missing", out)
        self.assertNotIn("the folder must be named after the language", out)
        # no text of the external task client template is left
        for file in ("extension.yml", "README.md"):
            self.assertNotIn("external task", (self.dir / "clients/python-rest" / file).read_text(encoding="utf-8"))

    def test_structure_of_rest_clients(self):
        self.add_rest_clients()
        for name, build, wrong in (("java-rest", "maven", "npm"), ("js-rest", "npm", "python"), ("python-rest", "python", "npm"),
                                   ("rust-rest", "cargo", "npm"), ("dotnet-rest", "dotnet", "npm")):
            folder = self.dir / "clients" / name
            shutil.rmtree(folder, ignore_errors=True)
            (folder / "openapi").mkdir(parents=True)
            (folder / "openapi/config.yaml").write_text("", encoding="utf-8")
            manifest = f"id: {name}\nkind: client-sdk\nbuildSystem: %s\ncompatibility: [1.0, 2.2]\n"
            with self.subTest(name):
                (folder / "extension.yml").write_text(manifest % build, encoding="utf-8")
                out = self.structure(ext=f"clients/{name}").stdout
                self.assertIn("✓ openapi/config.yaml", out)
                self.assertIn("✓ compatibility 1.0", out)
                self.assertNotIn("expected '", out)
                # java-rest pins the document in its POM
                self.assertEqual("openapi/spec.properties is missing" in out, name != "java-rest")
                (folder / "extension.yml").write_text(manifest % wrong, encoding="utf-8")
                self.assertIn(f"expected '{build}'", self.structure(ext=f"clients/{name}").stdout)

    def test_rest_client_minors_below_2_0(self):
        self.add_rest_clients()
        manifest = self.dir / "clients/python-rest/extension.yml"
        text = re.sub(r"(?m)^compatibility: .*$", "compatibility: [1.0, 1.1, 2.2]", manifest.read_text(encoding="utf-8"))
        manifest.write_text(text, encoding="utf-8")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "minors")
        out = subprocess.run(["bash", ".github/scripts/compat-matrix.sh", '["clients/python-rest"]'], cwd=self.dir,
                             check=True, capture_output=True, text=True).stdout
        self.assertEqual([(e["minor"], e["operaton_version"].rsplit(".", 1)[0]) for e in json.loads(out)],
                         [("1.0", "1.0"), ("1.1", "1.1"), ("2.2", "2.2")])

    def needs_release(self):
        out = subprocess.run(["bash", ".github/scripts/release-info.sh", "needs-release", "connectors/s3", "HEAD"],
                             cwd=self.dir, check=True, capture_output=True, text=True).stdout
        return out.strip()

    def plan(self, ext, branch):
        out = subprocess.run(["bash", ".github/scripts/release-info.sh", "plan", ext, branch], cwd=self.dir,
                             capture_output=True, text=True)
        return out

    def plan_kv(self, ext, branch):
        out = self.plan(ext, branch)
        self.assertEqual(out.returncode, 0, out.stderr)
        kv = dict(line.split("=", 1) for line in out.stdout.splitlines())
        return kv

    def test_plan_minor_sets_next_version_to_the_next_minor(self):
        # release-info.sh plan main: next_version is the field's current name (renamed from
        # next_develop_version when develop was removed); consumed by prepare-main.sh
        kv = self.plan_kv("connectors/s3", "main")
        self.assertEqual(kv["mode"], "minor")
        self.assertEqual(kv["version"], "0.3.0")
        self.assertEqual(kv["next_branch_version"], "0.3.1-SNAPSHOT")
        self.assertEqual(kv["next_version"], "0.4.0-SNAPSHOT")
        self.assertNotIn("next_develop_version", kv)

    def test_plan_patch_leaves_next_version_empty(self):
        # mode=patch has no next minor to plan: next_version stays empty, next_branch_version is
        # still the next patch (release-extension.yml reads next_branch_version for its tag loop)
        tag = "connectors/s3/v0.3.0"
        self.git("tag", tag, self.base)
        try:
            self.change({"connectors/s3/pom.xml":
                         lambda t: t.replace("<version>0.3.0-SNAPSHOT</version>", "<version>0.3.1-SNAPSHOT</version>",
                                              1)})
            kv = self.plan_kv("connectors/s3", "release")
            self.assertEqual(kv["mode"], "patch")
            self.assertEqual(kv["version"], "0.3.1")
            self.assertEqual(kv["previous_tag"], tag)
            self.assertEqual(kv["next_branch_version"], "0.3.2-SNAPSHOT")
            self.assertEqual(kv["next_version"], "")
        finally:
            self.git("tag", "-d", tag)

    def targets(self, event, ref, extensions, patch_all, remote="origin", kinds="all"):
        return subprocess.run(["bash", ".github/scripts/release-targets.sh", event, ref, extensions, patch_all,
                               remote, kinds], cwd=self.dir, capture_output=True, text=True)

    def test_schedule_requires_patch_release_all_true(self):
        out = self.targets("schedule", "refs/heads/main", "", "false")
        self.assertNotEqual(out.returncode, 0)
        self.assertIn("a schedule run must be called with patch-release-all=true, got 'false'", out.stderr)

    def test_schedule_requires_branch_main(self):
        out = self.targets("schedule", "refs/heads/release", "", "true")
        self.assertNotEqual(out.returncode, 0)
        self.assertIn("a schedule run must be on main, got 'release'", out.stderr)

    def test_schedule_requires_empty_extensions(self):
        out = self.targets("schedule", "refs/heads/main", "connectors/s3", "true")
        self.assertNotEqual(out.returncode, 0)
        self.assertIn("a schedule run releases every patch candidate", out.stderr)

    def test_schedule_runs_a_real_patch_release_all(self):
        # the schedule event is always a real Patch Release All on main, never a dispatch of a
        # second run: release-targets.sh is what release.yml's schedule path depends on
        out = self.targets("schedule", "refs/heads/main", "", "true")
        self.assertEqual(out.returncode, 0, out.stderr)
        kv = dict(line.split("=", 1) for line in out.stdout.splitlines())
        self.assertEqual(kv["mode"], "patch-all")
        self.assertEqual(kv["plans"], "[]")
        json.loads(kv["targets"])  # a JSON array, whatever patch candidates the real repo currently has

    def test_a_moved_ref_of_an_own_link_is_not_a_release_change(self):
        manifest = "connectors/s3/extension.yml"
        own = "github.com/kthoms/operaton-extensions/blob/"
        self.assertIn(own + "HEAD/", (self.dir / manifest).read_text(encoding="utf-8"))
        tag = "connectors/s3/v0.2.0"
        self.git("tag", tag, self.base)
        try:
            self.change({manifest: lambda t: t.replace(own + "HEAD/", own + "develop/")})
            self.assertEqual(self.needs_release(), "false")
            self.change({manifest: lambda t: t.replace(own + "develop/", "github.com/other/project/blob/HEAD/")})
            self.assertEqual(self.needs_release(), "true")
        finally:
            self.git("tag", "-d", tag)

    def test_origin_yml_alone_is_not_a_release_change(self):
        # the last x.y.0 tag of the extension is the base commit; origin.yml is the record of the upstream
        tag = "connectors/s3/v0.2.0"
        self.git("tag", tag, self.base)
        try:
            self.assertEqual(self.needs_release(), "false")
            self.change({"connectors/s3/origin.yml": lambda t: t + "reviewed: " + "a" * 40 + "\n"})
            self.assertEqual(self.needs_release(), "false")
            self.change({"connectors/s3/s3-connector/pom.xml": lambda t: t + "\n"})
            self.assertEqual(self.needs_release(), "true")
        finally:
            self.git("tag", "-d", tag)

    def test_the_maven_wrapper_alone_is_not_a_release_change(self):
        # the extension's wrapper is a copy of the root one: updating it releases nothing
        tag = "connectors/s3/v0.2.0"
        self.git("tag", tag, self.base)
        try:
            self.assertEqual(self.needs_release(), "false")
            for wrapper in ("mvnw", "mvnw.cmd", ".mvn/wrapper/maven-wrapper.properties"):
                with self.subTest(wrapper):
                    self.change({f"connectors/s3/{wrapper}": lambda t: t + "# wrapper update\n"})
                    self.assertEqual(self.needs_release(), "false")
            self.change({"connectors/s3/s3-connector/pom.xml": lambda t: t + "\n"})
            self.assertEqual(self.needs_release(), "true")
        finally:
            self.git("tag", "-d", tag)

    def test_schema_only_manifest_keys_alone_are_not_a_release_change(self):
        # the migration of a manifest to a new schema ('requires' out, 'technologies' in, ext.py
        # SCHEMA_ONLY_KEYS) on `release` must not make every released extension a patch candidate
        tag = "connectors/s3/v0.2.0"
        s3 = "connectors/s3/extension.yml"
        technologies = re.compile(r"(?m)^technologies:\n(?:[ \t]+.*\n)+")
        self.git("tag", tag, self.base)
        try:
            self.assertEqual(self.needs_release(), "false")
            for name, edit in (
                ("the old schema", lambda t: technologies.sub('requires: "Operaton 2.0, 2.1, 2.2"\n', t, count=1)),
                # whatever version the manifest carries now (Dependabot bumps it): append ".1"
                ("a technology version", lambda t: re.sub(r'(?m)^(  - \{ name: "AWS SDK for Java", version: "[^"]+)"',
                                                          r'\1.1"', t, count=1)),
                ("no technologies", lambda t: technologies.sub("", t, count=1)),
            ):
                with self.subTest(name):
                    self.change({s3: edit})
                    self.assertNotEqual(self.git("diff", "--name-only", tag, "HEAD").split(), [])
                    self.assertEqual(self.needs_release(), "false")
                    self.tearDown()
            # every other manifest key still is a release change, also next to a schema-only one
            for name, edit in (
                ("a title", lambda t: t.replace('title: "S3 Connector"', 'title: "S3"')),
                ("a title and requires", lambda t: technologies.sub('requires: "x"\n', t.replace(
                    'title: "S3 Connector"', 'title: "S3"'), count=1)),
                ("a key after technologies", lambda t: t.replace("tags:", "tags2:", 1)),
            ):
                with self.subTest(name):
                    self.change({s3: edit})
                    self.assertEqual(self.needs_release(), "true")
                    self.tearDown()
        finally:
            self.git("tag", "-d", tag)

    def test_changelog_leaves_out_maven_wrapper_only_commits(self):
        self.change({"connectors/s3/mvnw": lambda t: t + "# wrapper update\n",
                     "connectors/s3/.mvn/wrapper/maven-wrapper.properties": lambda t: t + "# x\n"})
        self.git("commit", "-q", "--amend", "-m", "build: update the Maven Wrapper")
        self.change({"connectors/s3/s3-connector/pom.xml": lambda t: t + "\n"})
        self.git("commit", "-q", "--amend", "-m", "fix: a source change")
        notes = self.dir / "notes.md"
        subprocess.run(["bash", ".github/scripts/changelog.sh", "connectors/s3", self.base, "0.2.0", str(notes)],
                       cwd=self.dir, check=True, capture_output=True, text=True)
        text = notes.read_text(encoding="utf-8")
        self.assertIn("a source change", text)
        self.assertNotIn("update the Maven Wrapper", text)

    def test_changelog_leaves_out_origin_yml_only_commits(self):
        self.change({"connectors/s3/origin.yml": lambda t: "reviewed: " + "a" * 40 + "\n"})
        self.git("commit", "-q", "--amend", "-m", "chore: record upstream review")
        self.change({"connectors/s3/s3-connector/pom.xml": lambda t: t + "\n"})
        self.git("commit", "-q", "--amend", "-m", "fix: a source change")
        notes = self.dir / "notes.md"
        subprocess.run(["bash", ".github/scripts/changelog.sh", "connectors/s3", self.base, "0.2.0", str(notes)],
                       cwd=self.dir, check=True, capture_output=True, text=True)
        text = notes.read_text(encoding="utf-8")
        self.assertIn("a source change", text)
        self.assertNotIn("record upstream review", text)

    def test_a_rename_out_of_src_selects_a_build(self):
        src = "connectors/s3/s3-connector/src/main/resources/prompt.md"
        self.change({src: lambda t: "a resource\n"})
        base = self.git("rev-parse", "HEAD").strip()
        (self.dir / "connectors/s3/docs").mkdir(exist_ok=True)
        self.git("mv", src, "connectors/s3/docs/prompt.md")
        self.git("commit", "-q", "-m", "move")
        out = subprocess.run(["bash", ".github/scripts/changed-extensions.sh", base, "HEAD"], cwd=self.dir,
                             check=True, capture_output=True, text=True).stdout
        self.assertEqual(json.loads(out), ["connectors/s3"])

    def test_the_cap_on_wide_selections(self):
        """--cap 10 3 (build.yml): more than 10 selected extensions build 3 of them, spread over the list."""
        def run(*args, base=None, check=True):
            return subprocess.run(["bash", ".github/scripts/changed-extensions.sh", *args, base or self.base, "HEAD"],
                                  cwd=self.dir, check=check, capture_output=True, text=True)
        every = sorted(str(m.parent.relative_to(self.dir)) for m in self.dir.glob("*/*/extension.yml"))
        self.assertGreater(len(every), 10, "the clone must hold more than 10 extensions for this test")
        # a narrow change is untouched by the cap: one extension, and exactly 10
        self.change({"connectors/s3/s3-connector/src/main/java/X.java": lambda t: "class X {}\n"})
        self.assertEqual(json.loads(run("--cap", "10", "3").stdout), ["connectors/s3"])
        ten = every[:10]
        self.git("reset", "-q", "--hard", self.base)
        self.change({f"{e}/src-x/Y.java": (lambda t: "class Y {}\n") for e in ten})
        self.assertEqual(json.loads(run("--cap", "10", "3").stdout), json.loads(run().stdout))
        # eleven, and a shared build input (all): 3 of them, distinct, sorted, a subset, the rest named in a warning
        for name, edits in (("eleven", {f"{e}/src-x/Y.java": (lambda t: "class Y {}\n") for e in every[:11]}),
                            ("parent", {"parent/pom.xml": lambda t: t + "\n<x/>\n"}),
                            ("parent again", {"parent/pom.xml": lambda t: t + "\n<y/>\n"})):
            with self.subTest(name):
                self.git("reset", "-q", "--hard", self.base)
                self.change(edits)
                uncapped = json.loads(run().stdout)
                self.assertGreater(len(uncapped), 10)
                out = run("--cap", "10", "3")
                capped = json.loads(out.stdout)
                self.assertEqual(len(capped), 3)
                self.assertEqual(capped, sorted(set(capped)))
                self.assertTrue(set(capped) <= set(uncapped))
                self.assertIn(f"{len(uncapped)} extensions selected", out.stderr)
                for left_out in sorted(set(uncapped) - set(capped)):
                    self.assertIn(left_out, out.stderr)
                # the same head picks the same ones
                self.assertEqual(json.loads(run("--cap", "10", "3").stdout), capped)
                # spread evenly from an offset taken from the head commit: successive wide changes rotate
                n = len(uncapped)
                offset = int(self.git("rev-parse", "HEAD").strip()[:7], 16) % n
                self.assertEqual(capped, sorted(uncapped[(offset + i * n // 3) % n] for i in range(3)))
        # with the skip marker honoured nothing is selected, so nothing is sampled
        self.git("reset", "-q", "--hard", self.base)
        self.change({"parent/pom.xml": lambda t: t.replace("?>\n", "?>\n<!-- Copyright x -->\n", 1)})
        self.assertEqual(json.loads(run("--skip-build-marker", "--cap", "10", "3").stdout), [])
        # bad arguments fail loudly
        for args in (["--cap", "10"], ["--cap", "x", "3"], ["--cap", "10", "0"], ["--cap", "10", "03"], ["--cap", "010", "3"], ["--cap", "3", "5"], ["--bogus"]):
            with self.subTest(args=args):
                bad = run(*args, check=False)
                self.assertNotEqual(bad.returncode, 0)
                self.assertEqual(bad.stdout, "")

    def test_the_skip_build_marker(self):
        """--skip-build-marker ([skip-build] in build.yml): no build only for leading comment blocks."""
        def run(*args):
            return subprocess.run(["bash", ".github/scripts/changed-extensions.sh", *args, self.base, "HEAD"],
                                  cwd=self.dir, check=True, capture_output=True, text=True)
        every = sorted(str(m.parent.relative_to(self.dir)) for m in self.dir.glob("*/*/extension.yml"))
        pom = "connectors/s3/s3-connector/pom.xml"
        def header(text):  # a comment after the XML declaration (first, when there is none)
            return text.replace("?>\n", "?>\n<!-- Copyright x -->\n", 1) if "?>\n" in text else "<!-- Copyright x -->\n" + text
        cases = [
            # name, edits, selection without the marker, selection with it
            ("a header in a pom", {pom: header}, ["connectors/s3"], []),
            ("a header in the parent POM (selects all)", {"parent/pom.xml": header}, every, []),
            ("a header next to a code change", {pom: header,
                                                "connectors/s3/s3-connector/src/main/java/X.java": lambda t: "class X {}\n"},
             ["connectors/s3"], ["connectors/s3"]),
            ("a header next to a shared code change", {pom: header, "parent/pom.xml": lambda t: t + "\n<x/>\n"},
             every, every),
            # a module-only aggregator edit that selects an existing extension is a build input the marker must see
            ("a header next to a re-registered module", {pom: header, "connectors/pom.xml": lambda t: t.replace(
                "    <module>s3</module>\n", "").replace("    <!-- extensions:end -->", "    <module>s3</module>\n    <!-- extensions:end -->")},
             ["connectors/s3"], ["connectors/s3"]),
        ]
        for name, edits, without, with_marker in cases:
            with self.subTest(name):
                self.change(edits)
                self.assertEqual(sorted(json.loads(run().stdout)), sorted(without))
                out = run("--skip-build-marker")
                self.assertEqual(sorted(json.loads(out.stdout)), sorted(with_marker), out.stderr)
                if with_marker:
                    self.assertIn("[skip-build] ignored", out.stderr)
                else:
                    self.assertIn("[skip-build] honoured", out.stderr)
                self.tearDown()

    def test_unknown_base_builds_every_minor(self):
        self.assertEqual(self.compat("--newest-only", "--since", "0" * 40), ["2.0", "2.1", "2.2"])

    def compat(self, *args):
        out = subprocess.run(["bash", ".github/scripts/compat-matrix.sh", *args, '["connectors/s3"]'], cwd=self.dir,
                             check=True, capture_output=True, text=True).stdout
        return [entry["minor"] for entry in json.loads(out)]

    def test_pull_requests_build_the_newest_and_the_added_minors(self):
        self.assertEqual(self.compat(), ["2.0", "2.1", "2.2"])
        self.assertEqual(self.compat("--newest-only", "--since", "HEAD"), ["2.2"])
        s3 = "connectors/s3/extension.yml"
        self.change({s3: lambda t: t.replace("compatibility: [2.0, 2.1, 2.2]", "compatibility: [2.1, 2.2]")
                                    .replace('"Operaton 2.0, 2.1, 2.2"', '"Operaton 2.1, 2.2"')})
        narrowed = self.git("rev-parse", "HEAD").strip()
        self.change({s3: lambda t: t.replace("compatibility: [2.1, 2.2]", "compatibility: [2.0, 2.1, 2.2]")
                                    .replace('"Operaton 2.1, 2.2"', '"Operaton 2.0, 2.1, 2.2"')})
        self.assertEqual(self.compat("--newest-only", "--since", narrowed), ["2.0", "2.2"])
        pinned = self.git("rev-parse", "HEAD").strip()
        self.change({"compatibility/operaton-2.1/pom.xml": lambda t: t + "\n<!-- pin moved -->\n"})
        self.assertEqual(self.compat("--newest-only", "--since", pinned), ["2.1", "2.2"])

    # check-structure.sh --since <base>: on `release`, the extension folders stay at their released
    # states, older than rules added later; only a deviation the change introduces fails there.
    WRAPPER = ("mvnw", "mvnw.cmd", ".mvn/wrapper/maven-wrapper.properties")

    def structure(self, *args, ext="connectors/s3"):
        env = {k: v for k, v in os.environ.items() if k != "GITHUB_ACTIONS"}
        return subprocess.run(["bash", ".github/scripts/check-structure.sh", *args, ext], cwd=self.dir,
                              capture_output=True, text=True, env=env)

    def set_wrapper(self, ext, present):
        """Commits <ext> with (a copy of the root) or without its Maven Wrapper; returns the commit."""
        for f in self.WRAPPER:
            target = self.dir / ext / f
            if present:
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(self.dir / f, target)
            elif target.exists():
                target.unlink()
        self.git("add", "-A")
        self.git("commit", "-q", "--allow-empty", "-m", "wrapper" if present else "no wrapper")
        return self.git("rev-parse", "HEAD").strip()

    def test_structure_without_since_fails_every_deviation(self):
        clean = self.set_wrapper("connectors/s3", True)
        self.assertEqual(self.structure().returncode, 0, self.structure().stdout)
        self.assertEqual(self.structure("--since", clean).returncode, 0)
        self.set_wrapper("connectors/s3", False)
        out = self.structure()
        self.assertEqual(out.returncode, 1)
        for f in self.WRAPPER:
            self.assertIn(f"✗ {f} is missing", out.stdout)

    def test_structure_since_tolerates_only_deviations_the_base_had(self):
        released = self.set_wrapper("connectors/s3", False)  # a released state from before the rule
        self.change({"connectors/s3/s3-connector/pom.xml": lambda t: t + "\n"})  # a Dependabot-like change
        out = self.structure("--since", released)
        self.assertEqual(out.returncode, 0, out.stdout + out.stderr)
        for f in self.WRAPPER:
            self.assertIn(f"! {f} is missing", out.stdout)
        self.assertIn("except 3 deviation(s) it already had", out.stdout)
        # a deviation the change introduces still fails, next to the tolerated ones
        self.change({"connectors/s3/README.md": lambda t: t.replace("## Example", "## Examples")})
        out = self.structure("--since", released)
        self.assertEqual(out.returncode, 1)
        self.assertIn("✗ README.md: heading '## Example' is missing", out.stdout)
        self.assertIn("! mvnw is missing", out.stdout)
        # adding the wrapper on top of a released state without one is fine
        self.git("reset", "-q", "--hard", released)
        self.set_wrapper("connectors/s3", True)
        self.assertEqual(self.structure("--since", released).returncode, 0)

    def test_structure_since_fails_what_the_change_breaks(self):
        released = self.set_wrapper("connectors/s3", True)  # released with its wrapper
        self.git("rm", "-q", "connectors/s3/mvnw")
        self.git("commit", "-q", "-m", "drop mvnw")
        out = self.structure("--since", released)
        self.assertEqual(out.returncode, 1)
        self.assertIn("✗ mvnw is missing", out.stdout)
        # a copy that no longer matches the root wrapper is a new deviation too
        self.git("reset", "-q", "--hard", released)
        self.change({"connectors/s3/mvnw.cmd": lambda t: t + "rem x\n"})
        out = self.structure("--since", released)
        self.assertEqual(out.returncode, 1)
        self.assertIn("✗ mvnw.cmd differs", out.stdout)

    def test_structure_since_without_a_baseline_fails_every_deviation(self):
        no_wrapper = self.set_wrapper("connectors/s3", False)
        # unknown base and all-zero base (a new branch): no baseline
        for base in ("f" * 40, "0" * 40):
            with self.subTest(base):
                out = self.structure("--since", base)
                self.assertEqual(out.returncode, 1)
                self.assertIn("✗ mvnw is missing", out.stdout)
                self.assertIn("is not available", out.stderr)
        # an extension the change adds has no state at the base
        shutil.copytree(self.dir / "connectors/s3", self.dir / "connectors/s3copy")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "copy")
        out = self.structure("--since", no_wrapper, ext="connectors/s3copy")
        self.assertEqual(out.returncode, 1)
        self.assertIn("✗ mvnw is missing", out.stdout)

    def test_structure_since_empty_base_fails_every_deviation(self):
        self.set_wrapper("connectors/s3", False)
        out = self.structure("--since", "")
        self.assertEqual(out.returncode, 1)
        self.assertIn("✗ mvnw is missing", out.stdout)
        self.assertNotIn("! mvnw", out.stdout)

    def crashing_python(self, where):
        """An env whose python3 crashes on `ext.py manifest-check` ('always', or 'elsewhere': only
        outside the clone, i.e. in the baseline tree of --since) and runs the real one otherwise."""
        bin_dir = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, bin_dir)
        fake = bin_dir / "python3"
        fake.write_text(f"""#!/bin/sh
case "$*" in
  *manifest-check*)
    if [ "{where}" = always ] || [ "$(pwd -P)" != "{self.dir.resolve()}" ]; then
      echo "Traceback (most recent call last): simulated crash" >&2
      exit 1
    fi ;;
esac
exec "{sys.executable}" "$@"
""")
        fake.chmod(0o755)
        env = {k: v for k, v in os.environ.items() if k != "GITHUB_ACTIONS"}
        env["PATH"] = f"{bin_dir}{os.pathsep}{env['PATH']}"
        return env

    def test_structure_manifest_check_crash_fails_loudly(self):
        self.set_wrapper("connectors/s3", True)
        out = subprocess.run(["bash", ".github/scripts/check-structure.sh", "connectors/s3"], cwd=self.dir,
                             capture_output=True, text=True, env=self.crashing_python("always"))
        self.assertEqual(out.returncode, 1)
        self.assertIn("manifest-check failed (status 1) without reporting a manifest error", out.stderr)
        self.assertNotIn("structure OK", out.stdout)

    def test_structure_since_baseline_crash_fails_loudly(self):
        # the baseline run crashes: never a partial (here: empty) baseline that lets errors pass or
        # turns them into warnings
        released = self.set_wrapper("connectors/s3", False)
        self.change({"connectors/s3/s3-connector/pom.xml": lambda t: t + "\n"})
        out = subprocess.run(["bash", ".github/scripts/check-structure.sh", "--since", released, "connectors/s3"],
                             cwd=self.dir, capture_output=True, text=True, env=self.crashing_python("elsewhere"))
        self.assertEqual(out.returncode, 1)
        self.assertIn(f"the structure check of its tree at {released} did not complete", out.stderr)
        self.assertIn("simulated crash", out.stderr)
        self.assertNotIn("structure OK", out.stdout)

    def since(self, event, base_ref="", ref_name="", before=""):
        return subprocess.run(["bash", "-c", '. .github/scripts/lib.sh; structure_since "$@"', "_",
                               event, base_ref, ref_name, before], cwd=self.dir, capture_output=True, text=True)

    def test_structure_since_only_on_release(self):
        # build.yml's choice of the --since base for check-structure.sh
        tip = self.git("rev-parse", "HEAD").strip()
        self.git("checkout", "-q", "-b", "pr")
        self.change({"connectors/s3/s3-connector/pom.xml": lambda t: t + "\n"})
        self.git("checkout", "-q", "--detach", tip)
        self.git("merge", "-q", "--no-ff", "--no-edit", "pr")  # the checked-out pull request merge commit
        try:
            for args, expected in (
                    (("pull_request", "release", "249/merge"), tip),  # the tip it merges into
                    (("pull_request", "feature/x", "249/merge"), ""),
                    (("pull_request", "main", "249/merge"), ""),
                    (("push", "", "release", "a" * 40), "a" * 40),
                    (("push", "", "feature/x", "a" * 40), ""),
                    (("push", "", "main", "a" * 40), ""),
                    (("workflow_dispatch", "", "release"), ""),
                    (("schedule", "", "release"), "")):
                with self.subTest(args):
                    out = self.since(*args)
                    self.assertEqual(out.returncode, 0, out.stderr)
                    self.assertEqual(out.stdout.strip(), expected)
            # not a merge commit: no base to compare with, fails loudly
            self.git("checkout", "-q", "--detach", "pr")
            out = self.since("pull_request", "release", "249/merge")
            self.assertNotEqual(out.returncode, 0)
            self.assertIn("is not the merge commit", out.stderr)
        finally:
            self.git("checkout", "-q", "--detach", self.base)
            self.git("branch", "-q", "-D", "pr")

    def test_structure_usage(self):
        for args in (("--since",), ("--since", "HEAD", "connectors/s3", "x")):
            with self.subTest(args):
                out = subprocess.run(["bash", ".github/scripts/check-structure.sh", *args], cwd=self.dir,
                                     capture_output=True, text=True)
                self.assertEqual(out.returncode, 1)
                self.assertIn("usage", out.stderr)


class CatalogSummaryTest(unittest.TestCase):
    """The headline of the README's catalog (tools/generate-catalog.py)."""

    def summary(self, *client_minors):
        return catalog.summary({
            "plugin": [{"compat": "2.0, 2.1, 2.10"}],
            "connector": [],
            "client-sdk": [{"compat": minors} for minors in client_minors],
        })

    def test_minors_before_2_are_not_claimed_for_every_extension(self):
        self.assertIn("for Operaton 2.0, 2.1, 2.10 (REST API clients from 1.0), each", self.summary("1.0, 1.1, 2.0"))

    def test_without_a_rest_client_only_the_current_minors(self):
        self.assertIn("for Operaton 2.0, 2.1, 2.10, each", self.summary("2.0"))


if __name__ == "__main__":
    unittest.main()
