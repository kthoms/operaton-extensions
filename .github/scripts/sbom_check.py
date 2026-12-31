# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Normalizes and checks the CycloneDX SBOM of one extension release (used by sbom.sh).

Subcommands:

  normalize <input> <output> --version V [--identity JSON] [--keep FILE]
      Drops the `vulnerabilities` section (an SBOM is an inventory: findings frozen at build time
      go stale, and trivy's rating methods make Dependency-Track reject the whole document, see
      operaton/operaton#3855). With --identity (for generators that describe the scanned folder,
      not the package: trivy, npm sbom; or give it no purl: cyclonedx-py), the root component
      becomes the package described by the identity ({"type", "group", "name", "purl"}; version V),
      the generator's own component for the package (at any nesting depth) and trivy's component
      for the scanned lockfile (a purl-less `application` named after a lockfile: composer.lock,
      Gemfile.lock, ...) are folded into it, and every dependency reference to them points at the
      root. Any other purl-less component stays (and `check` reports it). A version the generator
      read for the package (its root or its own component) must be V: it is checked, never
      overwritten (a leading `v` is accepted for Go only). With --keep FILE (cargo:
      cargo-cyclonedx resolves features through `cargo metadata`, which over-reports), only the
      components (at any nesting depth) whose `<key>@<version>` the build tool's own resolution
      lists stay; the own component is folded into the root first, so it is never pruned.

  check <sbom> --version V --dev-only FILE [--root-purl PREFIX] [--expect-runtime FILE]
      Fails (exit 1, one line per problem) when the SBOM
        - is not a CycloneDX JSON document with a root component (metadata.component),
        - describes another version than V (the root component's version, and its purl version;
          a leading `v` is accepted for Go only, build metadata is compared exactly),
        - has a root purl that does not start with PREFIX (--root-purl; a missing root purl fails),
        - has a `vulnerabilities` section,
        - lists a component (at any nesting depth) without a parseable purl,
        - lists a component that only tests or development use: FILE holds one key per line
          (`<purl type>:<namespace>/<name>`, as `dev_only_key` builds it), computed by sbom.sh from
          the build tool's own scope data (Maven test scope, npm and composer dev packages, Python
          dev extras, Cargo dev-dependencies, Go test imports, .NET test projects, Ruby dev groups),
        - misses a runtime dependency: every key of the --expect-runtime FILE (same key format,
          an empty file is allowed) must be the key of the root or of a component,
        - was generated with Maven's test scope (the `maven.scopes` property names `test`).
      Libraries whose purpose is testing (mockito-helpers, process-test-coverage) are not special:
      a library they need at runtime is a runtime dependency, so only the scope decides.

  maven-test-only <module_list> --deployed FILE
      Prints the dev-only keys of a Maven extension: the artifacts that only test paths reach, in
      every deployed module. Each line of <module_list> is `<artifactId>\t<file>`, the verbose JSON
      dependency tree of one reactor module (`dependency:tree -Dverbose -DoutputType=json`); FILE
      lists the artifactIds of the deployed modules (the ones the release staged). A line without
      a tab, or a deployed artifactId without a tree, is an error (exit 1).
