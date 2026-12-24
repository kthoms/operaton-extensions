# EDI connector

Parse and write UN/EDIFACT and ANSI X12 interchanges to and from maps in BPMN service tasks, validate them against their envelope and an optional schema, and generate CONTRL and 997 acknowledgements.

## When to use

- A process **receives EDI** (an ORDERS or INVOIC in EDIFACT, an 850 or 810 in X12) and needs its content as data: envelopes with sender, receiver and control numbers, and the segments of each transaction as lists of strings.
- A process **sends EDI** (ORDRSP, DESADV, 855, 856): it builds a map and the connector writes the interchange with correct delimiters, escaping and computed trailers (segment counts, control references), without a hand-written template.
- A process must **check a document** before it works with it: syntax and envelope (control numbers, counts) always, the structure of a message (mandatory segments, element lengths, code lists) when you give a schema.
- A process must **acknowledge** an interchange: a CONTRL for EDIFACT, a 997 for X12, accepted or rejected, with the place of each problem (segment, element) and never a value.
- The document comes from outside, so it is read **defensively**: size, segment and error limits, strict character decoding, hostile schemas refused, and failures that never echo the content (the connector's own messages and stack traces carry places and exception classes only; messages are stored with incidents and shown in Cockpit; see Failures for StAEDI's own logging).

