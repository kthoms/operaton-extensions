# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Tests of sbom.sh's failure paths: a tool that fails while sbom.sh builds a list it compares must
fail sbom.sh, never leave an empty list that lets the check pass. Each test runs the real sbom.sh in
a throwaway repository, with only the build tool faked (a script on PATH, or the repository's own
mvn-retry.sh); nothing reaches docker, because every case fails before the CycloneDX CLI runs."""
import os
import shutil
import stat
import subprocess
import tempfile
import textwrap
import unittest

SCRIPTS = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(SCRIPTS))


def write(path, text, executable=False):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        f.write(textwrap.dedent(text))
    if executable:
        os.chmod(path, os.stat(path).st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)


def git(cwd, *args):
    subprocess.run(["git", *args], cwd=cwd, check=True, capture_output=True,
                   env={**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@example.org",
                        "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@example.org"})


MANIFEST = """\
    id: {name}
    kind: {kind}
    title: "Test"
    shortDescription: "Test extension."
    buildSystem: {build}
    compatibility: [2.0]
    since: 2.0
    status: incubating
    license: "Apache-2.0"
    """


class SbomShFailureTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.repo = os.path.join(self.tmp, "repo")
        self.bin = os.path.join(self.tmp, "bin")
        os.makedirs(self.bin)
        for name in ("sbom.sh", "sbom_check.py", "lib.sh", "ext.py"):
            dest = os.path.join(self.repo, ".github", "scripts", name)
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            shutil.copy2(os.path.join(SCRIPTS, name), dest)
        os.makedirs(os.path.join(self.repo, "tools", "sbom"))
        shutil.copy2(os.path.join(REPO, "tools", "sbom", "Dockerfile"), os.path.join(self.repo, "tools", "sbom", "Dockerfile"))
        write(os.path.join(self.repo, ".gitignore"), "target/\n")

    def tearDown(self):
        shutil.rmtree(self.tmp)

    def commit(self, *tags):
        git(self.repo, "init", "-q")
        git(self.repo, "add", "-A")
        git(self.repo, "commit", "-q", "-m", "init")
        for tag in tags:
            git(self.repo, "tag", tag)

    def run_sbom(self, ext, version):
        env = {**os.environ, "PATH": self.bin + os.pathsep + os.environ["PATH"]}
        return subprocess.run(["bash", ".github/scripts/sbom.sh", ext, version, "target/sbom"], cwd=self.repo,
                              env=env, capture_output=True, text=True)

    def test_a_failing_go_list_fails_the_script(self):
        ext = os.path.join(self.repo, "clients", "go")
        write(os.path.join(ext, "extension.yml"), MANIFEST.format(name="go", kind="client-sdk", build="go"))
        write(os.path.join(ext, "go.mod"), "module example.org/client\n\ngo 1.22\n")
        # `go list -deps -test` fails: before the fix it ran inside <( ), its failure was invisible and the
        # dev-only list came out empty
        write(os.path.join(self.bin, "go"), """\
            #!/bin/bash
            case "$*" in
              "list -m") echo example.org/client ;;
              tool\\ cyclonedx-gomod\\ mod*)
                while [ $# -gt 0 ]; do [ "$1" = -output ] && { shift; out="$1"; }; shift; done
                echo '{"bomFormat":"CycloneDX","specVersion":"1.6","metadata":{"component":{"name":"x","version":"1.0.0"}},"components":[]}' > "$out" ;;
              *-test*) echo "go: broken module cache" >&2; exit 1 ;;
              list\\ -deps*) echo example.org/client ;;
              *) echo "unexpected go $*" >&2; exit 2 ;;
            esac
            """, executable=True)
        self.commit("clients/go/v1.0.0")
        result = self.run_sbom("clients/go", "1.0.0")
        self.assertNotEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("go: broken module cache", result.stderr)
        self.assertNotIn("BOM validated", result.stderr)

    def test_a_staged_maven_module_without_a_dependency_tree_fails(self):
        ext = os.path.join(self.repo, "plugins", "demo")
        write(os.path.join(ext, "extension.yml"), MANIFEST.format(name="demo", kind="engine-plugin", build="maven"))
        pom = """\
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>io.github.kthoms.operaton.plugin.demo</groupId>
              <artifactId>{a}</artifactId>
              <version>1.0.0</version>
            </project>
            """
        write(os.path.join(ext, "pom.xml"), pom.format(a="demo-plugin-parent"))
        for module in ("demo-plugin", "demo-plugin-spring-boot-starter"):
            write(os.path.join(ext, module, "pom.xml"), pom.format(a=module))
            staged = os.path.join(ext, "target", "staging-deploy", "io", "github", "kthoms", "operaton", "plugin",
                                  "demo", module, "1.0.0", module + "-1.0.0.pom")
            write(staged, pom.format(a=module))
        # makeAggregateBom writes both modules; dependency:tree writes a tree for one module only
        write(os.path.join(self.repo, ".github", "scripts", "mvn-retry.sh"), """\
            #!/bin/bash
            for arg; do case "$arg" in -DoutputDirectory=*) out="${arg#*=}" ;; -f) ;; esac; done
            case "$*" in
              *makeAggregateBom*)
                echo '{"bomFormat":"CycloneDX","specVersion":"1.6","metadata":{"component":{"name":"demo-plugin-parent","version":"1.0.0","purl":"pkg:maven/io.github.kthoms.operaton.plugin.demo/demo-plugin-parent@1.0.0"}},"components":[{"purl":"pkg:maven/io.github.kthoms.operaton.plugin.demo/demo-plugin@1.0.0"},{"purl":"pkg:maven/io.github.kthoms.operaton.plugin.demo/demo-plugin-spring-boot-starter@1.0.0"}]}' > "$out/raw.cdx.json" ;;
              *dependency-plugin:tree*)
                mkdir -p plugins/demo/demo-plugin/target
                echo '{"groupId":"io.github.kthoms.operaton.plugin.demo","artifactId":"demo-plugin","version":"1.0.0","children":[]}' > plugins/demo/demo-plugin/target/sbom-dependency-tree.json ;;
              *) echo "unexpected mvn $*" >&2; exit 2 ;;
            esac
            """, executable=True)
        self.commit()
        result = self.run_sbom("plugins/demo", "1.0.0")
        self.assertNotEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("dependency:tree wrote no tree for the staged module demo-plugin-spring-boot-starter", result.stderr)


if __name__ == "__main__":
    unittest.main()
