#!/usr/bin/env python3
# Copyright the Operaton contributors.
# SPDX-License-Identifier: Apache-2.0
"""Helpers shared by the shell scripts in .github/scripts.

Only the Python standard library is used, so the scripts run on a plain runner and on a
developer machine alike.

Subcommands (all paths relative to the current directory, normally the repository root):

  manifest <ext> <key>          print a key of <ext>/extension.yml (lists comma-joined);
                                exit 3 when the key is missing
  manifest-check <ext>          validate <ext>/extension.yml; print one line per error
  manifest-at <ext> <ref> <key> print a key of <ext>/extension.yml at git object <ref> (lists
                                comma-joined; empty when absent), also under the key's name before
                                the operaton-starter schema (name, description, build)
  released-version <ext> [<ref>]
                                print the released version recorded in the manifest's
                                coordinates (at git object <ref>, default the work tree); exit 3
                                when the extension has not been released
  set-release-version <ext> <version>
                                record <version> as the released version: the `version` of every
                                entry in `coordinates` of extension.yml, and, for Maven, the
                                <version> of the extension's own <dependency> blocks and the
                                <artifactId>-<version>.jar names in its Markdown documentation
  pom-version <pom>             print project/version of a POM
  pom-property <pom> <name>     print a property of a POM
  compat-version <pom>          print the Operaton version pinned by a compatibility POM
  version <ext>                 print the version held by the extension's build file
                                (empty for build: go, whose version is its tag)
  version-at <ext> <ref>        the same, read from git object <ref>; exit 3 if no manifest
  set-version <ext> <version>   write <version> into the extension's POMs / package.json(+lock) /
                                pyproject.toml / Cargo.toml(+lock) / Directory.Build.props <Version> / the ETC_VERSION line of
                                operaton-etc.sh / the VERSION constant of src/Version.php (composer); nothing for go
  normalize <version>           stdin -> stdout with each whole occurrence of <version> replaced
                                by @VERSION@ (used to ignore release/snapshot version bumps)
  normalize-manifest <version>  normalize, on an extension.yml without its SCHEMA_ONLY_KEYS blocks
                                (a manifest that differs from a tag only there is no release change)

Both normalize and normalize-manifest also neutralize a GitHub blob/tree ref segment of THIS
repository's own URL (REPOSITORY_URL + ".../blob/<ref>/..." -> ".../blob/@REF@/...") so a
documentationUrl or POM <url> that only moved to a different branch name (e.g. blob/develop ->
blob/HEAD) is not itself a release-triggering change. Anchored to REPOSITORY_URL so a blob/tree
link into another project (e.g. an upstream Camunda 7 community extension this repo ports code
from) still counts as a real change if its ref moves.

The manifest is parsed with a small parser for its schema instead of PyYAML on purpose: YAML
would read `compatibility: [2.0, 2.10]` as floats and turn 2.10 into 2.1. The schema is flat
scalars, flow lists and block lists whose items are scalars or one-line flow mappings
(`- { type: maven, groupId: "...", artifactId: "..." }`). Its keys follow the entry schema of
operaton/operaton-starter's .operaton-starter.yml (the repository's .operaton-starter.yml includes
each extension.yml), plus this repository's own keys (since, status, and `property` in a
`technologies` entry, which operaton-starter ignores).
"""

import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

KINDS = {"plugins": "plugin", "connectors": "connector", "clients": "client-sdk"}
BUILDS = {"maven", "npm", "python", "go", "cargo", "dotnet", "bash", "composer", "ruby"}
CLIENT_BUILDS = BUILDS - {"maven"}  # and maven for the Java REST API client, clients/java-rest
# the coordinate type each build publishes (operaton-starter's coordinate types)
COORDINATE_TYPES = {"maven": "maven", "npm": "npm", "python": "pypi", "go": "go", "cargo": "crates", "dotnet": "nuget", "bash": "download", "composer": "composer", "ruby": "rubygems"}
STATUSES = {"incubating", "stable", "deprecated"}
MINOR_RE = re.compile(r"^[0-9]+\.[0-9]+$")
NAME_RE = re.compile(r"^[a-z0-9]+(-[a-z0-9]+)*$")
RELEASE_VERSION_RE = re.compile(r"^[0-9]+\.[0-9]+\.[0-9]+$")
REQUIRED_KEYS = ("id", "kind", "title", "shortDescription", "icon", "buildSystem", "compatibility", "since",
                 "status", "operatonVersion", "tags", "coordinates", "authors", "license",
                 "documentationUrl")
# keys a connector needs on top of REQUIRED_KEYS: what it adapts
CONNECTOR_KEYS = ("technologies",)
# keys that left the schema, with what replaces them
REMOVED_KEYS = {"requires": "the Operaton versions come from 'compatibility', a connector's adapted systems "
                            "from 'technologies'"}
# keys that only describe an extension for the catalog: no artifact ships them, and a change of what they
# describe (a pinned library version) changes a POM, which is a release change itself. So the release check
# (release-info.sh needs-release) always ignores them, not only for the schema change that moved them (#320:
# 'requires' left, 'technologies' arrived; its migration on `release` would otherwise release every extension)
SCHEMA_ONLY_KEYS = ("requires", "technologies")
SCHEMA_ONLY_RE = re.compile(r"^(?:" + "|".join(SCHEMA_ONLY_KEYS) + r"):.*\n(?:[ \t]+.*\n|[ \t]*\n)*", re.M)
TECHNOLOGY_VERSION_RE = re.compile(r"^[0-9]+\.[0-9]+$")
REPOSITORY_URL = "https://github.com/kthoms/operaton-extensions"
JAVA_GROUP_PREFIX = "io.github.kthoms.operaton"
# manifest kind -> <kind> in the Maven coordinates and module names
JAVA_KINDS = {"plugin": "plugin", "connector": "connector", "client-sdk": "client"}


