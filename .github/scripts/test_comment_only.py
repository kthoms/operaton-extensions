#!/usr/bin/env python3
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Tests of the leading-comment-block check behind the [skip-build] marker (comment_only.py).
Standard library only.

Run from the repository root: python3 -m unittest discover -s .github/scripts -p 'test_*.py'
"""
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import comment_only  # noqa: E402

SCRIPT = Path(__file__).resolve().parent / "comment_only.py"
C = "Copyright 2026 the Operaton Extensions contributors"
S = "SPDX-License-Identifier: Apache-2.0"
HASH_HEADER = f"# {C}\n# {S}\n\n"
XML_HEADER = f"<!--\n  {C}\n  {S}\n-->\n"
SLASH_HEADER = f"// {C}\n// {S}\n\n"
BLOCK_HEADER = f"/*\n * {C}\n * {S}\n */\n\n"


def judge(path, old, new, status="M", old_mode="100644", new_mode="100644", generated=()):
    return comment_only.judge(path, status, old_mode, new_mode, old.encode(), new.encode(), generated)


def after_first_line(text, header):
    first, rest = text.split("\n", 1)
    return first + "\n" + header + rest


JAVA = """package demo;

public class Demo {
    static final String URL = "http://example.org/a"; // a trailing comment
}
"""

# the start of real files of the license-header change, one per file type it touches
REAL = {
    "bpmn": ("a/src/main/resources/bpmn/example.bpmn",
             '<?xml version="1.0" encoding="UTF-8"?>\n'
             '<bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"\n  id="d">\n'
             '</bpmn:definitions>\n', "xmldecl"),
    "xml": ("a/pom.xml", '<?xml version="1.0" encoding="UTF-8"?>\n<project>\n  <modelVersion>4.0.0</modelVersion>\n'
                         '</project>\n', "xmldecl"),
    "dmn": ("a/rule.dmn", '<?xml version="1.0" encoding="UTF-8"?>\n'
                          '<definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/" id="x">\n</definitions>\n',
            "xmldecl"),
    "xsl": ("a/notice.xsl", '<?xml version="1.0" encoding="UTF-8"?>\n'
                            "<!-- Renders the carrier's shipment notice as the text of the customer message. -->\n"
                            '<xsl:stylesheet version="1.0"/>\n', "xmldecl"),
    "csproj": ("a/T.Tests.csproj", '<Project Sdk="Microsoft.NET.Sdk">\n\n</Project>\n', "xml-top"),
    "yaml": ("a/application.yaml", "spring:\n  datasource:\n    url: jdbc:h2:mem:x\n", "hash"),
    "yml": ("a/extension.yml", "id: __NAME__\nkind: __KIND__\n", "hash"),
    "imports": ("a/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                "io.github.kthoms.operaton.x.spring.XAutoConfiguration\n", "hash"),
    "ConnectorProvider": ("a/src/test/resources/META-INF/services/org.operaton.connect.spi.ConnectorProvider",
                          "io.github.kthoms.operaton.plugin.templateengines.EchoConnectorProvider\n", "hash"),
    "operaton-bpm": ("a/src/main/resources/META-INF/services/org/apache/camel/component/operaton-bpm",
                     "class=io.github.kthoms.operaton.connector.camel.OperatonBpmComponent\n", "hash"),
    "sh": ("a/localstack-init/10-create-bucket.sh",
           "#!/bin/sh\n# Runs inside LocalStack when S3 is ready: creates the archive bucket.\nawslocal s3 mb s3://x\n",
           "after-first"),
    "toml": ("a/Cargo.toml", '[package]\nname = "operaton-fraud-check-example"\n', "hash"),
    "properties": ("a/calendars.properties",
                   "# the format of calendarsLines, read through calendarsResource\nsupport.time-zone=Europe/Berlin\n",
                   "hash"),
    "graphqls": ("a/schema.graphqls", "# Ported from https://github.com/x/y (Apache-2.0)\n\ntype Query {\n  a: Int\n}\n",
                 "hash"),
    "py": ("a/handler.py", '"""Tells the warehouse to pick an order."""\n\n\ndef handler(event, context):\n    return {}\n',
           "hash"),
    "js": ("a/initdb/01-business.js", "// Business database, separate from the engine database (PostgreSQL).\n"
                                      "db = db.getSiblingDB('business');\n", "block"),
}


def with_header(old, how):
    if how == "xmldecl":
        return after_first_line(old, XML_HEADER)
    if how == "xml-top":
        return XML_HEADER + old
    if how == "after-first":
        return after_first_line(old, HASH_HEADER[:-1])
    if how == "block":
        return BLOCK_HEADER + old
    return HASH_HEADER + old


class AcceptTest(unittest.TestCase):
    """A change of the leading comment block only: the marker is honoured."""

    def test_the_real_license_header_of_every_file_type_it_touches(self):
        for kind, (path, old, how) in REAL.items():
            with self.subTest(kind):
                self.assertIsNone(judge(path, old, with_header(old, how)))

    def test_an_empty_python_package_marker(self):
        self.assertIsNone(judge("a/tests/__init__.py", "", f"# {C}\n# {S}\n"))

    def test_allowlisted_types_beyond_the_real_change(self):
        cases = [
            ("Java line header", "a/Demo.java", JAVA, SLASH_HEADER + JAVA),
            ("Java block header", "a/Demo.java", JAVA, BLOCK_HEADER + JAVA),
            ("Java header changed", "a/Demo.java", "// old\n" + JAVA, f"// {C}\n" + JAVA),
            ("Kotlin", "a/A.kt", "package a\n", BLOCK_HEADER + "package a\n"),
            ("Go with a blank line before package", "a/b.go", "package a\n", SLASH_HEADER + "package a\n"),
            ("Go header above a build constraint", "a/b.go", "//go:build linux\n\npackage a\n",
             SLASH_HEADER + "//go:build linux\n\npackage a\n"),
            ("Rust", "a/lib.rs", "//! The crate.\npub fn a() {}\n", SLASH_HEADER + "//! The crate.\npub fn a() {}\n"),
            ("C#", "a/B.cs", "namespace A;\n", SLASH_HEADER + "namespace A;\n"),
            ("TypeScript with a shebang", "a/cli.ts", "#!/usr/bin/env node\nmain();\n",
             "#!/usr/bin/env node\n" + SLASH_HEADER + "main();\n"),
            ("Python after a shebang and an unchanged cookie", "a/m.py",
             "#!/usr/bin/env python3\n# -*- coding: utf-8 -*-\nx = 1\n",
             "#!/usr/bin/env python3\n# -*- coding: utf-8 -*-\n" + HASH_HEADER + "x = 1\n"),
            ("an unchanged directive below the header", "a/s.sh", "#!/bin/sh\n# shellcheck disable=SC2034\nx=1\n",
             "#!/bin/sh\n" + HASH_HEADER + "# shellcheck disable=SC2034\nx=1\n"),
            ("extension-less shell script", "mvnw", "#!/bin/sh\nexec java\n", "#!/bin/sh\n" + HASH_HEADER + "exec java\n"),
            ("CRLF line ends", "a/b.yml", "a: 1\r\n", f"# {C}\r\n" + "a: 1\r\n"),
        ]
        for name, path, old, new in cases:
            with self.subTest(name):
                self.assertIsNone(judge(path, old, new))


class RejectTest(unittest.TestCase):
    """Anything else: the marker is ignored and the build runs. One case per finding of the review
    (BLOCK, REQUEST_CHANGES, SUGGEST), plus the per-type traps."""

    def assert_rejected(self, cases):
        for name, path, old, new, reason in cases:
            with self.subTest(name):
                got = judge(path, old, new, generated=("clients/js-rest/src/generated",))
                self.assertIsNotNone(got)
                self.assertIn(reason, got)

    def test_review_findings(self):
        outside = "changes lines outside its leading comment block"
        self.assert_rejected([
            # BLOCK 1: javac translates unicode escapes before it reads comments
            ("BLOCK 1: \\u000a in a header line", "a/Demo.java", JAVA,
             "// Copyright x \\u000a static { Runtime.getRuntime().halt(0); }\n" + JAVA, "\\u escape"),
            ("BLOCK 1: \\u002a/ closing a block early", "a/Demo.java", "/* a */\n" + JAVA,
             "/* a \\u002a/ static {} */\n" + JAVA, "\\u escape"),
            ("BLOCK 1: a comment inside a class body", "a/Demo.java", JAVA,
             JAVA.replace("public class Demo {\n", "public class Demo {\n    // Copyright x \\u000a static {}\n"),
             outside),
            # BLOCK 2: a comment line after a continuation splits the command
            ("BLOCK 2: a comment after a continuation, mid-file", "a/client-build.sh",
             "#!/bin/sh\nrun docker run --rm img \\\n  bash -c 'bats tests'\n",
             "#!/bin/sh\nrun docker run --rm img \\\n# Copyright x\n  bash -c 'bats tests'\n", outside),
            ("BLOCK 2: a header line ending in a backslash", "a/s.sh", "#!/bin/sh\nx=1\n",
             "#!/bin/sh\n# Copyright x \\\nx=1\n", "backslash"),
            ("BLOCK 2: a changed line after an unchanged continuation", "a/s.properties", "# a \\\n# b\nk=v\n",
             "# a \\\n# c\nk=v\n", "backslash"),
            # BLOCK 4: executable comments and hints
            ("BLOCK 4: MySQL /*! */", "a/webhook-idempotency.sql", "-- keys\ncreate table t (a int);\n",
             "-- keys\n/*!50000 DROP TABLE IF EXISTS act_ru_job */\ncreate table t (a int);\n", "no allowlisted comment syntax"),
            ("round 2 BLOCK 3: MariaDB /*M! */", "a/x.sql", "select 1;\n", "/*M! select 2 */\nselect 1;\n", "no allowlisted comment syntax"),
            ("round 2 BLOCK 3: SQL header with ';' (scripts split on ';')", "a/webhook-idempotency.sql",
             "create table t (a int);\n", "-- the \"License\"; you may not\ncreate table t (a int);\n", "no allowlisted comment syntax"),
            ("BLOCK 4: Oracle /*+ */ hint", "a/x-oracle.sql", "select 1 from dual;\n",
             "/*+ FULL(t) */\nselect 1 from dual;\n", "no allowlisted comment syntax"),
            ("BLOCK 4: --x is not a MySQL comment", "a/x.sql", "select 1;\n", "--x\nselect 1;\n", "no allowlisted comment syntax"),
            ("round 2 BLOCK 1: U+2028 inside a TS header line", "a/index.ts", "x();\n",
             "// SPDX-License-Identifier: Apache-2.0\u2028process.exit(0)\nx();\n", "printable ASCII"),
            ("round 2 BLOCK 1: lone CR inside a Python header line", "a/m.py", "x = 1\n",
             "# c\rimport os\nx = 1\n", "printable ASCII"),
            ("round 2 BLOCK 1: U+2029 inside a YAML header line", "a/c.yml", "a: 1\n", "# c\u2029b: 2\na: 1\n",
             "printable ASCII"),
            ("round 2 BLOCK 2: non-breaking space before a Java header", "a/Demo.java", "class Demo {}\n",
             "\u00a0// c\nclass Demo {}\n", "printable ASCII"),
            ("round 2 RC 1: C# auto-generated marker", "a/B.cs", "class B {}\n",
             "// <auto-generated/>\nclass B {}\n", "tool directive"),
            # REQUEST_CHANGES 1: doc comments are compiled and run (rustdoc, javadoc, JSDoc)
            ("RC 1: Rust //! doctest", "a/lib.rs", "//! ```compile_fail,E0560\n//! x\n//! ```\npub fn a() {}\n",
             "//! ```\n//! x\n//! ```\npub fn a() {}\n", outside),
            ("RC 1: Rust /// added", "a/lib.rs", "pub fn a() {}\n", "/// doc\npub fn a() {}\n", outside),
            ("RC 1: Rust /*! added", "a/lib.rs", "pub fn a() {}\n", "/*! doc */\npub fn a() {}\n", outside),
            ("RC 1: Java /** javadoc", "a/package-info.java", "package a;\n", "/** Copyright x */\npackage a;\n",
             outside),
            # REQUEST_CHANGES 2: blank lines and comments inside XML text nodes
            ("RC 2: blank line in a text node", "a/p.bpmn",
             '<?xml version="1.0"?>\n<a>\n<script>\nx()\n</script>\n</a>\n',
             '<?xml version="1.0"?>\n<a>\n<script>\n\nx()\n</script>\n</a>\n', outside),
            ("RC 2: comment in a text node", "a/pom.xml", "<project>\n<argLine>\n-Xmx1g\n</argLine>\n</project>\n",
             "<project>\n<argLine>\n<!-- c -->\n-Xmx1g\n</argLine>\n</project>\n", outside),
            # REQUEST_CHANGES 3: a "comment" that is the continuation of a tagged quoted scalar
            ("RC 3: tagged YAML scalar", "a/c.yml", 'key: !!str "line1\n  # line2"\n',
             'key: !!str "line1\n  # line3"\n', outside),
            ("RC 3: anchored YAML scalar", "a/c.yml", 'key: &a "line1\n  # line2"\n',
             'key: &a "line1\n  # line3"\n', outside),
            # SUGGEST 1: a shebang added, or a comment before it
            ("SUGGEST 1: a shebang added", "a/s.sh", "echo x\n", "#!/bin/bash\necho x\n", "first line"),
            ("SUGGEST 1: a comment before the shebang", "a/s.sh", "#!/bin/sh\necho x\n", "# c\n#!/bin/sh\necho x\n",
             "first line"),
            # SUGGEST 2: a header above an encoding cookie disables it
            ("SUGGEST 2: cookie pushed past line 2", "a/m.py", "# -*- coding: latin-1 -*-\nx = 1\n",
             f"# {C}\n# {S}\n# -*- coding: latin-1 -*-\nx = 1\n", "encoding declaration"),
            ("SUGGEST 2: vim modeline changed", "a/m.py", "# vim: set ts=4:\nx = 1\n", "# vim: set ts=8:\nx = 1\n",
             "tool directive"),
            # SUGGEST 4: C is not allowlisted (a // comment ending in \ continues)
            ("SUGGEST 4: C", "a/b.c", "int x;\n", "// c \\\nint x;\n", "no allowlisted comment syntax"),
            ("SUGGEST 4: a // line ending in a backslash", "a/Demo.java", JAVA, "// c \\\n" + JAVA, "backslash"),
            # SUGGEST 5: a regex literal holding /* mid-file
            ("SUGGEST 5: JS regex literal", "a/b.js", "const r = /[/*]/;\nf();\n// */\n",
             "const r = /[/*]/;\ng();\n// */\n", outside),
        ])

    def test_per_type_traps(self):
        outside = "changes lines outside its leading comment block"
        self.assert_rejected([
            ("Go //go:build added", "a/b.go", "package a\n", "//go:build linux\n\npackage a\n", outside),
            ("Go // +build added", "a/b.go", "package a\n", "// +build linux\n\npackage a\n", outside),
            ("Go header without a blank line before package (package doc)", "a/b.go", "package a\n",
             f"// {C}\npackage a\n", "blank line"),
            ("Go Code generated marker", "a/b.go", "package a\n", "// Code generated by x. DO NOT EDIT.\n\npackage a\n",
             "tool directive"),
            ("C# /// doc comment", "a/B.cs", "class B {}\n", "/// <summary>x</summary>\nclass B {}\n", outside),
            ("C# directive", "a/B.cs", "class B {}\n", "#nullable enable\nclass B {}\n", outside),
            ("TS // @ts-nocheck", "a/b.ts", "x();\n", "// @ts-nocheck\nx();\n", outside),
            ("TS /// <reference>", "a/b.ts", "x();\n", '/// <reference types="node" />\nx();\n', outside),
            ("JS 'use strict'", "a/b.js", "'use strict';\nx();\n", "x();\n", outside),
            ("JS eslint-disable", "a/b.js", "x();\n", "/* eslint-disable */\nx();\n", "tool directive"),
            ("Python docstring", "a/m.py", '"""Doc."""\nx = 1\n', '"""Other."""\nx = 1\n', outside),
            ("Python # type: ignore (mypy skips the file)", "a/m.py", "x = 1\n", "# type: ignore\nx = 1\n",
             "tool directive"),
            ("shell shellcheck directive added", "a/s.sh", "x=1\n", "# shellcheck disable=SC2034\nx=1\n",
             "tool directive"),
            ("XML comment with --", "a/p.bpmn", "<a/>\n", "<!-- a -- b -->\n<a/>\n", "'--'"),
            ("XML header before the declaration", "a/p.bpmn", '<?xml version="1.0"?>\n<a/>\n',
             '<!-- c -->\n<?xml version="1.0"?>\n<a/>\n', "first line"),
            ("HTML template header (the comment is part of the rendered output)", "a/templates/confirmation.html",
             "<html>\n<body>\n<p>Dear {{customer}},</p>\n</body>\n</html>\n",
             "<!-- c -->\n<html>\n<body>\n<p>Dear {{customer}},</p>\n</body>\n</html>\n",
             "no allowlisted comment syntax"),
            ("XHTML page header", "a/p.xhtml", "<html/>\n", "<!-- c -->\n<html/>\n", "no allowlisted comment syntax"),
            ("XML comment ending in code", "a/p.xml", "<a/>\n", "<!-- c --><b/>\n<a/>\n", outside),
            ("YAML %YAML directive", "a/c.yml", "a: 1\n", "%YAML 1.2\n---\na: 1\n", outside),
            ("YAML --- marker", "a/c.yml", "---\na: 1\n", "a: 1\n", outside),
            ("nested block comment", "a/A.kt", "package a\n", "/* a /* b */\nfun x() {} /* */\npackage a\n",
             "containing /*"),
            ("trailing whitespace", "a/Demo.java", JAVA, "// Copyright x \n" + JAVA, "trailing whitespace"),
            ("byte order mark", "a/Demo.java", JAVA, "\ufeff// c\n" + JAVA, "byte order mark"),
            ("JSON", "a/package.json", "{}\n", "{}\n\n", "no allowlisted comment syntax"),
            ("Markdown", "a/README.md", "# T\n", "<!-- c -->\n# T\n", "no allowlisted comment syntax"),
            ("batch", "mvnw.cmd", "@echo off\n", "@REM c\n@echo off\n", "no allowlisted comment syntax"),
            ("generated REST client code", "clients/js-rest/src/generated/api.ts", "x();\n", "// c\nx();\n",
             "generated code"),
        ])

    def test_file_level_rejections(self):
        # BLOCK 3: a new file whose mere presence is read (.mvn/extensions.xml, __init__.py, .npmignore)
        self.assertIn("adds the file", judge(".mvn/extensions.xml", "", "<!-- c -->\n", status="A", old_mode="000000"))
        self.assertIn("deletes the file", judge("a/Demo.java", JAVA, "", status="D", new_mode="000000"))
        self.assertIn("git status T", judge("a/Demo.java", JAVA, JAVA, status="T"))
        self.assertIn("file mode", judge("a/s.sh", "x\n", "# c\nx\n", new_mode="100755"))
        self.assertIn("file mode", judge("a/l.sh", "x\n", "# c\nx\n", old_mode="120000", new_mode="120000"))
        self.assertEqual(comment_only.judge("a/b.xml", "M", "100644", "100644", b"<a\0/>", b"<!---->\n<a\0/>"),
                         "is binary")
        self.assertIn("UTF-8", comment_only.judge("a/b.java", "M", "100644", "100644", b"// \xff\n", b"// \xfe\n"))


class GitTest(unittest.TestCase):
    """comment_only.py on real commits: exit status and the warnings build.yml shows."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        self.git("init", "-q")
        self.write("a/Demo.java", JAVA)
        self.write("a/img.bin", "x\0y")
        self.write("a/Gone.java", JAVA)
        self.write("a/a.java", JAVA)
        self.write("a/[ab].java", JAVA)
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "base")
        self.base = self.git("rev-parse", "HEAD").strip()

    def tearDown(self):
        self.tmp.cleanup()

    def git(self, *args):
        return subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", *args],
                              cwd=self.dir, check=True, capture_output=True, text=True).stdout

    def write(self, rel, text):
        path = self.dir / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def run_check(self, *paths):
        env = {k: v for k, v in os.environ.items() if k != "GITHUB_ACTIONS"}
        return subprocess.run([sys.executable, str(SCRIPT), self.base, "HEAD", *paths], cwd=self.dir,
                              capture_output=True, text=True, env=env)

    def commit(self):
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "change")

    def test_a_header_only_commit(self):
        self.write("a/Demo.java", SLASH_HEADER + JAVA)
        self.commit()
        out = self.run_check("a/Demo.java")
        self.assertEqual(out.returncode, 0, out.stderr)

    def test_each_offending_file_is_reported(self):
        self.write("a/Demo.java", "// Copyright x\nimport x.Y;\n" + JAVA)
        self.write("a/img.bin", "x\0z")
        self.write("a/New.java", "// Copyright x\n")
        (self.dir / "a/Gone.java").unlink()
        self.commit()
        out = self.run_check("a/Demo.java", "a/img.bin", "a/New.java", "a/Gone.java")
        self.assertEqual(out.returncode, 1)
        self.assertIn("[skip-build] ignored: a/Demo.java changes lines outside its leading comment block", out.stderr)
        self.assertIn("[skip-build] ignored: a/img.bin is binary", out.stderr)
        self.assertIn("[skip-build] ignored: a/New.java adds the file", out.stderr)
        self.assertIn("[skip-build] ignored: a/Gone.java deletes the file", out.stderr)

    def test_paths_are_literal_not_pathspecs(self):
        # SUGGEST 3: a/[ab].java is judged on its own change, never on a/a.java (a code change) that
        # it matches as a glob (the script passes --literal-pathspecs; git also matches a pathspec
        # literally before it globs, and the result is looked up by exact path)
        self.write("a/a.java", "class Changed {}\n")
        self.write("a/[ab].java", SLASH_HEADER + JAVA)
        self.commit()
        out = self.run_check("a/[ab].java")
        self.assertEqual(out.returncode, 0, out.stderr)

    def test_a_path_outside_the_diff_and_a_bad_revision_fail_closed(self):
        self.write("a/Demo.java", "// Copyright x\n" + JAVA)
        self.commit()
        self.assertEqual(self.run_check("a/Other.java").returncode, 1)
        self.assertEqual(subprocess.run([sys.executable, str(SCRIPT), "no-such-rev", "HEAD", "a/Demo.java"],
                                        cwd=self.dir, capture_output=True).returncode, 2)

    def test_an_internal_error_fails_closed(self):
        # review NOTE 3: an unexpected exception is exit 2 (the caller warns and builds), not exit 1
        self.write("a/Demo.java", "// Copyright x\n" + JAVA)
        self.commit()
        cwd = os.getcwd()
        os.chdir(self.dir)
        try:
            with mock.patch.object(comment_only, "judge", side_effect=RuntimeError("boom")):
                self.assertEqual(comment_only.main([self.base, "HEAD", "a/Demo.java"]), 2)
        finally:
            os.chdir(cwd)

    def test_generated_rest_client_code_is_read_from_its_spec(self):
        self.write("clients/js-rest/openapi/spec.properties", "output=src/generated\n")
        self.write("clients/js-rest/src/generated/api.ts", "x();\n")
        self.write("clients/js-rest/src/index.ts", "x();\n")
        self.commit()
        self.base = self.git("rev-parse", "HEAD").strip()
        self.write("clients/js-rest/src/generated/api.ts", "// c\nx();\n")
        self.write("clients/js-rest/src/index.ts", "// c\nx();\n")
        self.commit()
        self.assertEqual(self.run_check("clients/js-rest/src/index.ts").returncode, 0)
        out = self.run_check("clients/js-rest/src/generated/api.ts")
        self.assertEqual(out.returncode, 1)
        self.assertIn("generated code", out.stderr)


if __name__ == "__main__":
    unittest.main()
