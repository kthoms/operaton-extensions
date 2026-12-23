#!/usr/bin/env python3
# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""List the foreign engine members a set of extension jars references.

Usage: scan.py [--prefix org/cibseven]... [--exclude-prefix org/cibseven/community]... [--foreign <jar>]... <jar>...

For every class in the given jars, the constant pool is read with `javap -v` (from the running JDK)
and every reference to a type, method or field of a foreign package (default prefixes org/cibseven and
org/camunda; not under an excluded prefix, default org/cibseven/community: the extensions' own code)
that none of the given jars defines is printed, one per line, sorted and unique:

    org.cibseven.bpm.engine.delegate.DelegateExecution
    org.cibseven.bpm.engine.delegate.DelegateExecution#getVariable(Ljava/lang/String;)Ljava/lang/Object;
    org.cibseven.bpm.engine.impl.ProcessEngineImpl#FIELD processEngineConfiguration:Lorg/...;

A line without '#' is a referenced type (class literal, cast, instanceof, supertype, new, a caught
exception type of an exception table, a type of a method's throws clause, or a type in the descriptor
or generic signature of a declared or referenced member: the first five and the catch and throws types
are Class entries of the constant pool, which javap -v lists and this script reads); a line
with '#' is a method or field reference with its JVM descriptor.

Overrides: a method an extension class declares (non-private, non-static) that a foreign supertype
declares too is a member the engine calls on the extension, so it is listed on every foreign supertype
in the class's hierarchy that declares it, marked ' override':

    org.cibseven.bpm.engine.delegate.JavaDelegate#execute(Lorg/cibseven/bpm/engine/delegate/DelegateExecution;)V override

The hierarchy is read from the scanned and the --foreign jars (the foreign engine and the libraries the
extensions extend), walking through supertypes under an excluded prefix too (a community base class
between an extension class and the engine); a supertype under a --prefix found in none of them is an
error, and so is a class present in more than one --foreign jar.

Exits 1 if a jar cannot be read, javap fails or a foreign supertype cannot be resolved; nothing is
printed then.
"""
import struct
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
    prefixes, excluded, jars, foreign = [], [], [], []
    i = 0
    while i < len(argv):
        if argv[i] in ("--prefix", "--exclude-prefix", "--foreign"):
            if i + 1 >= len(argv):
                raise SystemExit("error: " + argv[i] + " needs a value")
            if argv[i] == "--foreign":
                foreign.append(argv[i + 1])
            else:
                (prefixes if argv[i] == "--prefix" else excluded).append(argv[i + 1].replace(".", "/").rstrip("/") + "/")
            i += 2
        elif argv[i].startswith("-"):
            raise SystemExit("error: unknown option " + argv[i] + "\n" + __doc__)
        else:
            jars.append(argv[i])
            i += 1
    if not jars:
        raise SystemExit("error: no jar given\n" + __doc__)
    return Prefixes(prefixes or ["org/cibseven/", "org/camunda/"], excluded or ["org/cibseven/community/"]), jars, foreign


class Prefixes:
    """The foreign packages: under an included prefix and under no excluded one."""

    def __init__(self, included, excluded):
        self.included, self.excluded = tuple(included), tuple(excluded)

    def matches(self, internal):
        return self.under_included(internal) and not internal.startswith(self.excluded)

    def under_included(self, internal):
        return internal.startswith(self.included)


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


def scan(jar, own, own_set, prefixes, inherited):
    """The foreign references of the jar's classes; member references whose owner is one of the extensions' own
    classes are appended to inherited as (owner, kind, name, desc) for inherited_references()."""
    out = set()
    for i in range(0, len(own), BATCH):
        batch = [c.replace("/", ".") for c in own[i : i + BATCH]]
        p = subprocess.run(["javap", "-v", "-p", "-cp", jar] + batch, capture_output=True, text=True)
        if p.returncode != 0:
            raise SystemExit("error: javap failed on " + jar + ":\n" + p.stderr)
        def add_types(descriptor):
            for t in TYPE_IN_DESCRIPTOR.findall(descriptor):
                if prefixes.matches(t) and t not in own_set:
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
                if owner in own_set:
                    # possibly a foreign member inherited by the extension's own class: resolved later
                    inherited.append((owner, kind, name.strip('"'), desc))
                elif prefixes.matches(owner):
                    dotted = owner.replace("/", ".")
                    name = name.strip('"')
                    out.add(dotted)
                    out.add(dotted + "#" + ("FIELD " + name + ":" + desc if kind == "Fieldref" else name + desc))
                continue
            m = CLASS_REF.search(line)
            if m:
                owner = element_type(m.group(1))
                if prefixes.matches(owner) and owner not in own_set:
                    out.add(owner.replace("/", "."))
    return out


ACC_PRIVATE = 0x0002
ACC_STATIC = 0x0008


def read_class(data):
    """(name, super, interfaces, methods, fields) of a class file; methods and fields as [(access, name, desc)]."""
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise ValueError("not a class file")
    count = struct.unpack_from(">H", data, 8)[0]
    pos = 10
    utf8, classes = {}, {}
    i = 1
    while i < count:
        tag = data[pos]
        if tag == 1:
            length = struct.unpack_from(">H", data, pos + 1)[0]
            utf8[i] = data[pos + 3 : pos + 3 + length].decode("utf-8", "replace")
            pos += 3 + length
        elif tag == 7:
            classes[i] = struct.unpack_from(">H", data, pos + 1)[0]
            pos += 3
        elif tag in (8, 16, 19, 20):
            pos += 3
        elif tag == 15:
            pos += 4
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            pos += 5
        elif tag in (5, 6):
            pos += 9
            i += 1  # longs and doubles take two slots
        else:
            raise ValueError("unknown constant pool tag " + str(tag))
        i += 1
    _, this_class, super_class, n_interfaces = struct.unpack_from(">HHHH", data, pos)
    pos += 8
    interfaces = []
    for _ in range(n_interfaces):
        interfaces.append(utf8[classes[struct.unpack_from(">H", data, pos)[0]]])
        pos += 2

    def members(pos):
        n = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        out = []
        for _ in range(n):
            access, name, desc, attrs = struct.unpack_from(">HHHH", data, pos)
            pos += 8
            for _ in range(attrs):
                pos += 6 + struct.unpack_from(">I", data, pos + 2)[0]
            out.append((access, utf8[name], utf8[desc]))
        return out, pos

    fields, pos = members(pos)
    methods, pos = members(pos)
    name = utf8[classes[this_class]]
    sup = utf8[classes[super_class]] if super_class else None
    return name, sup, interfaces, methods, fields


def class_pool(jars, unique):
    """Internal name -> parsed class, for every class of the jars.

    With unique, a class in more than one jar is an error naming the class and the jars (which copy a class
    loader picks is undefined); otherwise the first jar wins.
    """
    pool, origin, duplicates = {}, {}, {}
    for jar in jars:
        with zipfile.ZipFile(jar) as z:
            for n in sorted(z.namelist()):
                if n.endswith(".class") and not n.startswith("META-INF/") and not n.endswith(
                    ("module-info.class", "package-info.class")
                ):
                    parsed = read_class(z.read(n))
                    if parsed[0] in pool:
                        duplicates.setdefault(parsed[0], [origin[parsed[0]]]).append(jar)
                        continue
                    pool[parsed[0]] = parsed
                    origin[parsed[0]] = jar
    if unique and duplicates:
        raise SystemExit(
            "error: classes present in more than one --foreign jar (which one wins is undefined):\n  "
            + "\n  ".join(c.replace("/", ".") + " (" + ", ".join(j) + ")" for c, j in sorted(duplicates.items()))
        )
    return pool


def overrides(own_pool, foreign_pool, prefixes):
    """'<foreign declaring type>#name+desc override' for every extension method a foreign supertype declares."""
    out, unresolved = set(), set()
    for name, sup, interfaces, methods, _ in own_pool.values():
        declared = {(m, d) for access, m, d in methods if not access & (ACC_PRIVATE | ACC_STATIC) and not m.startswith("<")}
        if not declared:
            continue
        seen, stack = set(), [s for s in [sup] + interfaces if s]
        while stack:
            t = stack.pop()
            if t in seen:
                continue
            seen.add(t)
            if t in own_pool:
                parsed = own_pool[t]
            elif prefixes.under_included(t):
                # a foreign type, or a type under an excluded prefix (a community base class from a jar that
                # is not scanned): walked through either way, so it cannot hide an engine supertype above it
                parsed = foreign_pool.get(t)
                if parsed is None:
                    unresolved.add(t.replace("/", ".") + " (supertype of " + name.replace("/", ".") + ")")
                    continue
                if prefixes.matches(t):
                    for access, m, d in parsed[3]:
                        if (m, d) in declared and not access & (ACC_PRIVATE | ACC_STATIC):
                            out.add(t.replace("/", ".") + "#" + m + d + " override")
            else:
                continue  # the JDK or a third-party library: not the foreign engine
            stack.extend(s for s in [parsed[1]] + parsed[2] if s)
    if unresolved:
        raise SystemExit(
            "error: supertypes under a --prefix found in neither the scanned nor the --foreign jars:\n  "
            + "\n  ".join(sorted(unresolved))
        )
    return out


def inherited_references(inherited, own_pool, foreign_pool, prefixes):
    """The foreign members referenced through an extension's own class that inherits them.

    javac names the class a member is accessed through as the owner of a Methodref or Fieldref, so a call to an
    inherited engine method on an extension subclass (``KeycloakUserQuery.getFirstResult()``) has the extension's
    class as its owner. Each such reference is resolved like the JVM does, walking the supertypes (superclasses
    first, then interfaces, through the scanned and the --foreign jars) to the first type that declares the member:
    a foreign type is listed as '<type>#member', an own type ends the walk with nothing to list, and a type outside
    every --prefix (the JDK, a library) is not read and is passed over. A supertype under a --prefix found in no jar is an error, as for overrides().
    """
    out, unresolved = set(), set()
    for owner, kind, name, desc in inherited:
        fields = kind == "Fieldref"
        queue, seen = [owner], set()
        while queue:
            t = queue.pop(0)
            if t in seen:
                continue
            seen.add(t)
            if t in own_pool:
                parsed, foreign = own_pool[t], False
            elif prefixes.under_included(t):
                parsed = foreign_pool.get(t)
                if parsed is None:
                    unresolved.add(t.replace("/", ".") + " (supertype of " + owner.replace("/", ".") + ")")
                    break
                foreign = prefixes.matches(t)
            else:
                # the JDK or a third-party library: not read, and not the foreign engine; the walk goes on with the
                # remaining interfaces (Object comes before them in the queue)
                continue
            declared = parsed[4] if fields else parsed[3]
            if any(m == name and d == desc for _, m, d in declared):
                if foreign:
                    dotted = t.replace("/", ".")
                    out.add(dotted)
                    out.add(dotted + "#" + ("FIELD " + name + ":" + desc if fields else name + desc))
                break  # the first declaring type wins, own or foreign
            # superclass first, then the interfaces, as JVM method and field resolution does
            queue[:0] = [parsed[1]] if parsed[1] else []
            queue.extend(parsed[2])
    if unresolved:
        raise SystemExit(
            "error: supertypes under a --prefix found in neither the scanned nor the --foreign jars:\n  "
            + "\n  ".join(sorted(unresolved))
        )
    return out


def main(argv):
    prefixes, jars, foreign = parse_args(argv)
    try:
        own = {jar: classes_of(jar) for jar in jars}
        own_pool = class_pool(jars, unique=False)
        foreign_pool = class_pool(foreign, unique=True)
    except (OSError, zipfile.BadZipFile, ValueError, KeyError, struct.error) as e:
        raise SystemExit("error: cannot read a jar: " + repr(e))
    # a type defined by any of the scanned jars is the extensions' own, not a foreign engine member
    own_set = {c for classes in own.values() for c in classes}
    refs, inherited = set(), []
    for jar in jars:
        refs |= scan(jar, own[jar], own_set, prefixes, inherited)
    refs |= overrides(own_pool, foreign_pool, prefixes)
    refs |= inherited_references(inherited, own_pool, foreign_pool, prefixes)
    sys.stdout.write("".join(r + "\n" for r in sorted(refs)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