def fail(msg, code=1):
    print(msg, file=sys.stderr)
    sys.exit(code)


# --------------------------------------------------------------------------- manifest

def _strip_comment(value):
    out, quote = [], None
    for i, ch in enumerate(value):
        if quote:
            if ch == quote:
                quote = None
        elif ch in "'\"":
            quote = ch
        elif ch == "#" and (i == 0 or value[i - 1] in " \t"):
            break
        out.append(ch)
    return "".join(out).rstrip()


def _unquote(value):
    value = value.strip()
    if len(value) >= 2 and value[0] == value[-1] and value[0] in "'\"":
        return value[1:-1]
    return value


def _split_flow(inner, where):
    """Split the inside of a flow list or mapping at commas outside quotes."""
    parts, buf, quote = [], [], None
    for ch in inner:
        if quote:
            if ch == quote:
                quote = None
        elif ch in "'\"":
            quote = ch
        elif ch == ",":
            parts.append("".join(buf).strip())
            buf = []
            continue
        elif ch in "{}[]":
            raise ValueError(f"{where}: nested flow collections are not part of the manifest schema")
        buf.append(ch)
    if quote:
        raise ValueError(f"{where}: unterminated quote")
    parts.append("".join(buf).strip())
    if parts == [""]:
        return []
    if "" in parts:
        raise ValueError(f"{where}: empty element in a flow collection")
    return parts


def _flow_mapping(value, where):
    if not value.endswith("}"):
        raise ValueError(f"{where}: unterminated flow mapping")
    mapping = {}
    for part in _split_flow(value[1:-1], where):
        m = re.match(r"^([A-Za-z0-9_.-]+)\s*:\s*(.*)$", part)
        if not m or not m.group(2).strip():
            raise ValueError(f"{where}: '{part}' is not 'key: value'")
        key = m.group(1)
        if key in mapping:
            raise ValueError(f"{where}: duplicate key '{key}'")
        value = _unquote(m.group(2))
        if "\\" in value or '"' in value:
            raise ValueError(f"{where}: '{key}' contains a backslash or a double quote, which the manifest schema "
                             f"does not support in a flow mapping")
        mapping[key] = value
    return mapping


def parse_manifest(path):
    """Parse the extension.yml schema: scalars, flow lists and block lists (of scalars or of
    one-line flow mappings)."""
    data, current_list = {}, None
    for lineno, raw in enumerate(Path(path).read_text(encoding="utf-8").splitlines(), 1):
        line = _strip_comment(raw.rstrip())
        if not line.strip() or line.strip() == "---":
            continue
        if line.lstrip().startswith("- ") or line.strip() == "-":
            if current_list is None:
                raise ValueError(f"{path}:{lineno}: list item without a key")
            item = line.strip()[1:].strip()
            if item.startswith("{"):
                data[current_list].append(_flow_mapping(item, f"{path}:{lineno}"))
            else:
                data[current_list].append(_unquote(item))
            continue
        if line[0] in " \t":
            raise ValueError(f"{path}:{lineno}: nested structures are not part of the manifest schema")
        m = re.match(r"^([A-Za-z0-9_.-]+)\s*:\s*(.*)$", line)
        if not m:
            raise ValueError(f"{path}:{lineno}: cannot parse line: {raw}")
        key, value = m.group(1), m.group(2).strip()
        if key in data:
            raise ValueError(f"{path}:{lineno}: duplicate key '{key}'")
        current_list = None
        if value == "":
            data[key] = []
            current_list = key
        elif value.startswith("["):
            if not value.endswith("]"):
                raise ValueError(f"{path}:{lineno}: unterminated flow list")
            data[key] = [_unquote(v) for v in _split_flow(value[1:-1], f"{path}:{lineno}")]
        elif value.startswith("{"):
            raise ValueError(f"{path}:{lineno}: a flow mapping is only allowed as a list item")
        else:
            data[key] = _unquote(value)
    return data


def manifest_path(ext):
    return Path(ext) / "extension.yml"


def load_manifest(ext):
    path = manifest_path(ext)
    if not path.is_file():
        fail(f"{ext}: extension.yml not found", 2)
    try:
        return parse_manifest(path)
    except ValueError as e:
        fail(str(e), 2)


def cmd_manifest(ext, key):
    data = load_manifest(ext)
    if key not in data:
        sys.exit(3)
    value = data[key]
    if isinstance(value, list) and any(isinstance(v, dict) for v in value):
        fail(f"{ext}: '{key}' is a list of mappings, not a value", 2)
    print(",".join(value) if isinstance(value, list) else value)


