# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""Fixture tests of scan.py: compiles a tiny foreign engine and extension with the JDK's javac and scans them.

Run from this folder: python3 -m unittest test_scan
"""
import contextlib
import io
import os
import subprocess
import tempfile
import unittest
import zipfile

import scan

FOREIGN = {
    "org/cibseven/bpm/Base.java": """
        package org.cibseven.bpm;
        public abstract class Base implements Named {
            public int count;
            public int first() { return 0; }
            public void overridden() {}
        }
    """,
    "org/cibseven/bpm/Named.java": """
        package org.cibseven.bpm;
        public interface Named {
            default String name() { return "named"; }
        }
    """,
    "org/cibseven/bpm/Unused.java": """
        package org.cibseven.bpm;
        public class Unused { public void never() {} }
    """,
}

EXTENSION = {
    "org/cibseven/community/ext/Sub.java": """
        package org.cibseven.community.ext;
        public class Sub extends org.cibseven.bpm.Base {
            public int own() { return count; }
            @Override public void overridden() {}
        }
    """,
    "org/cibseven/community/ext/Caller.java": """
        package org.cibseven.community.ext;
        public class Caller {
            public String call(Sub sub) {
                return sub.first() + sub.name() + sub.own() + sub.toString() + sub.count;
            }
        }
    """,
}


def build_jar(root, name, sources, classpath=None):
    src = os.path.join(root, name + "-src")
    out = os.path.join(root, name + "-classes")
    os.makedirs(out)
    files = []
    for path, text in sources.items():
        full = os.path.join(src, path)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "w", encoding="utf-8") as f:
            f.write(text)
        files.append(full)
    cmd = ["javac", "-d", out] + (["-cp", classpath] if classpath else []) + files
    compiled = subprocess.run(cmd, capture_output=True, text=True)
    if compiled.returncode != 0:
        raise AssertionError("javac failed for the " + name + " fixture:\n" + compiled.stderr)
    jar = os.path.join(root, name + ".jar")
    with zipfile.ZipFile(jar, "w") as z:
        for folder, _, names in os.walk(out):
            for n in names:
                full = os.path.join(folder, n)
                z.write(full, os.path.relpath(full, out))
    return jar


def run_scan(argv):
    buffer = io.StringIO()
    with contextlib.redirect_stdout(buffer):
        scan.main(argv)
    return buffer.getvalue().splitlines()


class InheritedReferencesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        root = cls.tmp.name
        cls.foreign = build_jar(root, "foreign", FOREIGN)
        cls.extension = build_jar(root, "extension", EXTENSION, classpath=cls.foreign)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def test_a_member_called_through_the_extensions_subclass_is_listed_on_the_declaring_foreign_type(self):
        lines = run_scan(["--foreign", self.foreign, self.extension])

        self.assertIn("org.cibseven.bpm.Base#first()I", lines)
        self.assertIn("org.cibseven.bpm.Base#FIELD count:I", lines)
        self.assertIn("org.cibseven.bpm.Named#name()Ljava/lang/String;", lines)
        self.assertIn("org.cibseven.bpm.Base#overridden()V override", lines)

    def test_own_jdk_and_unreferenced_members_are_not_listed(self):
        lines = run_scan(["--foreign", self.foreign, self.extension])

        self.assertFalse([l for l in lines if "own()" in l], lines)
        self.assertFalse([l for l in lines if "toString" in l], lines)
        self.assertFalse([l for l in lines if "Unused" in l], lines)
        self.assertFalse([l for l in lines if l.startswith("org.cibseven.community")], lines)

    def test_a_foreign_supertype_in_no_jar_is_an_error(self):
        with self.assertRaises(SystemExit) as raised:
            run_scan([self.extension])

        self.assertIn("org.cibseven.bpm.Base (supertype of org.cibseven.community.ext.Sub)", str(raised.exception))


if __name__ == "__main__":
    unittest.main()