Not for: other EDI dialects (TRADACOMS, HL7, ODETTE), transport (AS2, SFTP, VAN: use a connector for the channel), mapping between EDI and your business objects (the segments are generic: a delegate or a DMN table does the mapping), a full catalogue of message schemas (you bring the schema, see below), partner agreements or sequence handling (control numbers come from you), or EDI over several interchanges that must be answered together. **No network access is made, ever.**

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Model | A document is a list of interchanges; an interchange has `standard` (`X12` or `EDIFACT`), `version`, `controlNumber`, `sender`, `receiver`, `delimiters`, `header`/`trailer` segments and `groups`; a group has `transactions`; a transaction has `type`, `version`, `controlNumber`, `agency` (optional, default `UN`; the controlling agency written into the EDIFACT UNH S009 when the transaction has no `header`), `header`, `segments`, `trailer`. A segment is `{tag, elements}`; an element is a string, a composite is a list of strings; an absent or empty element is `""`. EDIFACT messages without a functional group get one implicit group without a header. |
| Validation | Always: syntax (delimiters, structure), and the envelope: reference and count in each trailer against its header (`UNT`/`SE`, `UNE`/`GE`, `UNZ`/`IEA`), and the values of the service segments against StAEDI's built-in control schema. With `schema`: the structure of every transaction against a StAEDI schema (mandatory and unexpected segments, element lengths, code lists, repeats). `validateControlCodes=false` turns the control schema's code-list check off for partners that send values outside it. |
| Failures | A document with problems fails the task (`PARSE` is strict by default; `strict=false` hands the problems to the process). A failure names the place (`CONTROL_REFERENCE_MISMATCH in segment SE (position 7), element 2`) and the number of errors, never a value. StAEDI logs through `java.util.logging` (logger names under `io.xlate`) and may quote values in its own messages: keep `io.xlate` at `WARN` or above in production. Failures caused by the data are deterministic: give the task a retry cycle of `R1` or use `bpmnErrorCode`. |
| BPMN error | With `bpmnErrorCode`, a failure caused by the data (not EDI, invalid, over a limit, not decodable) throws a BPMN error with that code, for an error boundary event. A **wrong call** (unknown or missing parameter) is never converted: it fails the job. The same holds for a failure of StAEDI while writing other than a value with an X12 delimiter (which has no escape and is a data error): it fails the job and is not routable. **Trap:** an output parameter on a task with an error boundary event fails with `Unknown property used in expression` when the error interrupts the task; do not map outputs on such a task, read the results on the normal path in a task of their own. |
| Characters | The bytes are decoded strictly with `encoding` (default `UTF-8`; use `ISO-8859-1` for `UNOC`): a byte that is not valid in the charset fails the task and is never replaced. Line breaks between segments are accepted and dropped; other control characters outside values are dropped too. A document is written with the same charset. |
| Writing | Trailers (`UNT`, `UNE`, `UNZ`, `SE`, `GE`, `IEA`) are **computed**: counts and references come from the headers and the content, whatever the map says. The map must hold the headers (`header`, or `type`/`controlNumber`/`version` for a transaction). X12 `ISA` fields are padded to their fixed width, empty `ISA` fields written as blanks. EDIFACT values are escaped with the release character; an X12 value that holds a delimiter cannot be escaped and fails the write. Numbers are written as plain decimals. What is written is read back and validated (with the `schema`, if given) before the file is returned: a document that would not pass its own validation is never produced. |
| Acknowledgements | `ACKNOWLEDGE` reads one interchange and answers it: a **CONTRL** (`UCI`, `UCM`, `UCS`, `UCD`) for EDIFACT, a **997** (`AK1`, `AK2`, `AK3`, `AK4`, `AK5`, `AK9`) for X12, addressed to the sender, with the control number you give. Problems at every level are reported: a problem of a message group (`UNG`/`UNE`, count or reference) is a `UCF` rejection for EDIFACT and an `AK9` rejection for X12; an interchange-level problem (`UNZ`/`IEA` count or reference) is `UCI` rejected for EDIFACT (its groups and messages are then reported rejected too: `UCF`/`UCM` action 4) and, for X12, a **TA1** (`R`, note `001` references differ, `021` group count wrong, `024` other) before the groups of the 997, every group of which is then `AK5*R`/`AK9*R`. `accepted` is `false` whenever anything was rejected. What is sent is read back and validated like a written document. The syntax and action codes used are a conservative subset (see [Development](#development)). A document that is not well formed cannot be acknowledged (fails as a data error). |
| Output | Interchanges are stored as an object variable in Java serialization format, built only from JDK types (`Map`, `List`, `String`); no class of this connector is ever serialized. The default engine configuration (`javaSerializationFormatEnabled=false`, which the tests run with) stores it and expressions and the Java API (`getVariable`) read it back. Setting or reading such a variable through the REST API or other API paths that exchange the serialized form needs `javaSerializationFormatEnabled=true`; leave it off and use the values in the process instead. A large document makes a large variable, written to the runtime and again to the history tables: lower `max-segments` or keep the file and read what you need. A generated document is a file value (`application/edifact` or `application/edi-x12`); with `resultVariable` it is also stored under that name. Header identifiers are **bounded to the standard's maximum** (taken from StAEDI's bundled control schemas) in every operation: a document whose identifier is longer fails with a data error that names the element and never the value. EDIFACT: `UNB` S002 0004 and S003 0010 (sender and recipient identification) 35, the qualifiers 4, `UNB` 0020 (interchange control reference) 14, `UNG` 0048 14, `UNH` 0062 14, `UNH` S009 0065 6, `UNH` S009 0052 and 0054 3. X12: `ISA06` and `ISA08` 15, `ISA05` and `ISA07` 2, `ISA13` 9, `GS02` and `GS03` 15, `GS06` 9, `GS08` 12, `ST01` 3, `ST02` 9 (the fixed-width `ISA` with a longer value is not well-formed and yields no interchange). So `controlNumber`, `senderId`, `receiverId`, the control numbers and the types in the model, and the control numbers in an error are bounded; the segment elements of the body are document content and stay in the model, never in a string variable of their own, and the document text itself is never a string variable. |
| Idempotency | No operation has a side effect outside the process. The same input gives the same output; `creationDateTime` pins the time of an acknowledgement. |
| Limits | Exceeding a limit fails the task; nothing is truncated (see [Configuration](#configuration)). |
| Hostile input | The schema is scanned before StAEDI reads it: a `DOCTYPE`, an entity reference, an `include` or a wrong root element is refused (no URL is ever read). Not supported and reported as errors: repeated data elements (X12 repetition separator in version 00501 and later, EDIFACT repetition) and binary elements, because the model cannot hold them without losing structure. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.edi</groupId>
  <artifactId>edi-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin next to the connect plugin (the order does not matter). It validates the limits at startup, makes the `edi` connector use them and exposes the `edi` delegate bean:

```java
EdiConnectorPlugin edi = new EdiConnectorPlugin();
edi.setMaxSegments(50_000);
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(edi);
```

Without the plugin the connector still works with the **default limits** (it logs a warning once per JVM; the same behaviour as `connectors/iso20022`), so an engine that forgot the plugin is not configured with your limits: check for that warning. The delegate needs the plugin. The Connect registry keeps one connector instance per JVM, but the connector looks up the plugin of the engine that runs the call, so **every engine of a JVM keeps its own limits**.

Shared engine / distribution: put `edi-connector` and `staedi-1.28.1.jar` (no other dependencies) into the engine's `lib/`, and register the plugin in `bpm-platform.xml` next to the connect plugin. Every setting of `EdiConnectorPlugin` is a plain property (`long`, `int` or `boolean`), which `bpm-platform.xml` can convert, so no subclass is needed:

```xml
<plugin>
  <class>org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin</class>
</plugin>
<plugin>
  <class>io.github.kthoms.operaton.connector.edi.EdiConnectorPlugin</class>
  <properties>
    <property name="maxSegments">50000</property>
    <property name="maxElementsPerSegment">500</property>
  </properties>
</plugin>
```

Spring Boot: the starter configures everything from properties.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.edi</groupId>
  <artifactId>edi-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

## Usage

One connector id `edi` with an `operation` parameter: `PARSE`, `WRITE`, `VALIDATE`, `ACKNOWLEDGE`. The delegate `${edi}` takes the same parameters as input parameters and returns its outputs as local variables prefixed with `edi` (`ediInterchange`, `ediValid`, `ediErrors`, ...). Do not name a process variable `edi`: it would shadow the delegate bean. The delegate refuses a local variable named `token`, `password`, `secret` or `url` (any case) before it reads anything, naming the variable and never its value: the connector makes no network call and takes no credentials, and such input parameters would end up in history and incidents.

### Read an order

```xml
<serviceTask id="parseOrder" name="Read order">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">PARSE</operaton:inputParameter>
        <operaton:inputParameter name="documentVariable">order</operaton:inputParameter>
        <operaton:inputParameter name="schema">${schema}</operaton:inputParameter>
        <operaton:outputParameter name="orderInterchange">${interchange}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>edi</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

`interchange` is set when the document holds exactly one interchange (`interchanges` always lists them). The segments of the first transaction are `interchange.groups[0].transactions[0].segments`. Other outputs: `valid`, `errorCount`, `errors`, `interchangeCount`, `groupCount`, `transactionCount`, `transactionTypes`, `segmentCount`, `controlNumber`, `senderId`, `receiverId`, `standard`.

### Check a document without failing

```xml
<operaton:inputParameter name="operation">VALIDATE</operaton:inputParameter>
<operaton:inputParameter name="documentVariable">order</operaton:inputParameter>
<operaton:outputParameter name="valid">${valid}</operaton:outputParameter>
<operaton:outputParameter name="errors">${errors}</operaton:outputParameter>
```

An error is a map `{category, code, scope, segmentTag, segmentPosition, elementPosition, componentPosition, interchangeControlNumber, groupControlNumber, transactionControlNumber}`; categories are `SYNTAX`, `ENVELOPE`, `SEGMENT`, `ELEMENT`; codes are StAEDI's validation errors (`MANDATORY_SEGMENT_MISSING`, `DATA_ELEMENT_TOO_LONG`, `INVALID_CODE_VALUE`, `CONTROL_REFERENCE_MISMATCH`, ...). Set `failOnInvalid=true` to fail the task instead.

### Write a reply

Build the map in a delegate (see the example's `BuildResponse`) and give it to `WRITE`:

```xml
<operaton:inputParameter name="operation">WRITE</operaton:inputParameter>
<operaton:inputParameter name="interchange">${response}</operaton:inputParameter>
<operaton:inputParameter name="encoding">ISO-8859-1</operaton:inputParameter>
<operaton:inputParameter name="fileName">ordrsp.edi</operaton:inputParameter>
<operaton:inputParameter name="resultVariable">orderResponse</operaton:inputParameter>
```

### Acknowledge

```xml
<operaton:inputParameter name="operation">ACKNOWLEDGE</operaton:inputParameter>
<operaton:inputParameter name="documentVariable">order</operaton:inputParameter>
<operaton:inputParameter name="controlNumber">${acknowledgementNumber}</operaton:inputParameter>
<operaton:inputParameter name="resultVariable">acknowledgement</operaton:inputParameter>
<operaton:outputParameter name="accepted">${accepted}</operaton:outputParameter>
```

### Schemas

`schema` is a StAEDI schema ([format](https://github.com/xlate/staedi/wiki/Schema-Reference), namespace `http://xlate.io/EDISchema/v4`) as a file variable, string or byte array. It is applied to every transaction of the document. The repository does not bundle message schemas: write the part of the message your agreement uses, or use the schemas of your partner. The example holds a reduced ORDERS D.96A. A schema over the string variable limit must be a file variable.

### Parameters

| Parameter | Operation | Meaning |
|---|---|---|
| `operation` | all | One of the four operations (case-insensitive). Required. |
| `bpmnErrorCode` | all | Turn a failure caused by the data into a BPMN error with this code. Optional. |
| `document` / `documentVariable` | `PARSE`, `VALIDATE`, `ACKNOWLEDGE` | The document (file value, string, byte array or stream), or the name of the process variable that holds it. Exactly one. |
| `encoding` | all | The charset of the document. Default `UTF-8`. |
| `schema` | all | A StAEDI schema applied to every transaction. Optional. |
| `validateControlCodes` | `PARSE`, `VALIDATE`, `ACKNOWLEDGE` | Check the service segments' code lists. Default `true`. |
| `strict` | `PARSE` | `true` (default): a document with problems fails; `false`: the problems are in `errors`. |
| `failOnInvalid` | `VALIDATE` | Fail the task for an invalid document. Default `false`. |
| `interchange` / `interchanges` | `WRITE` | One interchange map, or a list of them. Exactly one. |
| `controlNumber` | `ACKNOWLEDGE` | Control number of the acknowledgement: 1 to 9 digits (X12), 1 to 14 letters, digits, `.`, `_` or `-` (EDIFACT). Required. |
| `creationDateTime` | `ACKNOWLEDGE` | A `LocalDateTime` or an ISO-8601 string without zone. Default: now, UTC. |
| `fileName`, `resultVariable` | `WRITE`, `ACKNOWLEDGE` | Name of the file value (no path, no control characters) and the variable that also receives it. |

Outputs: all: `operation`. `PARSE`: see above. `VALIDATE`: `valid`, `errorCount`, `errors`, `errorsTruncated`. `WRITE`: `document` (file value), `size`, `interchangeCount`, `groupCount`, `transactionCount`, `segmentCount`. `ACKNOWLEDGE`: `document`, `size`, `acknowledgementType` (`997` or `CONTRL`), `accepted`, `acknowledgement` (a summary map), `controlNumber`. A parameter that is unknown or does not apply to the operation fails the task with the connector. The delegate reads only the listed names from the local variables of the activity and ignores any other; use `documentVariable` with it.

## Configuration

Spring Boot properties under `operaton.extensions.connector.edi`; the plugin has a setter of the same meaning for each (`setMaxDocumentBytes`, `setMaxSegments`, `setMaxErrors`, `setMaxElementsPerSegment`) in `EdiConnectorPlugin`, which also has `setRegisterDelegateBean` (default `true`: register the delegate as bean `edi`; the starter registers the bean itself). The plugin validates its configuration when the engine starts (an invalid value fails the startup naming the limit) and is frozen from then on. Memory is bounded by the document size: the document is held in memory several times (bytes, text, model).

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the Spring Boot auto-configuration is active (Spring Boot only). |
| `max-document-size` | data size | `10MB` | The largest document read or written, in bytes; 1 to 2147483639 (`setMaxDocumentBytes`). |
| `max-segments` | integer | `100000` | The largest number of segments in a document, read or written; at least 1 (`setMaxSegments`). |
| `max-errors` | integer | `100` | The largest number of errors listed in a result; the count is always complete; at least 1 (`setMaxErrors`). `ACKNOWLEDGE` ignores it: an acknowledgement must not drop problems, so it lists up to `max-segments` of them and refuses a document with more. |
| `max-elements-per-segment` | integer | `1000` | The largest number of data elements and components in one segment of a read document; a document with more fails with a data error. Bounds the memory a document of separators can cause; at least 1 (`setMaxElementsPerSegment`). |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

There is no external system: the tests run StAEDI 1.28.1 on the embedded engine (H2) of each version, and the example runs against PostgreSQL 17. The connector uses the public connector SPI and engine-internal accessors (`Context.getProcessEngineConfiguration()` and `CompositeProcessEnginePlugin`, to find the plugin of the running engine; `Context.getBpmnExecutionContext()`, for `documentVariable` and `resultVariable`), which the tests exercise on every verified minor.

## Example

[`example/`](example/): an order intake that acknowledges an EDIFACT ORDERS with a CONTRL, reads it, and answers with an ORDRSP (and the X12 850/855 variant with a 997), with PostgreSQL holding the engine database.

```bash
cd connectors/edi                                     # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run                    # Cockpit http://localhost:8080 (demo / demo)
./mvnw verify                                         # extension tests and the Testcontainers end-to-end test of the example
```

## Development

```bash
cd connectors/edi   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl edi-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

Dependencies: [StAEDI](https://github.com/xlate/staedi) `1.28.1` (Apache-2.0, no runtime dependencies; Java 8 bytecode). The EDI code (reader, writer, acknowledgements, model) is fresh. The connector scaffolding (`Documents`, `Values`, `EdiConnector`, `EdiDelegate`) is adapted from `connectors/iso20022` (itself from `connectors/spreadsheet`) of this repository, each file with an "Adapted from" header line; in-repo copies under the same license carry no NOTICE entry, as in the sibling extensions. The test samples and the reduced ORDERS schema were written for this repository.

Tests, in three rounds: happy path (EDIFACT and X12 parse, write and round trip, acknowledgements, through the connector and the delegate in an embedded engine), bad input (envelope and structure errors, hostile schemas, undecodable bytes, repeated elements, wrong parameters, BPMN error boundary) and failure (limits at their exact boundaries, an async job that fails and is retried without duplicate output, incidents that do not contain document content, identical output on a re-run).

Best-guess decisions (recorded for review):

- **StAEDI parses, the connector models.** The reader maps StAEDI events to the generic segment model; it does not interpret message content. Business mapping stays in the process.
- **One schema per call, applied to every transaction.** A document with different message types needs one call per type, or a schema that holds them all.
- **Trailers are computed on write**, never taken from the map, so a map cannot produce a document with a wrong count. The write is self-validated by reading the result back.
- **Repeated and binary elements are errors**, not silently flattened: the model has no place for them. Supporting them would change the model.
- **Strict decoding**: bytes that do not fit the charset fail instead of becoming replacement characters.
- **Error values are never reported by the connector**, only places; the model and the output files carry the data. The one exception is outside the connector's control: StAEDI itself logs through `java.util.logging` and may quote values in its messages (see Failures), so keep `io.xlate` at `WARN` or above in production.
- **Acknowledgement codes are a conservative subset.** CONTRL: syntax error codes 12, 13, 15, 16 and 18 of code list 0085 and action codes 7 (accepted) and 4 (rejected); 997: the usual AK3/AK4/AK5/AK9 codes for the X12 error categories StAEDI reports. They were written from the public descriptions of the messages and could not be checked against the standards' code lists, which are not freely available: check them against your partner's implementation guide before you rely on a code.
- **EDIFACT qualifier `ZZ` is flagged by the built-in control schema** (StAEDI's `INVALID_CODE_VALUE`): use the qualifiers of your agreement, or `validateControlCodes=false`.
- **The X12 example process is kept** (issue #430 names the X12 850/855 variant): an EDIFACT-only example would not show the 997 acknowledgement that US trading partners expect, so the example holds both processes.
- **Single connector id `edi` and a delegate `${edi}` in the connector package**, with an `operation` parameter instead of one connector per operation, as `connectors/iso20022` and `connectors/spreadsheet` do.
- **Acknowledgement limits.** One interchange per `ACKNOWLEDGE`. For X12 an interchange-level problem is reported by a TA1 (`R`, with the note) and by rejected `AK5`/`AK9` in the groups; TA1 reports only the first interchange-level problem found.

### Internal API

The connector uses these engine-internal (non-public) types:

- `EdiConnectorPlugin`: extends `AbstractProcessEnginePlugin` and receives `ProcessEngineConfigurationImpl` (`org.operaton.bpm.engine.impl.cfg`), the usual way a plugin registers itself.
- `EdiConnector`: `Context.getProcessEngineConfiguration()` with `ProcessEngineConfigurationImpl`, `ProcessEnginePlugin` and `CompositeProcessEnginePlugin` find the `EdiConnectorPlugin` of the running engine, to read its limits; `Context.getBpmnExecutionContext()` with `BpmnExecutionContext` reaches the running activity for `documentVariable` and `resultVariable`.
- `EdiConnector`, `EdiRequest`, `EdiResponse`: the connector SPI base classes `AbstractConnector`, `AbstractRequestInvocation`, `AbstractConnectorRequest` and `AbstractConnectorResponse` (`org.operaton.connect.impl`), as every Operaton connector uses them.

The tests exercise them on Operaton 2.0, 2.1 and 2.2.