def manifest_errors(ext):
    path = manifest_path(ext)
    if not path.is_file():
        return [f"{path}: missing (every extension has a manifest)"]
    try:
        data = parse_manifest(path)
    except ValueError as e:
        return [str(e)]
    errors = []
    parts = Path(ext).parts
    kinds_folder, folder = (parts[-2], parts[-1]) if len(parts) >= 2 else ("", parts[-1])
    kind, build = data.get("kind"), data.get("buildSystem")
    for key in REQUIRED_KEYS + (CONNECTOR_KEYS if kind == "connector" else ()):
        if key not in data or data[key] in ("", []):
            errors.append(f"{path}: '{key}' is missing or empty")
    for key, reason in REMOVED_KEYS.items():
        if key in data:
            errors.append(f"{path}: '{key}' is no longer part of the manifest: {reason}")
    if kind and kind not in KINDS.values():
        errors.append(f"{path}: kind '{kind}' is not one of plugin, connector, client-sdk")
    elif kind and KINDS.get(kinds_folder) and KINDS[kinds_folder] != kind:
        errors.append(f"{path}: kind '{kind}' does not match folder '{kinds_folder}/' (expected '{KINDS[kinds_folder]}')")
    name = data.get("id")
    if name and name != folder:
        errors.append(f"{path}: id '{name}' must equal the folder name '{folder}'")
    if name and not NAME_RE.match(name):
        errors.append(f"{path}: id '{name}' is not lower-case kebab-case")
    if build and build not in BUILDS:
        errors.append(f"{path}: buildSystem '{build}' is not one of {', '.join(sorted(BUILDS))}")
    elif build and kind in ("plugin", "connector") and build != "maven":
        errors.append(f"{path}: a {kind} is built with maven, not '{build}'")
    elif build and kind == "client-sdk" and build not in (CLIENT_BUILDS if folder != "java-rest" else {"maven"}):
        expected = "maven" if folder == "java-rest" else "npm, python, go, cargo, dotnet, bash, composer or ruby"
        errors.append(f"{path}: the client {folder} is built with {expected}, not '{build}'")
    compat = data.get("compatibility")
    if compat not in (None, "", []):
        if not isinstance(compat, list):
            errors.append(f"{path}: compatibility must be a list of Operaton minors, e.g. [2.1, 2.2]")
        else:
            for minor in compat:
                if not MINOR_RE.match(minor):
                    errors.append(f"{path}: compatibility entry '{minor}' is not a minor version (x.y)")
                elif int(minor.split(".")[0]) < 2 and not (kinds_folder == "clients" and folder.endswith("-rest")):
                    errors.append(f"{path}: compatibility entry '{minor}': only the REST API clients (clients/*-rest) "
                                  f"support Operaton below 2.0 (SCOPE-4)")
            if len(set(compat)) != len(compat):
                errors.append(f"{path}: compatibility lists a minor twice")
    since = data.get("since")
    if since and not (isinstance(since, str) and MINOR_RE.match(since)):
        errors.append(f"{path}: since '{since}' is not a minor version (x.y)")
    errors.extend(_starter_errors(path, Path(ext), data))
    if not errors:
        errors.extend(_doc_errors(ext, data))
    for key, value in data.items():
        values = value if isinstance(value, list) else [value]
        values = [x for v in values for x in (v.values() if isinstance(v, dict) else [v])]
        if any("TODO" in v for v in values):
            errors.append(f"{path}: '{key}' still contains a TODO placeholder")
    status = data.get("status")
    if status and status not in STATUSES:
        errors.append(f"{path}: status '{status}' is not one of {', '.join(sorted(STATUSES))}")
    return errors


def _starter_errors(path, ext, data):
    """The operaton-starter keys: well-formed and consistent with the rest of the manifest."""
    errors = []
    for key in ("id", "kind", "title", "shortDescription", "icon", "buildSystem", "since", "status",
                "operatonVersion", "license", "documentationUrl"):
        if isinstance(data.get(key), list):
            errors.append(f"{path}: '{key}' must be a single value")
    for key in ("compatibility", "tags", "coordinates", "authors", "technologies"):
        if key in data and not isinstance(data[key], list):
            errors.append(f"{path}: '{key}' must be a list")
    if errors:
        return errors
    compat = data.get("compatibility") or []
    if compat and all(MINOR_RE.match(m) for m in compat):
        minors = sorted(compat, key=lambda v: [int(x) for x in v.split(".")])
        if data.get("operatonVersion") and data["operatonVersion"] != minors[-1]:
            errors.append(f"{path}: operatonVersion '{data['operatonVersion']}' must be the newest "
                          f"compatibility minor '{minors[-1]}'")
    expected_url = f"{REPOSITORY_URL}/blob/HEAD/{ext.as_posix()}/README.md"
    if data.get("documentationUrl") and data["documentationUrl"] != expected_url:
        errors.append(f"{path}: documentationUrl must be {expected_url}")
    for i, tag in enumerate(data.get("tags") or [], 1):
        if not isinstance(tag, dict) or set(tag) != {"label", "category"}:
            errors.append(f"{path}: tags entry {i} must be {{ label: ..., category: ... }}")
    labels = {t.get("label") for t in (data.get("tags") or []) if isinstance(t, dict)}
    if data.get("status") in STATUSES and (data["status"] == "incubating") != ("Incubating" in labels):
        errors.append(f"{path}: the 'Incubating' tag must be present exactly when status is incubating")
    for i, author in enumerate(data.get("authors") or [], 1):
        if not isinstance(author, dict) or not author.get("name") or set(author) - {"name", "url"}:
            errors.append(f"{path}: authors entry {i} must be {{ name: ..., url: ... }}")
    errors.extend(_technology_errors(path, ext, data.get("technologies") or []))
    build, kind, name = data.get("buildSystem"), data.get("kind"), data.get("id")
    java_kind = JAVA_KINDS.get(kind)  # the <kind> of the Maven coordinates
    versions = set()
    for i, c in enumerate(data.get("coordinates") or [], 1):
        where = f"{path}: coordinates entry {i}"
        if not isinstance(c, dict):
            errors.append(f"{where} must be a mapping")
            continue
        ctype = c.get("type")
        if build in COORDINATE_TYPES and ctype != COORDINATE_TYPES[build]:
            errors.append(f"{where}: type '{ctype}' must be '{COORDINATE_TYPES[build]}' for buildSystem {build}")
        if ctype == "maven":
            allowed = {"type", "groupId", "artifactId", "label", "version"}
            if not c.get("groupId") or not c.get("artifactId"):
                errors.append(f"{where}: a maven coordinate needs groupId and artifactId")
            elif java_kind and name:
                group = f"{JAVA_GROUP_PREFIX}.{java_kind}.{name}"
                if c["groupId"] != group:
                    errors.append(f"{where}: groupId must be {group}")
                if not (c["artifactId"] == f"{name}-{java_kind}" or c["artifactId"].startswith(f"{name}-{java_kind}-")):
                    errors.append(f"{where}: artifactId must be {name}-{java_kind} or {name}-{java_kind}-<suffix>")
        else:
            allowed = {"type", "name", "label", "version"}
            if not c.get("name"):
                errors.append(f"{where}: a {ctype} coordinate needs a name")
        if set(c) - allowed:
            errors.append(f"{where}: unknown keys {', '.join(sorted(set(c) - allowed))}")
        if "version" in c and not RELEASE_VERSION_RE.match(c["version"]):
            errors.append(f"{where}: version '{c['version']}' is not a release version (x.y.z)")
        versions.add(c.get("version"))
    if len(versions) > 1:
        errors.append(f"{path}: all coordinates carry the same released version, or none (not released yet)")
    if build == "maven" and java_kind and name and ext.is_dir():
        published = set(_published_maven_modules(ext, name, java_kind))
        declared = {c.get("artifactId") for c in data.get("coordinates") or [] if isinstance(c, dict)}
        for artifact in sorted(published - declared):
            errors.append(f"{path}: the published module {artifact} has no maven coordinate")
        for artifact in sorted(declared - published - {None}):
            errors.append(f"{path}: coordinate {artifact} is not a published module of {ext.as_posix()}")
    return errors


