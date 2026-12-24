# bridge-generator

The shared code generator of the platform bridges (`plugins/cibseven-bridge`, and later the Camunda,
Fluxnova and EximeeBPMS bridges). It reads the public API of a foreign engine (CIB seven, Camunda 7, ...)
and of Operaton from their jars, and writes the Java sources a bridge compiles:

| Output | Where | What it is |
|---|---|---|
| Declarations | the foreign package (`org.cibseven.bpm.engine.TaskService`) | the foreign interfaces, annotations, enums and exception classes, API signatures only |
| Facades | `<foreign pkg>.bridge.<Name>Facade` | a foreign interface implemented over an Operaton object |
| Reverse adapters | `<core>.reverse.<Name>Reverse` | an Operaton callback interface implemented over a foreign object (only for `--callbacks`) |
| Skeletons | the foreign package | a hand-written type's declaration with every member throwing `NotImplemented`, written once; closure types (see "Skeleton closure") the same way, regenerated each run |
| Registrations | `<core>.Registrations` | registers every facade, reverse adapter, enum and exception mapping, then calls `HandwrittenRegistrations.registerAll()` |

It is a build tool, not shipped: deploy is skipped. It is registered once, in the root `pom.xml`
(`<module>tools/bridge-generator</module>`), and every bridge's verification module depends on it (test scope), so
a bridge's CI job (`-pl plugins/<x>-bridge -am -amd verify`) builds and tests it, and never another bridge.

## Usage

```bash
./mvnw -B -f tools/bridge-generator/pom.xml package
java -jar tools/bridge-generator/target/bridge-generator.jar \
  --foreign cibseven-engine-2.2.0.jar ... --foreign-prefix org.cibseven --foreign-label Camunda \
  --operaton operaton-engine-2.0.0.jar ... --operaton-prefix org.operaton \
  --include 'org.cibseven.bpm.engine.**' --exclude '**.impl.**' \
  --library cibseven-bpmn-model-2.2.0.jar cibseven-commons-typed-values-2.2.0.jar ... \
  --callbacks callbacks.txt --handwritten handwritten.txt \
  --references plugins/cibseven-bridge/foreign-references.txt --header header.txt \
  --core-package io.github.kthoms.operaton.plugin.cibsevenbridge.core --out src/main/generated \
  --skeleton-out src/main/java
```

`plugins/cibseven-bridge/generate.sh` is the bridge's own invocation: it fetches the pinned inputs and runs the
generator from the reactor-built jar.

| Option | Meaning |
|---|---|
| `--foreign <jar>...` | the foreign engine's jars; their classes outside the API are what skeleton closures are taken from |
| `--library <jar>...` | foreign standalone libraries that are on the bridge's class path as they are (bpmn/cmmn/dmn/xml models, commons-typed-values, commons-logging, connect-core): resolvable, never generated or declared |
| `--foreign-prefix <pkg>` | the foreign root package (`org.cibseven`) |
| `--foreign-label <Label>` | the brand word in foreign names (`Camunda`): `CamundaFormField` maps to `OperatonFormField`, `getCamundaFormKey` to `getOperatonFormKey` |
| `--operaton <jar>...` | the Operaton jars |
| `--operaton-prefix <pkg>` | `org.operaton` |
| `--include <glob>...`, `--exclude <glob>...` | the foreign public API: packages under an include and not under an exclude; `**` matches whole package segments, `*` one segment (`**.impl.**`) |
| `--callbacks <file>` | top-level foreign interfaces the extension implements and the engine calls (`JavaDelegate`, `ExecutionListener`): they get reverse adapters |
| `--handwritten <file>` | top-level foreign types written by hand: they get a skeleton if their file does not exist yet |
| `--references <file>` | the foreign members the extensions use (`scan.py` output): the seed of the skeleton closure |
| `--ignore-references <glob>...` | packages, single classes by binary name, or single members (`owner#name(descriptor)`, exactly as in the references file), whose references are skipped (a foreign module this run does not cover, such as `org.cibseven.bpm.engine.spring.**`; a class whose members the foreign jars no longer have, such as an extension built on an older engine); every skipped owner is listed with its count in `bridge-ignored-references.txt`, with a one-line summary on stderr |
| `--header <file>` | the file header; it must contain a line starting with `// GENERATED` |
| `--core-package <pkg>` | the package of the bridge runtime (`Bridge`, `Exceptions`, `NotImplemented`, `Adapter`, `HandwrittenRegistrations`) |
| `--out <dir>` | the source root written to |
| `--skeleton-out <dir>` | the source root skeletons are written to (default: `--out`). A bridge keeps its generated tree in its own source root (`src/main/generated`, never formatted, never edited) and its skeletons with the hand-written code (`src/main/java`, formatted), so the formatter's scope is a directory, not a header check |

List files hold one binary class name per line; blank lines and `#` comments are ignored.

Exit 0 on success. Exit 1 with every offending name, and **nothing written**, when:

