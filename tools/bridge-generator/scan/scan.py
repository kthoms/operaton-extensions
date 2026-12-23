#!/usr/bin/env python3
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""List the foreign engine members a set of extension jars references.

Usage: scan.py [--prefix org/cibseven] [--prefix org/camunda] <jar>...

For every class in the given jars, the constant pool is read with `javap -v` (from the running JDK)
and every reference to a type, method or field of a foreign package (default prefixes org/cibseven and
org/camunda) that none of the given jars defines is printed, one per line, sorted and unique:

    org.cibseven.bpm.engine.delegate.DelegateExecution
    org.cibseven.bpm.engine.delegate.DelegateExecution#getVariable(Ljava/lang/String;)Ljava/lang/Object;
    org.cibseven.bpm.engine.impl.ProcessEngineImpl#FIELD processEngineConfiguration:Lorg/...;

A line without '#' is a referenced type (class literal, cast, instanceof, supertype, new, or a type in
the descriptor or generic signature of a declared or referenced member); a line
with '#' is a method or field reference with its JVM descriptor. Exits 1 if a jar cannot be read or
javap fails; nothing is printed then.
"""
import re
import subprocess
import sys
import zipfile

CLASS_REF = re.compile(r"= Class\s+#\d+\s+// (\S+)")
DESCRIPTOR = re.compile(r"^\s*(?:descriptor|Signature): (?:#\d+\s+// )?(\S+)")
TYPE_IN_DESCRIPTOR = re.compile(r"L([\w/$]+)[;<]")
MEMBER_REF = re.compile(r"= (Fieldref|Methodref|InterfaceMethodref)\s+\S+\s+// (\S+?)\.(\S+?):(\S+)$")
BATCH = 200


def parse_args(argv):
    prefixes, jars = [], []
    i = 0
    while i < len(argv):
        if argv[i] == "--prefix":
            if i + 1 >= len(argv):
                raise SystemExit("error: --prefix needs a value (an internal package prefix such as org/cibseven)")
            prefixes.append(argv[i + 1].replace(".", "/").rstrip("/") + "/")
            i += 2
        elif argv[i].startswith("-"):
            raise SystemExit("error: unknown option " + argv[i] + "\n" + __doc__)
        else:
            jars.append(argv[i])
            i += 1
    if not jars:
        raise SystemExit("error: no jar given\n" + __doc__)
    return prefixes or ["org/cibseven/", "org/camunda/"], jars


def element_type(internal):
    """Strip array brackets and the L...; wrapper of a constant-pool class entry."""
    name = internal.strip('"')
    name = re.sub(r"^\[+", "", name)
    if name.startswith("L") and name.endswith(";"):
        name = name[1:-1]
    return name


def classes_of(jar):
    with zipfile.ZipFile(jar) as z:
        return sorted(
            n[: -len(".class")]
            for n in z.namelist()
            if n.endswith(".class")
            and not n.startswith("META-INF/")
            and not n.endswith(("module-info.class", "package-info.class"))
        )


def scan(jar, own, own_set, prefixes):
    out = set()
    for i in range(0, len(own), BATCH):
        batch = [c.replace("/", ".") for c in own[i : i + BATCH]]
        p = subprocess.run(["javap", "-v", "-p", "-cp", jar] + batch, capture_output=True, text=True)
        if p.returncode != 0:
            raise SystemExit("error: javap failed on " + jar + ":\n" + p.stderr)
        def add_types(descriptor):
            for t in TYPE_IN_DESCRIPTOR.findall(descriptor):
                if t.startswith(tuple(prefixes)) and t not in own_set:
                    out.add(t.replace("/", "."))

        for line in p.stdout.splitlines():
            m = DESCRIPTOR.search(line)
            if m:
                add_types(m.group(1))
                continue
            m = MEMBER_REF.search(line)
            if m:
                kind, owner, name, desc = m.groups()
                add_types(desc)
                owner = element_type(owner)
                if owner.startswith(tuple(prefixes)) and owner not in own_set:
                    dotted = owner.replace("/", ".")
                    name = name.strip('"')
                    out.add(dotted)
                    out.add(dotted + "#" + ("FIELD " + name + ":" + desc if kind == "Fieldref" else name + desc))
                continue
            m = CLASS_REF.search(line)
            if m:
                owner = element_type(m.group(1))
                if owner.startswith(tuple(prefixes)) and owner not in own_set:
                    out.add(owner.replace("/", "."))
    return out


def main(argv):
    prefixes, jars = parse_args(argv)
    try:
        own = {jar: classes_of(jar) for jar in jars}
    except (OSError, zipfile.BadZipFile) as e:
        raise SystemExit("error: cannot read a jar: " + str(e))
    # a type defined by any of the scanned jars is the extensions' own, not a foreign engine member
    own_set = {c for classes in own.values() for c in classes}
    refs = set()
    for jar in jars:
        refs |= scan(jar, own[jar], own_set, prefixes)
    sys.stdout.write("".join(r + "\n" for r in sorted(refs)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