def _technology_errors(path, ext, technologies):
    """`technologies`: `{ name, version?, property? }` mappings. A version is the major.minor of the Maven
    property `property` in the extension's POMs (its own, its modules', not the example's), so it cannot
    drift from the build; an entry without a version names a system or protocol on its own."""
    errors, poms = [], None
    for i, t in enumerate(technologies, 1):
        where = f"{path}: technologies entry {i}"
        if not isinstance(t, dict):
            errors.append(f"{where} must be {{ name: ..., version: ..., property: ... }}")
            continue
        if set(t) - {"name", "version", "property"}:
            errors.append(f"{where}: unknown keys {', '.join(sorted(set(t) - {'name', 'version', 'property'}))}")
        if not t.get("name"):
            errors.append(f"{where} needs a name")
        version, prop = t.get("version"), t.get("property")
        if bool(version) != bool(prop):
            errors.append(f"{where}: version and property go together (the property of the POM that pins it)")
            continue
        if not version:
            continue
        if not TECHNOLOGY_VERSION_RE.match(version):
            errors.append(f"{where}: version '{version}' is not major.minor (x.y)")
            continue
        if poms is None:
            poms = _extension_poms(ext)
        values = {v for v in (pom_property(p, prop) for p in poms) if v is not None}
        if not values:
            errors.append(f"{where}: property '{prop}' is not set in any POM of {ext.as_posix()}")
        elif len(values) > 1:
            errors.append(f"{where}: property '{prop}' has different values in the POMs of {ext.as_posix()}: "
                          f"{', '.join(sorted(values))}")
        else:
            actual = ".".join(re.findall(r"[0-9]+", values.pop())[:2])
            if actual != version:
                errors.append(f"{where}: version '{version}' must be '{actual}' (major.minor of {prop})")
    return errors


def _extension_poms(ext):
    """The extension's own POM and its modules' POMs, not the example's."""
    return [p for p in [ext / "pom.xml", *sorted(ext.glob("*/pom.xml"))]
            if p.is_file() and p.parent.name != "example"]


def _published_maven_modules(ext, name, kind):
    """The modules of a Java extension that are deployed: <name>-<kind>[-suffix]/pom.xml that is not
    a pom-packaged aggregator and does not skip the deploy."""
    for pom in sorted(ext.glob(f"{name}-{kind}*/pom.xml")):
        folder = pom.parent.name
        if folder != f"{name}-{kind}" and not folder.startswith(f"{name}-{kind}-"):
            continue
        text = pom.read_text(encoding="utf-8")
        if re.search(r"<packaging>\s*pom\s*</packaging>", text) or \
                re.search(r"<maven\.deploy\.skip>\s*true\s*</maven\.deploy\.skip>", text):
            continue
        yield folder


# keys of the manifest schema before it followed operaton-starter's entry schema
OLD_KEYS = {"id": "name", "shortDescription": "description", "buildSystem": "build"}


def manifest_at(ext, ref):
    """The manifest of <ext> at git object <ref>, parsed; fails (exit 2) when there is none."""
    import subprocess
    import tempfile
    r = subprocess.run(["git", "show", f"{ref}:{Path(ext).as_posix()}/extension.yml"], capture_output=True)
    if r.returncode != 0:
        fail(f"{ext}: no extension.yml at {ref}", 2)
    with tempfile.NamedTemporaryFile("wb", suffix=".yml", delete=False) as f:
        f.write(r.stdout)
    try:
        return parse_manifest(f.name)
    except ValueError as e:
        fail(str(e), 2)
    finally:
        Path(f.name).unlink()


def cmd_manifest_at(ext, ref, key):
    """Print a key of the manifest at <ref>, read under its earlier name too (name, description,
    build) and with kind client read as client-sdk, so a manifest from before the schema change
    compares equal; empty when the key is absent."""
    data = manifest_at(ext, ref)
    value = data.get(key, data.get(OLD_KEYS.get(key, key), ""))
    if key == "kind" and value == "client":
        value = "client-sdk"
    if isinstance(value, list) and any(isinstance(v, dict) for v in value):
        fail(f"{ext}: '{key}' is a list of mappings, not a value", 2)
    print(",".join(value) if isinstance(value, list) else value)