- a foreign type in the API is neither generatable nor listed in `--handwritten` (a concrete or abstract
  class, an enum with methods, an exception class with logic in a constructor), with the reason per member;
- two foreign overloads map to the same Operaton signature, or two foreign types to one Operaton type,
  naming both;
- a `--callbacks` or `--handwritten` entry is unknown, nested, or (callbacks) not an interface;
- a class appears in more than one `--foreign`/`--library` jar (naming the jars);
- a referenced type or member is not in the foreign jars (an API difference), or a type the closure needs
  is neither foreign nor on the bridge class path (JDK, Operaton, `--library`);
- an unexpected failure in one type (named with its cause; the other types are still checked);
- an option is unknown, missing or has no value.

Besides the sources it writes `<out>/../bridge-name-map.txt` (every foreign type and member and what it
maps to, or `NOT-IMPLEMENTED (<reason>)`; `reverse ...` lines for reverse adapters) and
`<out>/../foreign-public-types.txt` (every foreign public type under the includes and not the excludes) and
`<out>/../bridge-skeleton-closure.txt` (every closure type that is not hand-written: `<binary name> <level>
(<why it is needed>)`) and `<out>/../bridge-ignored-references.txt` (`<owner> <count>` for every owner whose
references `--ignore-references` skipped; the runs that cover those packages work from this list).
Generated files are overwritten; a `.java` file under `--out` whose header has the `// GENERATED` line
and that this run did not write is deleted. Skeletons carry `// HAND-WRITTEN (skeleton generated by
tools/bridge-generator)` instead and are never overwritten or deleted.

## Skeleton closure

Generated declarations and hand-written types name further foreign types (`TaskService#entityOf` returns an
`impl` class, `ProcessEngineConfigurationImpl` extends `ProcessEngineConfiguration`). The generator computes
the smallest set of types the output needs, from the API and `--references`, instead of a hand-kept list:

| Level | A type is at this level when | Its skeleton has |
|---|---|---|
| `full` | it is a supertype of a generated type | every public and protected member |
| `referenced` | `--references` names it, or a referenced member is declared on it or on the way to it | the referenced members, plus every other public or protected member whose signature uses only allowed types |
| `declaration` | only a signature, supertype or type-parameter bound names it | the type declaration only (kind, modifiers, type parameters, kept supertypes), no members |

- **Allowed types:** the JDK, Operaton, `--library` classes, generated types and closure types. A member
  that needs another type is left out and recorded as `<member> -> OMITTED (needs <type>)` in the name map;
  the types a referenced member needs join the closure instead, and one that is neither foreign nor on the
  bridge class path is an error.
