# scan.py: foreign members an extension jar set references

`scan.py` lists every type, method and field of the foreign engine (default prefixes `org/cibseven` and
`org/camunda`) that a set of extension jars references and does not define itself. A bridge has to
provide exactly these members, so the list is the work list of the hand-written and generated parts.

```bash
python3 -I tools/bridge-generator/scan/scan.py [--prefix org/cibseven]... [--exclude-prefix org/cibseven/community]... \
  [--foreign <jar>]... <jar>... > foreign-references.txt
```

- Input: jar files. Types defined by any of the given jars are left out, so jars of one extension that
  reference each other (process-test-coverage core and junit5) produce no lines for each other.
- Output, sorted and unique, LF line endings:
  - `org.cibseven.bpm.engine.delegate.DelegateExecution`: a referenced type (class literal, cast,
    `instanceof`, `new`, a supertype, or a type in the descriptor or generic signature of a declared or
    referenced member);
  - `org.cibseven.bpm.engine.delegate.DelegateExecution#getVariable(Ljava/lang/String;)Ljava/lang/Object;`:
    a referenced method with its JVM descriptor (`<init>` for constructors);
  - `org.cibseven.bpm.engine.impl.ProcessEngineImpl#FIELD name:Ldescriptor;`: a referenced field;
  - `org.cibseven.bpm.engine.delegate.JavaDelegate#execute(Lorg/.../DelegateExecution;)V override`: a method
    an extension class declares (not private, not static) that a foreign supertype in its hierarchy declares
    too, listed on every such supertype. The engine calls these, so the bridge's declarations must keep
    them. The hierarchy is read from the scanned and the `--foreign` jars, through supertypes under an
    excluded prefix too (a community base class between an extension class and the engine). A supertype
    under a `--prefix` found in none of them is an error naming it and the extension class; a class present
    in more than one `--foreign` jar is an error naming the jars.
- Inherited members: javac names the class a member is accessed through as its owner, so a call to an
  engine method on an extension's own subclass (`KeycloakUserQuery.getFirstResult()`) names the extension's
  class. Such a reference is resolved as the JVM does, through the supertypes (superclasses first, then
  interfaces) to the first type that declares the member, and listed on that type when it is foreign;
  declared by an extension class, it is the extension's own and not listed.
- Tests: `cd tools/bridge-generator/scan && python3 -m unittest test_scan` (compiles a small fixture with the
  JDK's `javac`). No CI step runs them yet.
- `--exclude-prefix` (default `org/cibseven/community`) leaves out packages under a `--prefix` that are
  the extensions' own (the Community Hub jars live under `org.cibseven.community`).
- It reads the constant pool with `javap -v -p` of the JDK on the `PATH`. It exits 1 with the reason if a
  jar cannot be read or `javap` fails, and prints nothing then.
- Reflection (`Class.forName("...")`, a class name in a string) and references made from configuration
  files (`META-INF/services`, Spring auto-configuration) are not seen: check those by hand.

## `plugins/cibseven-bridge/foreign-references.txt`

Generated from the 14 CIB seven Community Hub jars the bridge is verified with, at the versions declared
in `plugins/cibseven-bridge/pom.xml` (2026-12-23):

| Artifact | Version |
|---|---|
| `org.cibseven.community.keycloak:cibseven-keycloak` | 2.2.1 |
| `org.cibseven.community.mail:cibseven-mail-core` | 2.2.0 |
| `org.cibseven.community.mail:cibseven-mail-spring-boot-starter` | 2.2.0 |
| `org.cibseven.community.reactor:cibseven-reactor-core` | 2.2.0 |
| `org.cibseven.community.reactor:cibseven-reactor-spring` | 2.2.0 |
| `org.cibseven.community.reactor:cibseven-reactor-eventbus` | 2.2.0 |
| `org.cibseven.community.data:cibseven-bpm-data` | 2.2.0 |
| `org.cibseven.community.mockito:cibseven-mockito` | 2.2.0 |
| `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-core` | 2.2.0 |
| `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-engine-platform-7` | 2.2.0 |
| `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-junit5-common` | 2.2.0 |
| `org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-junit5-platform-7` | 2.2.0 |
| `org.cibseven.community.scenario:cibseven-platform-scenario-runner` | 2.0.0 |
| `org.cibseven.community:cibseven-bpm-jgiven` | 2.2.0 |

To regenerate it after a version change (from the repository's top folder):

```bash
D=$PWD/tools/bridge-generator/target/scan-jars
for a in org.cibseven.community.keycloak:cibseven-keycloak:2.2.1 \
         org.cibseven.community.mail:cibseven-mail-core:2.2.0 \
         org.cibseven.community.mail:cibseven-mail-spring-boot-starter:2.2.0 \
         org.cibseven.community.reactor:cibseven-reactor-core:2.2.0 \
         org.cibseven.community.reactor:cibseven-reactor-spring:2.2.0 \
         org.cibseven.community.reactor:cibseven-reactor-eventbus:2.2.0 \
         org.cibseven.community.data:cibseven-bpm-data:2.2.0 \
         org.cibseven.community.mockito:cibseven-mockito:2.2.0 \
         org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-core:2.2.0 \
         org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-engine-platform-7:2.2.0 \
         org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-junit5-common:2.2.0 \
         org.cibseven.community.process_test_coverage:cibseven-process-test-coverage-junit5-platform-7:2.2.0 \
         org.cibseven.community.scenario:cibseven-platform-scenario-runner:2.0.0 \
         org.cibseven.community:cibseven-bpm-jgiven:2.2.0; do
  ./mvnw -B -q dependency:copy -Dartifact=$a -DoutputDirectory=$D -f tools/bridge-generator/pom.xml
done
F=$PWD/tools/bridge-generator/target/scan-foreign
for a in org.cibseven.bpm:cibseven-engine:2.2.0 org.cibseven.bpm:cibseven-engine-spring:2.2.0 \
         org.cibseven.bpm:cibseven-bpm-junit5:2.2.0 org.cibseven.connect:cibseven-connect-core:2.2.0 \
         org.cibseven.commons:cibseven-commons-typed-values:2.2.0 org.cibseven.commons:cibseven-commons-logging:2.2.0; do
  ./mvnw -B -q dependency:copy -Dartifact=$a -DoutputDirectory=$F -f tools/bridge-generator/pom.xml
done
python3 -I tools/bridge-generator/scan/scan.py $(for j in $F/*.jar; do echo --foreign $j; done) $D/*.jar \
  > plugins/cibseven-bridge/foreign-references.txt
```