def released_version(ext, ref=None):
    """The released version recorded in the coordinates (of the work tree, or of git object <ref>);
    None when not released yet."""
    if ref is None:
        data = load_manifest(ext)
    else:
        data = manifest_at(ext, ref)
        if "coordinates" not in data:
            return None  # a manifest from before the install coordinates: nothing recorded
    coordinates = data.get("coordinates")
    if not isinstance(coordinates, list) or not coordinates:
        fail(f"{ext}: extension.yml has no coordinates", 2)
    versions = {c.get("version") for c in coordinates if isinstance(c, dict)}
    if len(versions) != 1:
        fail(f"{ext}: the coordinates do not share one version: run manifest-check", 2)
    return versions.pop()


def _set_coordinate_versions(path, version):
    """Rewrite the coordinate lines of extension.yml with `version: "<version>"`, keeping the rest
    of the file (comments, order, quoting) as it is."""
    lines = path.read_text(encoding="utf-8").split("\n")
    out, in_coordinates, changed = [], False, 0
    for line in lines:
        if re.match(r"^[A-Za-z0-9_.-]+\s*:", line):
            in_coordinates = line.split(":", 1)[0].strip() == "coordinates"
        elif in_coordinates and line.lstrip().startswith("- {"):
            indent = line[: len(line) - len(line.lstrip())]
            item = _strip_comment(line.strip()[1:]).strip()
            if item != line.strip()[1:].strip():
                fail(f"{path}: a coordinate line carries a comment, which recording the version would drop: "
                     f"move it to a line of its own", 2)
            mapping = _flow_mapping(item, str(path))
            mapping["version"] = version
            body = ", ".join(f"{k}: {_yaml_scalar(k, v)}" for k, v in mapping.items())
            line = f"{indent}- {{ {body} }}"
            changed += 1
        out.append(line)
    if not changed:
        fail(f"{path}: no coordinates to record the version in", 2)
    path.write_text("\n".join(out), encoding="utf-8")
    return changed


def _yaml_scalar(key, value):
    if key == "type" or re.match(r"^[A-Za-z][A-Za-z0-9-]*$", value):
        return value
    return '"' + value.replace('"', '\\"') + '"'


DOC_VERSION_RE = re.compile(r"^(?:VERSION|[0-9]+\.[0-9]+\.[0-9]+(?:-SNAPSHOT)?)$")


def _doc_errors(ext, data):
    """Maven: every <dependency> block of the extension's own groupId in its Markdown files carries
    <version>VERSION</version> (not released yet) or a version, and there is at least one, so the
    release can record the released version in the install snippets."""
    if data.get("buildSystem") != "maven" or not isinstance(data.get("coordinates"), list):
        return []
    if not all(isinstance(c, dict) and c.get("groupId") for c in data["coordinates"]):
        return []
    try:
        count = _set_doc_versions(ext, data, None, write=False)
    except ValueError as e:
        return [str(e)]
    if count == 0:
        return [f"{ext}: no <dependency> block of {', '.join(sorted({c['groupId'] for c in data['coordinates']}))} "
                f"with a <version> in its Markdown documentation: the README's install section is missing it"]
    return []


def _set_doc_versions(ext, data, version, write=True):
    """Maven: <version> of the extension's own <dependency> blocks and <artifactId>-<v>.jar names in
    the extension's Markdown files (CHANGELOG.md excluded). Returns the number of replacements.
    Raises ValueError when such a block's <version> holds anything but VERSION or a version.
    version None checks only."""
    artifacts = [(c["groupId"], c["artifactId"]) for c in data["coordinates"] if c.get("type") == "maven"]
    groups = {g for g, _ in artifacts}
    version_token = r"(?:VERSION|[0-9]+\.[0-9]+\.[0-9]+(?:-SNAPSHOT)?)"
    dependency = re.compile(r"<dependency>.*?</dependency>", re.S)
    total = 0
    for md in sorted(Path(ext).rglob("*.md")):
        if md.name == "CHANGELOG.md" or any(p in ("node_modules", "target") for p in md.parts):
            continue
        text = original = md.read_text(encoding="utf-8")

        def fix_block(m):
            nonlocal total
            block = m.group(0)
            g = re.search(r"<groupId>\s*([^<\s]+)\s*</groupId>", block)
            if not g or g.group(1) not in groups:
                return block
            for v in re.findall(r"<version>(.*?)</version>", block, re.S):
                if not DOC_VERSION_RE.match(v.strip()):
                    raise ValueError(f"{md.as_posix()}: <version>{v}</version> in a <dependency> block of "
                                     f"{g.group(1)} is neither VERSION nor a version")
            if re.search(r"<version>(?:(?!</version>).)*<version>", block, re.S):
                raise ValueError(f"{md.as_posix()}: nested <version> in a <dependency> block of {g.group(1)}")
            if version is None:
                n = len(re.findall(r"<version>.*?</version>", block, re.S))
                total += n
                return block
            new, n = re.subn(r"<version>\s*[^<]*</version>", f"<version>{version}</version>", block)
            total += n
            return new

        text = dependency.sub(fix_block, text)
        for _, artifact in artifacts if version is not None else []:
            text, n = re.subn(r"\b" + re.escape(artifact) + "-" + version_token + r"\.jar\b",
                              f"{artifact}-{version}.jar", text)
            total += n
        if text != original and write:
            md.write_text(text, encoding="utf-8")
            print(md.as_posix())
    return total