- **Supertypes** are kept only when they are allowed. A kept parameterized supertype also keeps the way
  from each type argument up to its type parameter's bounds (`ExecutionContext extends
  CoreExecutionContext<ExecutionEntity>` keeps `ExecutionEntity`'s supertypes up to `CoreExecution`), so
  the bound still holds.
- A concrete class implements the abstract methods it inherits through kept supertypes, throwing
  `NotImplemented`; a constructor is added when none is emitted, and the `super(...)` call casts to the
  superclass's parameter types with its type arguments substituted.
- Closure types that are not hand-written get the generated header and are regenerated every run;
  `--handwritten` lists only the types a bridge implements.

## Rules

- **Type mapping.** `<foreign-prefix>.x.Y` maps to `<operaton-prefix>.x.Y`, with a leading label in each
  simple name replaced by `Operaton`.
- **Method matching.** A foreign method matches the Operaton method with the same name and the same erased
  parameters after mapping; otherwise the one whose name is the foreign name with the label replaced by
  `Operaton`; otherwise it is `NOT-IMPLEMENTED`.
- **Declarations.** Constants keep their values. Default and static interface methods throw
  `NotImplemented.of(<Owner>.class, "<method>")`, unless a facade overrides the default method with a
  matching Operaton method. Annotations keep their `java.lang.annotation` meta-annotations
  (`@Retention`, `@Target`, ...) and their defaults.
- **Exceptions.** An exception class is generated when every constructor only passes its arguments to
  `super` (checked in the bytecode); otherwise it must be hand-written. Its foreign ↔ Operaton mapping is
  registered with `Exceptions.register`, built with the `(String, Throwable)` constructor, or `(String)`
  plus `initCause`.
- **Enums.** An enum with only constants and primitive or `String` fields is generated, its field values
  copied; the mapping converts by `name()`.
- **Facades.** Every method body runs in `try { ... } catch (RuntimeException e) { throw
  Exceptions.toForeign(e); }`. Arguments are converted to Operaton, results to the foreign type:
  - a bridged type with `Bridge.toOperaton/toForeign(value, Type.class)`; `List`, `Set` and `Map` element by
    element: with `Bridge.toOperaton/toForeign(value, List.class, Element.class)` when the element (map value)
    type is a bridged class (`List<ProcessInstance>`, `Map<String, Task>`, `? extends E` and bounded type
    variables included), so an engine object implementing several mapped interfaces (an execution entity is a
    `DelegateExecution` and a `ProcessInstance`) converts to the type the signature names; otherwise by each
    element's runtime class;
  - a type of neither platform passes through when its erasure is the same on both sides (`String`, `int`);
  - an `Object` slot (`Object`, an unbounded wildcard or type variable of the method or of the facade's
    class, and a `List`, `Set`, `Map` or `Collection` of those, raw or parameterized, map keys included) is
    converted at run time with `Bridge.toOperaton/toForeign(value, Object.class)`: a value whose runtime class
    is mapped is converted, a `List`, `Set` or `Map` element by element, another `Collection` fails when an
    element would change, anything else passes through unchanged;
  - an `Object` slot in any other container (`Optional<Object>`, `Iterable<?>`, `Supplier<?>`, `Object[]`) is
    `NOT-IMPLEMENTED`: the runtime cannot rebuild it, and it is never handed across unconverted;
  - a fluent method (it returns the facade's own type or a foreign supertype of it) returns `this` when the
    delegate returned itself;
  - anything else is `NOT-IMPLEMENTED (<operaton member>: types cannot be converted)`, in particular:
    - a `Class` in a parameter or result type (`Class<T>`, `Class<?>`, `Map<String, Class<?>>`): a class
      object names one platform's type and is never handed across unchanged;
    - a matched default method whose types cannot be converted keeps the throwing default and is recorded
      as `NOT-IMPLEMENTED (default method; ...)`.
  - `equals` compares the unwrapped delegates, `hashCode` is the delegate's, `toString` is
    `<ForeignSimpleName>[<delegate>]`.
  - Facades are generated only for interfaces public all the way out (a protected nested interface cannot
    be implemented from the `bridge` package).
- **Reverse adapters.** The same rules in the other direction; a foreign `RuntimeException` is translated
  with `Exceptions.toOperaton`; checked exceptions propagate when the Operaton method declares them.
- **Inherited members.** When an interface inherits one method from two supertypes (a diamond), the most
  specific declaration wins. Overloads that collide after mapping are checked over the inherited members
  too.
- **Registrations.** A facade for a non-callback interface registers a reverse direction that throws
  `IllegalStateException` naming the type: only callbacks may be implemented by a foreign class.

## Development notes

- **A converted collection is a copy.** `Bridge.x(value, Object.class)` returns the same collection only when no
  element changes; otherwise it builds a new `ArrayList`, `LinkedHashSet` or `LinkedHashMap`. A callee that
  fills an `Object`-slot collection argument (an in/out parameter) does not change the caller's collection,
  and changes to a returned copy do not reach the engine's collection. A hand-written type that relies on
  in/out collections converts explicitly.
- `Bridge` caches the mapping found for a runtime class and, weakly, the classes with none; both caches are
  cleared by every `register` call.

## Design decisions

- **Bytecode, not reflection.** Classes are read with ASM (`ClassNode`, `SKIP_FRAMES` only, so
  `MethodParameters` and the local variable table supply parameter names). JDK classes are read from the
  platform class loader (every JDK module, `org.xml.sax` included), never from the generator's own class
  path.
- **Generic signatures** are parsed with ASM's `SignatureReader` into JavaPoet `TypeName`s; a type
  variable's `Object` bound is dropped only when it is the sole bound, so erasure is preserved.
- **Enum field values** are read by loading the enum in an isolated `URLClassLoader` over the foreign jars
  (parent: the platform class loader) and reading the fields reflectively.
- **Annotation defaults** come from ASM's `MethodNode.annotationDefault` and are emitted as JavaPoet
  annotation values (arrays, enums, class literals, nested annotations, primitives, strings).
- **Skeletons.** Static fields whose value is not a compile-time constant are left out and named in the
  type's Javadoc ("Not generated (hand-write them): ..."); enum skeletons drop `final` on instance fields;
  package-private nested types are kept (a protected member may name them); a class whose superclass has
  no no-arg constructor calls `super((T) bridgeNotImplemented("<init>"), ...)`.
- **Determinism.** Members are sorted by name and signature, files use LF and 4-space indentation, there
  are no timestamps. `GoldenTest` compares a fixture run byte for byte.
- **JavaPoet** is `com.palantir.javapoet` (the maintained fork); the Square original is archived.
- The generator does not check that the output compiles: compiling the bridge module is that check
  (a missing hand-written type is a compile error naming it).

## Tests

`./mvnw -B -f tools/bridge-generator/pom.xml test`. The fixtures under `src/test/java/fixture/{foreign,operaton}`
are a small foreign/Operaton API pair (label `Camunda`); `fixture.core` is a stand-in for the bridge
runtime. The tests compile the generated tree with `javax.tools` and run the facades against fakes.

After an intended change to the output, rewrite the golden tree and review its diff:

```bash
./mvnw -B -f tools/bridge-generator/pom.xml test -Dtest=GoldenTest -Dgolden.update=true
git diff tools/bridge-generator/src/test/resources/golden
```

`scan/` holds the jar-reference scanner that produced `plugins/cibseven-bridge/foreign-references.txt`
(see `scan/README.md`).