"""

import argparse
import json
import re
import sys
from urllib.parse import unquote

# purl types whose names are case-insensitive and whose separators are interchangeable
_PYPI_SEP = re.compile(r"[-_.]+")

# the names trivy gives the component of the lockfile it scanned (a purl-less `application`)
LOCKFILE_NAMES = frozenset({"composer.lock", "Gemfile.lock", "package-lock.json", "yarn.lock", "Cargo.lock",
                            "go.mod", "packages.lock.json", "poetry.lock", "Pipfile.lock", "requirements.txt"})


def _norm_name(ptype, name):
    if ptype == "pypi":
        return _PYPI_SEP.sub("-", name).lower()
    if ptype in ("nuget", "composer", "npm", "golang"):
        return name.lower()
    return name


def dev_only_key(ptype, namespace, name):
    """The key that identifies a package across versions: `<type>:<namespace>/<name>`."""
    ns = (namespace or "").strip("/")
    if ptype in ("pypi", "nuget", "composer", "npm", "golang"):
        ns = ns.lower()
    return f"{ptype}:{ns}/{_norm_name(ptype, name)}"


def normalize_key(key):
    """Normalizes a `<type>:<namespace>/<name>` key read from a file the way `dev_only_key` builds it."""
    ptype, sep, rest = key.partition(":")
    if not sep or not ptype or "/" not in rest or not rest.rsplit("/", 1)[1]:
        raise ValueError(f"not a `<type>:<namespace>/<name>` key: {key!r}")
    namespace, name = rest.rsplit("/", 1)
    return dev_only_key(ptype.lower(), namespace, name)


def parse_purl(purl):
    """Returns (type, namespace, name, version) of a package URL, or None when it is not one."""
    if not purl or not purl.startswith("pkg:"):
        return None
    rest = purl[4:].split("#", 1)[0].split("?", 1)[0]
    version = None
    if "@" in rest:
        rest, version = rest.rsplit("@", 1)
        version = unquote(version)
    parts = [unquote(p) for p in rest.strip("/").split("/")]
    if len(parts) < 2:
        return None
    ptype = parts[0].lower()
    name = parts[-1]
    namespace = "/".join(parts[1:-1])
    return ptype, namespace, name, version


def purl_key(purl):
    parsed = parse_purl(purl)
    if parsed is None:
        return None
    ptype, namespace, name, _ = parsed
    return dev_only_key(ptype, namespace, name)


def iter_components(components):
    for component in components or []:
        yield component
        yield from iter_components(component.get("components"))


def _versions_equal(actual, expected, ptype=None):
    # Go module versions carry a leading v (v1.2.0), the release version does not; no other ecosystem does
    return actual == expected or (ptype == "golang" and actual == "v" + expected)


def _component_label(component):
    return component.get("bom-ref") or component.get("name") or "<unnamed component>"


def check(bom, version, dev_only, root_purl=None, expect_runtime=None):
    """Returns the list of problems of an SBOM (empty when it passes)."""
    problems = []
    if bom.get("bomFormat") != "CycloneDX" or not bom.get("specVersion"):
        problems.append("not a CycloneDX document (bomFormat/specVersion missing)")
    root = (bom.get("metadata") or {}).get("component")
    if not root:
        problems.append("no root component (metadata.component)")
    else:
        parsed = parse_purl(root.get("purl"))
        ptype = parsed[0] if parsed else None
        if not _versions_equal(root.get("version"), version, ptype):
            problems.append(f"root component {root.get('name')!r} has version {root.get('version')!r}, expected {version!r}")
        if root.get("purl") and (parsed is None or not _versions_equal(parsed[3], version, ptype)):
            problems.append(f"root component purl {root.get('purl')!r} does not name version {version!r}")
        if root_purl is not None and not (root.get("purl") or "").startswith(root_purl):
            problems.append(f"root purl {root.get('purl') or 'none'} does not start with {root_purl}")
    if "vulnerabilities" in bom:
        problems.append("the SBOM has a vulnerabilities section (an SBOM is an inventory only)")
    for prop in (bom.get("metadata") or {}).get("properties") or []:
        if prop.get("name") == "maven.scopes" and "test" in [s.strip() for s in (prop.get("value") or "").split(",")]:
            problems.append(f"generated with Maven test scope (maven.scopes={prop.get('value')})")
    present = set()
    if root and purl_key(root.get("purl")) is not None:
        present.add(purl_key(root.get("purl")))
    for component in iter_components(bom.get("components")):
        key = purl_key(component.get("purl"))
        if key is None:
            problems.append(f"{_component_label(component)}: no parseable purl ({component.get('purl') or 'none'})")
            continue
        present.add(key)
        if key in dev_only:
            problems.append(f"test/dev-only dependency in the SBOM: {component.get('purl')}")
    for key in sorted(set(expect_runtime or ()) - present):
        problems.append(f"{key}: a runtime dependency the build tool resolves is not in the SBOM")
    return problems


def _filter_tree(components, drop, dropped):
    """Removes the components (at any depth) for which drop(component) is true, adding their
    bom-refs to dropped. The nested components of a removed one are decided one by one and, when
    they stay, take its place in its parent list."""
    kept = []
    for component in components or []:
        if drop(component):
            if component.get("bom-ref"):
                dropped.add(component["bom-ref"])
            kept.extend(_filter_tree(component.get("components"), drop, dropped))
            continue
        if component.get("components") is not None:
            component["components"] = _filter_tree(component["components"], drop, dropped)
        kept.append(component)
    return kept


def _prune(bom, keep):
    """Drops the components (at any depth, and their dependency entries) whose `<key>@<version>` is not in keep."""
    def drop(component):
        parsed = parse_purl(component.get("purl"))
        return parsed is not None and f"{dev_only_key(*parsed[:3])}@{parsed[3]}" not in keep

    dropped = set()
    bom["components"] = _filter_tree(bom.get("components"), drop, dropped)
    if bom.get("dependencies") is not None:
        bom["dependencies"] = [{"ref": d.get("ref"), "dependsOn": [t for t in d.get("dependsOn") or [] if t not in dropped]}
                               for d in bom["dependencies"] if d.get("ref") not in dropped]
    return sorted(dropped)


def _fold_identity(bom, version, identity):
    metadata = bom.setdefault("metadata", {})
    old_root = metadata.get("component") or {}
    identity_purl = parse_purl(identity["purl"])
    if identity_purl is None:
        raise ValueError(f"the identity purl {identity['purl']!r} is not a package URL")
    ptype = identity_purl[0]
    if old_root.get("version") and not _versions_equal(old_root["version"], version, ptype):
        raise ValueError(f"the generator saw {identity['name']} at version {old_root['version']!r}, expected {version!r}")
    root_ref = old_root.get("bom-ref") or identity["purl"]
    own_key = dev_only_key(*identity_purl[:3])

    def fold(component):
        if purl_key(component.get("purl")) == own_key:
            seen = component.get("version") or parse_purl(component.get("purl"))[3]
            if seen and not _versions_equal(seen, version, ptype):
                raise ValueError(f"the generator saw {identity['name']} at version {seen!r}, expected {version!r}")
            return True
        # trivy's entry for the scanned lockfile (composer.lock, Gemfile.lock): folded into the root
        return (component.get("type") == "application" and not component.get("purl")
                and component.get("name") in LOCKFILE_NAMES)

    own_refs = set()
    bom["components"] = _filter_tree(bom.get("components"), fold, own_refs)
    root = {"type": identity.get("type", "library"), "bom-ref": root_ref, "name": identity["name"],
            "version": version, "purl": identity["purl"]}
    if identity.get("group"):
        root["group"] = identity["group"]
    metadata["component"] = root
    if bom.get("dependencies") is not None:
        merged = {}
        for dep in bom["dependencies"]:
            ref = root_ref if dep.get("ref") in own_refs else dep.get("ref")
            targets = [root_ref if t in own_refs else t for t in dep.get("dependsOn") or []]
            entry = merged.setdefault(ref, [])
            for target in targets:
                if target != ref and target not in entry:
                    entry.append(target)
        bom["dependencies"] = [{"ref": ref, "dependsOn": targets} for ref, targets in merged.items()]


def normalize(bom, version, identity=None, keep=None):
    bom.pop("vulnerabilities", None)
    if identity is not None:
        # the own component is folded into the root first, so pruning can never remove it
        _fold_identity(bom, version, identity)
    if keep is not None:
        _prune(bom, keep)
    return bom


def _maven_key(node):
    return dev_only_key("maven", node.get("groupId", ""), node.get("artifactId", ""))


def _tree_walk(node, scopes, edges, top=True):
    key = _maven_key(node)
    if not top:
        scopes.setdefault(key, set()).add(node.get("scope") or "compile")
    for child in node.get("children") or []:
        if not top:
            edges.setdefault(key, set()).add(_maven_key(child))
        _tree_walk(child, scopes, edges, top=False)


def maven_test_only(module_files, deployed):
    """Keys of the artifacts that only test paths reach, in every deployed module.

    Each file is the verbose JSON tree of one module (`dependency:tree -Dverbose -DoutputType=json`):
    it holds every path to an artifact, also the ones Maven's mediation drops, but it does not expand
    a node it omits (a duplicate or a conflict loser). So the runtime set is closed over the
    dependencies an artifact has anywhere in the trees: an artifact declared with test scope that a
    compile, runtime or provided path also reaches (a Spring Boot starter that tests with logback,
    which spring-boot-starter-logging brings to every consumer), and everything it depends on, is a
    runtime dependency, not a test-only one. The deployed modules themselves are runtime too: one
    that another deployed module uses only in its tests is still in the SBOM.

    Known false negative: the closure is global, so an artifact that a runtime dependency excludes
    (`<exclusion>`) but that the same dependency brings in on a test path counts as runtime.

    Raises ValueError when a deployed artifactId has no tree.
    """
    missing = sorted(set(deployed) - {artifact_id for artifact_id, _ in module_files})
    if missing:
        raise ValueError(f"deployed module(s) without a dependency tree in the module list: {', '.join(missing)}")
    scopes, edges, runtime = {}, {}, set()
    for artifact_id, path in module_files:
        if artifact_id not in deployed:
            continue
        with open(path, encoding="utf-8") as fh:
            tree = json.load(fh)
        runtime.add(_maven_key(tree))
        _tree_walk(tree, scopes, edges)
    runtime |= {key for key, seen in scopes.items() if seen != {"test"}}
    pending = list(runtime)
    while pending:
        for child in edges.get(pending.pop(), ()):
            if child not in runtime:
                runtime.add(child)
                pending.append(child)
    return sorted(set(scopes) - runtime)


def _read_lines(path):
    with open(path, encoding="utf-8") as fh:
        return {line.strip() for line in fh if line.strip()}


def _read_keys(path):
    return {normalize_key(line) for line in _read_lines(path)}


def _read_module_list(path):
    module_files = []
    with open(path, encoding="utf-8") as fh:
        for number, line in enumerate(fh, 1):
            if not line.strip():
                continue
            artifact_id, sep, tree = line.rstrip("\n").partition("\t")
            if not sep or not artifact_id or not tree:
                raise ValueError(f"line {number} is not `<artifactId>\\t<file>`: {line.rstrip()!r}")
            module_files.append((artifact_id, tree))
    return module_files


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    p_norm = sub.add_parser("normalize")
    p_norm.add_argument("input")
    p_norm.add_argument("output")
    p_norm.add_argument("--version", required=True)
    p_norm.add_argument("--identity")
    p_norm.add_argument("--keep", help="file of `<key>@<version>` lines: the components the build tool resolves")
    p_check = sub.add_parser("check")
    p_check.add_argument("sbom")
    p_check.add_argument("--version", required=True)
    p_check.add_argument("--dev-only", required=True)
    p_check.add_argument("--root-purl", help="prefix the root component's purl must start with")
    p_check.add_argument("--expect-runtime", help="file of keys: the runtime dependencies the build tool resolves")
    p_mvn = sub.add_parser("maven-test-only")
    p_mvn.add_argument("module_list")
    p_mvn.add_argument("--deployed", required=True)
    args = parser.parse_args(argv)

    if args.command == "normalize":
        with open(args.input, encoding="utf-8") as fh:
            bom = json.load(fh)
        identity = json.loads(args.identity) if args.identity else None
        try:
            normalized = normalize(bom, args.version, identity, _read_lines(args.keep) if args.keep else None)
        except ValueError as error:
            print(f"{args.input}: {error}", file=sys.stderr)
            return 1
        with open(args.output, "w", encoding="utf-8") as fh:
            json.dump(normalized, fh, indent=2)
            fh.write("\n")
        return 0
    if args.command == "check":
        with open(args.sbom, encoding="utf-8") as fh:
            bom = json.load(fh)
        try:
            dev_only = _read_keys(args.dev_only)
            expect_runtime = _read_keys(args.expect_runtime) if args.expect_runtime else None
        except ValueError as error:
            print(f"{args.sbom}: {error}", file=sys.stderr)
            return 1
        problems = check(bom, args.version, dev_only, args.root_purl, expect_runtime)
        for problem in problems:
            print(f"{args.sbom}: {problem}", file=sys.stderr)
        return 1 if problems else 0
    try:
        keys = maven_test_only(_read_module_list(args.module_list), _read_lines(args.deployed))
    except ValueError as error:
        print(f"{args.module_list}: {error}", file=sys.stderr)
        return 1
    for key in keys:
        print(key)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