def set_release_version(ext, version):
    if not RELEASE_VERSION_RE.match(version):
        fail(f"{ext}: '{version}' is not a release version (x.y.z)", 2)
    errors = manifest_errors(ext)
    if errors:
        fail("\n".join(errors), 2)
    data = load_manifest(ext)
    # manifest_errors checked the documentation too, so a failure has left every file as it was
    path = manifest_path(ext)
    _set_coordinate_versions(path, version)
    print(path.as_posix())
    if data["buildSystem"] == "maven":
        _set_doc_versions(ext, data, version)
    errors = manifest_errors(ext)
    if errors:
        fail("\n".join(errors), 2)


def cmd_manifest_check(ext):
    errors = manifest_errors(ext)
    for e in errors:
        print(e)
    sys.exit(1 if errors else 0)


# --------------------------------------------------------------------------- POM

def _local(tag):
    return tag.rsplit("}", 1)[-1]


def _child(elem, name):
    for c in elem:
        if _local(c.tag) == name:
            return c
    return None


def _pom_root(pom):
    try:
        return ET.parse(pom).getroot()
    except (ET.ParseError, OSError) as e:
        fail(f"{pom}: cannot read POM: {e}", 2)


def pom_property(pom, name):
    props = _child(_pom_root(pom), "properties")
    if props is not None:
        p = _child(props, name)
        if p is not None and p.text:
            return p.text.strip()
    return None


def pom_version(pom):
    root = _pom_root(pom)
    v = _child(root, "version")
    if v is None:
        parent = _child(root, "parent")
        v = _child(parent, "version") if parent is not None else None
    return v.text.strip() if v is not None and v.text else None


def compat_version(pom):
    version = pom_property(pom, "operaton.version")
    if not version:
        dm = _child(_pom_root(pom), "dependencyManagement")
        deps = _child(dm, "dependencies") if dm is not None else None
        for d in (deps if deps is not None else []):
            a = _child(d, "artifactId")
            if a is not None and (a.text or "").strip() == "operaton-bom":
                v = _child(d, "version")
                version = (v.text or "").strip() if v is not None else None
    if not version or version.startswith("${"):
        fail(f"{pom}: no pinned Operaton version (property operaton.version or operaton-bom version)", 2)
    return version


# --------------------------------------------------------------------------- versions

def _toml_section_version(text, section):
    in_section = False
    for line in text.splitlines():
        s = line.strip()
        if s.startswith("["):
            in_section = s == f"[{section}]"
            continue
        if in_section:
            m = re.match(r'^version\s*=\s*["\']([^"\']+)["\']', s)
            if m:
                return m.group(1)
    return None


def _toml_section_set_version(text, section, version):
    out, in_section, done = [], False, False
    for line in text.splitlines(keepends=True):
        s = line.strip()
        if s.startswith("["):
            in_section = s == f"[{section}]"
        elif in_section and not done and re.match(r'^version\s*=', s):
            line = re.sub(r'(version\s*=\s*)(["\'])[^"\']*\2', lambda m: f"{m.group(1)}{m.group(2)}{version}{m.group(2)}", line, count=1)
            done = True
        out.append(line)
    if not done:
        return None
    return "".join(out)


_DOTNET_VERSION_RE = re.compile(r"(<Version>)\s*([^<\s]+)\s*(</Version>)")
# bash: the whole line ETC_VERSION="<version>" at column 0 of operaton-etc.sh
_BASH_VERSION_RE = re.compile(r'^(ETC_VERSION=")([^"\n]*)(")[ \t]*$', re.M)
# ruby: the whole line  VERSION = "<version>"  (module-indented) of lib/operaton/external_task_client/version.rb
_RUBY_VERSION_RE = re.compile(r'^(\s*VERSION = ")([^"\n]*)(")[ \t]*$', re.M)
_RUBY_VERSION_FILE = "lib/operaton/external_task_client/version.rb"
# ruby: the lines of the gem itself in a Gemfile.lock: "    operaton-external-task-client (0.1.0.pre)" (PATH specs) and the
# same with two spaces in the CHECKSUMS section (a path gem carries no checksum)
_RUBY_LOCK_PATH_RE = re.compile(r"^( {4}operaton-external-task-client \()[^)\n]*(\))$", re.M)
_RUBY_LOCK_CHECKSUM_RE = re.compile(r"^( {2}operaton-external-task-client \()[^)\n]*(\))$", re.M)
# composer: the constant VERSION of src/Version.php (composer.json carries no version: Packagist reads the tag)
_PHP_VERSION_RE = re.compile(r"^([ \t]*public const VERSION = ')([^'\n]*)(';)[ \t]*$", re.M)


def build_of(ext):
    data = load_manifest(ext)
    build = data.get("buildSystem")
    if build not in BUILDS:
        fail(f"{ext}: extension.yml has no valid 'buildSystem'", 2)
    return build


def project_version(ext):
    build = build_of(ext)
    ext = Path(ext)
    if build == "maven":
        return pom_version(ext / "pom.xml")
    if build == "npm":
        return json.loads((ext / "package.json").read_text(encoding="utf-8")).get("version")
    if build == "python":
        return _toml_section_version((ext / "pyproject.toml").read_text(encoding="utf-8"), "project")
    if build == "cargo":
        return _toml_section_version((ext / "Cargo.toml").read_text(encoding="utf-8"), "package")
    if build == "dotnet":
        m = _DOTNET_VERSION_RE.search((ext / "Directory.Build.props").read_text(encoding="utf-8"))
        return m.group(2) if m else None
    if build == "bash":
        m = _BASH_VERSION_RE.search((ext / "operaton-etc.sh").read_text(encoding="utf-8"))
        return m.group(2) if m else None
    if build == "ruby":
        ms = _RUBY_VERSION_RE.findall((ext / _RUBY_VERSION_FILE).read_text(encoding="utf-8"))
        if len(ms) != 1:
            fail(f'{ext / _RUBY_VERSION_FILE}: expected exactly one VERSION = "..." line, found {len(ms)}', 2)
        return ms[0][1]
    if build == "composer":
        f = ext / "src" / "Version.php"
        if not f.is_file():
            fail(f"{f}: not found (the composer build keeps its version in the constant VERSION of src/Version.php)", 2)
        m = _PHP_VERSION_RE.search(f.read_text(encoding="utf-8"))
        return m.group(2) if m else None
    return ""  # go: the version is the tag


def project_version_at(ext, ref):
    """Like project_version, but reads the files from git object <ref> instead of the work tree."""
    import subprocess
    import tempfile

    def show(rel):
        r = subprocess.run(["git", "show", f"{ref}:{ext}/{rel}"], capture_output=True)
        return r.stdout if r.returncode == 0 else None

    with tempfile.TemporaryDirectory() as tmp:
        target = Path(tmp) / ext
        target.mkdir(parents=True)
        for rel in ("extension.yml", "pom.xml", "package.json", "pyproject.toml", "Cargo.toml", "Directory.Build.props", "operaton-etc.sh", "src/Version.php"):
            content = show(rel)
            if content is not None:
                (target / rel).parent.mkdir(parents=True, exist_ok=True)
                (target / rel).write_bytes(content)
        content = show(_RUBY_VERSION_FILE)
        if content is not None:
            (target / _RUBY_VERSION_FILE).parent.mkdir(parents=True, exist_ok=True)
            (target / _RUBY_VERSION_FILE).write_bytes(content)
        if not (target / "extension.yml").is_file():
            return None
        import os
        cwd = os.getcwd()
        os.chdir(tmp)
        try:
            return project_version(ext)
        finally:
            os.chdir(cwd)


_TOP_LEVEL_SECTIONS = re.compile(r"<(properties|dependencies|dependencyManagement|build|profiles|modules|reporting)\b")


def _maven_poms(ext):
    for pom in sorted(Path(ext).rglob("pom.xml")):
        if not any(part in ("target", "node_modules") for part in pom.relative_to(ext).parts):
            yield pom


def set_maven_version(ext, version):
    """Set the version of a Java extension in all its POMs, like versions:set but confined to the
    extension: the aggregator's own version, the <parent> version of every POM whose parent is the
    aggregator or one of its modules, a module's own explicit version and literal versions of
    dependencies on the extension's own artifacts. parent/ and the root POM are never touched."""
    aggregator = Path(ext) / "pom.xml"
    old = pom_version(aggregator)
    if not old:
        fail(f"{aggregator}: no version", 2)
    artifacts = set()
    for pom in _maven_poms(ext):
        a = _child(_pom_root(pom), "artifactId")
        if a is not None and a.text:
            artifacts.add(a.text.strip())
    old_tag = f"<version>{old}</version>"
    new_tag = f"<version>{version}</version>"
    for pom in _maven_poms(ext):
        text = pom.read_text(encoding="utf-8")
        original = text

        def fix_parent(m):
            block = m.group(0)
            aid = re.search(r"<artifactId>\s*([^<\s]+)\s*</artifactId>", block)
            if aid and aid.group(1) in artifacts:
                block = block.replace(old_tag, new_tag)
            return block

        text = re.sub(r"<parent>.*?</parent>", fix_parent, text, count=1, flags=re.S)
        # the project's own <version>: the first one after </parent> (or <project>), before any section
        start = text.find("</parent>")
        start = start + len("</parent>") if start >= 0 else text.find("<project")
        section = _TOP_LEVEL_SECTIONS.search(text, start)
        end = section.start() if section else len(text)
        pos = text.find(old_tag, start, end)
        if pos >= 0:
            text = text[:pos] + new_tag + text[pos + len(old_tag):]

        def fix_dependency(m):
            block = m.group(0)
            aid = re.search(r"<artifactId>\s*([^<\s]+)\s*</artifactId>", block)
            if aid and aid.group(1) in artifacts:
                block = block.replace(old_tag, new_tag)
            return block

        text = re.sub(r"<dependency>.*?</dependency>", fix_dependency, text, flags=re.S)
        if text != original:
            pom.write_text(text, encoding="utf-8")
    if pom_version(aggregator) != version:
        fail(f"{aggregator}: could not set the version to {version}", 2)


def set_version(ext, version):
    build = build_of(ext)
    ext = Path(ext)
    if build == "maven":
        set_maven_version(ext, version)
    elif build == "npm":
        for name in ("package.json", "package-lock.json"):
            f = ext / name
            if not f.is_file():
                continue
            data = json.loads(f.read_text(encoding="utf-8"))
            data["version"] = version
            if name == "package-lock.json" and "" in data.get("packages", {}):
                data["packages"][""]["version"] = version
            f.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    elif build in ("python", "cargo"):
        f = ext / ("pyproject.toml" if build == "python" else "Cargo.toml")
        section = "project" if build == "python" else "package"
        text = _toml_section_set_version(f.read_text(encoding="utf-8"), section, version)
        if text is None:
            fail(f"{f}: no version in [{section}]", 2)
        f.write_text(text, encoding="utf-8")
        if build == "cargo":
            lock = ext / "Cargo.lock"
            if lock.is_file():
                crate = None
                m = re.search(r'^\[package\][^\[]*?^name\s*=\s*"([^"]+)"', f.read_text(encoding="utf-8"), re.M | re.S)
                crate = m.group(1) if m else None
                if crate:
                    text = re.sub(r'(\[\[package\]\]\nname = "' + re.escape(crate) + r'"\nversion = ")[^"]*(")',
                                  lambda mm: mm.group(1) + version + mm.group(2), lock.read_text(encoding="utf-8"))
                    lock.write_text(text, encoding="utf-8")
    elif build == "dotnet":
        f = ext / "Directory.Build.props"
        text, n = _DOTNET_VERSION_RE.subn(lambda m: f"{m.group(1)}{version}{m.group(3)}", f.read_text(encoding="utf-8"), count=1)
        if n != 1:
            fail(f"{f}: no <Version>", 2)
        f.write_text(text, encoding="utf-8")
    elif build == "bash":
        f = ext / "operaton-etc.sh"
        text, n = _BASH_VERSION_RE.subn(lambda m: f'{m.group(1)}{version}{m.group(3)}', f.read_text(encoding="utf-8"))
        if n != 1:
            fail(f'{f}: expected exactly one ETC_VERSION="..." line, found {n}', 2)
        f.write_text(text, encoding="utf-8")
    elif build == "ruby":
        f = ext / _RUBY_VERSION_FILE
        text, n = _RUBY_VERSION_RE.subn(lambda m: f'{m.group(1)}{version}{m.group(3)}', f.read_text(encoding="utf-8"))
        if n != 1:
            fail(f'{f}: expected exactly one VERSION = "..." line, found {n}', 2)
        f.write_text(text, encoding="utf-8")
        # the gem's own entry in its lock files (the PATH section Bundler writes for `gemspec` / `path:`)
        for lock in (ext / "Gemfile.lock", ext / "example" / "Gemfile.lock"):
            if lock.is_file():
                text = lock.read_text(encoding="utf-8")
                text, path_n = _RUBY_LOCK_PATH_RE.subn(lambda m: f"{m.group(1)}{version}{m.group(2)}", text)
                if path_n != 1:
                    fail(f"{lock}: expected exactly one '    operaton-external-task-client (<version>)' line in the PATH specs, found {path_n}", 2)
                text, sum_n = _RUBY_LOCK_CHECKSUM_RE.subn(lambda m: f"{m.group(1)}{version}{m.group(2)}", text)
                has_checksums = re.search(r"^CHECKSUMS$", text, re.M) is not None
                if sum_n != (1 if has_checksums else 0):
                    fail(f"{lock}: expected exactly one '  operaton-external-task-client (<version>)' line in the CHECKSUMS section"
                         f" (the file has {'a' if has_checksums else 'no'} CHECKSUMS section), found {sum_n}", 2)
                lock.write_text(text, encoding="utf-8")
    elif build == "composer":
        f = ext / "src" / "Version.php"
        text, n = _PHP_VERSION_RE.subn(lambda m: f"{m.group(1)}{version}{m.group(3)}", f.read_text(encoding="utf-8"))
        if n != 1:
            fail(f"{f}: expected exactly one \"public const VERSION = '...';\" line, found {n}", 2)
        f.write_text(text, encoding="utf-8")
    elif build == "go":
        pass  # nothing to write: the tag is the version
    else:
        fail(f"{ext}: unknown build '{build}'", 2)


def main(argv):
    if not argv:
        fail(__doc__)
    cmd, args = argv[0], argv[1:]
    if cmd == "manifest" and len(args) == 2:
        cmd_manifest(*args)
    elif cmd == "manifest-check" and len(args) == 1:
        cmd_manifest_check(args[0])
    elif cmd == "manifest-at" and len(args) == 3:
        cmd_manifest_at(*args)
    elif cmd == "released-version" and len(args) in (1, 2):
        v = released_version(*args)
        if v is None:
            sys.exit(3)
        print(v)
    elif cmd == "set-release-version" and len(args) == 2:
        set_release_version(*args)
    elif cmd == "pom-version" and len(args) == 1:
        v = pom_version(args[0])
        if not v:
            fail(f"{args[0]}: no version", 2)
        print(v)
    elif cmd == "pom-property" and len(args) == 2:
        v = pom_property(*args)
        if v is None:
            sys.exit(3)
        print(v)
    elif cmd == "compat-version" and len(args) == 1:
        print(compat_version(args[0]))
    elif cmd == "version" and len(args) == 1:
        v = project_version(args[0])
        if v is None:
            fail(f"{args[0]}: no version found in the build file", 2)
        print(v)
    elif cmd == "version-at" and len(args) == 2:
        v = project_version_at(*args)
        if v is None:
            sys.exit(3)
        print(v)
    elif cmd == "set-version" and len(args) == 2:
        set_version(*args)
    elif cmd in ("normalize", "normalize-manifest") and len(args) == 1:
        text = sys.stdin.read()
        if cmd == "normalize-manifest":
            if text and not text.endswith("\n"):
                text += "\n"
            text = SCHEMA_ONLY_RE.sub("", text)
        # a blob/tree ref (branch, tag or HEAD) of THIS repo moving is not a release-triggering
        # change; anchored to REPOSITORY_URL so a link into another project (e.g. an upstream
        # Camunda 7 community extension) is not masked the same way
        text = re.sub(re.escape(REPOSITORY_URL) + r"(/(?:blob|tree)/)[^/\s\"']+(/)", REPOSITORY_URL + r"\1@REF@\2", text)
        if args[0]:
            # whole version strings only: 1.0.0 must not match inside 11.0.0 or 1.0.0-SNAPSHOT
            text = re.sub(r"(?<![0-9A-Za-z.+-])" + re.escape(args[0]) + r"(?![0-9A-Za-z.+-])", "@VERSION@", text)
        sys.stdout.write(text)
    else:
        fail(__doc__)


if __name__ == "__main__":
    main(sys.argv[1:])
