# Apache Tika connector

Detect the media type of documents and extract their text, metadata and language with Apache Tika in service tasks.

## When to use

- A process receives documents it does not control (an Office file, an HTML page, an e-mail, a text file) and must **know what it got**: the media type is detected from the content, not from the file name the sender chose.
- A process needs the **text** of such a document (to classify, search, route or hand to a decision) and its **metadata** (title, author, dates, sender and recipients of an e-mail) as process variables, without a separate document service.
- A process needs the **language** of a text or document to route it (a German desk, an English desk).

The formats the connector reads are the ones whose Tika parser modules it bundles: plain text and CSV, HTML, XML, Office Open XML (`docx`, `xlsx`, `pptx`), the older binary Office formats and RTF, OpenDocument (`odt`, `ods`, `odp`) and the other formats of Tika's miscellaneous Office module, and e-mail (`message/rfc822`, mbox). The tests of this extension read `docx`, `xlsx`, `pptx`, `odt`, the binary `xls`, RTF, HTML, e-mail, text, CSV and XML. The other binary Office formats (`doc`, `ppt`) and the formats of Tika's miscellaneous Office module beyond `odt` are bundled but have **no test of their own**.

Not for:

- **PDF.** The connector detects PDF (`application/pdf`) but bundles no PDF parser, so that two connectors of this repository do not carry two copies of PDFBox; use the [PDF connector](../pdf/README.md) for PDF text. `DETECT` reports `supported=false` for it, and the other operations fail with a message that says so.
- **Images, audio, video, archives** (`zip`, `tar`, ...), fonts and CAD files: detected, not read. A parser for such a type can be added by putting its Tika module on the class path (see [Add a parser](#add-a-parser)).
- **OCR** of scanned documents: no OCR module is bundled and no external program is ever started.
- **Writing or converting** documents.

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident (inside an `asyncBefore`/`asyncAfter` job) or the engine call fails and rolls back. There is no BPMN error and no empty result. An unsupported type, an empty, encrypted, malformed or hostile document, a limit that is exceeded, a text over the limit and a parse that takes too long each fail the call, with a message that names the parameter or limit at fault. **Error and incident messages never contain document content, metadata values or the password** (they are stored in the database and shown in Cockpit): the library's own messages quote document bytes, so a parser failure is reported as `'document' cannot be parsed (SAXParseException)` and the stack trace stored with the job keeps the library exception's class name and stack frames as its cause but neither its message nor its own causes. A parser warning that Tika records in the metadata instead of failing (a malformed XML part, an unreadable embedded document) also fails the call: `'document' is malformed or only partly readable: Tika reported a problem with it or with a part of it (an embedded document, a malformed part) in its metadata`; the message names no metadata field, because metadata field names can come from the document. A parser that runs out of stack or heap on a hostile document (`StackOverflowError`, `OutOfMemoryError`) fails the call like any other limit, with the error as the cause; any other `Error` (a broken class path, for example) is rethrown as it is. |
| Idempotency | The operations read a document and write nothing outside the process: the same input produces the same output, so a retried task is safe. |
| Output | `text` is a string without leading and trailing whitespace. `metadata` is a sorted map. Dates are strings in ISO 8601 (UTC) as the document gives them, never a `java.util.Date`. |
| Limits | Every operation has bounds on the work a document can cause; exceeding one fails the call. Nothing is truncated unless the call asks for it with `truncate=true`. See [Configuration](#configuration). Everything is held in memory (`max-concurrent-parses` caps how many documents are in memory at once, so it caps the heap multiplier of one engine); some parsers write temporary files to `java.io.tmpdir` while they read (deleted when the call ends). |
| Security | XML is read with Tika's hardened parsers: external entities and external DTDs are not resolved (`&xxe;` of a `file:` or `http:` URL reads as empty text), which the tests check for an XML file and for a Word document. A compressed document is guarded against zip bombs by Tika's `SecureContentHandler`, by the Office parser's compression ratio limit and, per call, by an absolute limit on the size of the zip based documents (Office Open XML, OpenDocument) after decompression (`max-unpacked-size`). That limit is **one budget per call**, spent by the document and by every document embedded in it at any depth (and by the decrypted package of a password protected file), together with a limit of 10 000 zip entries and a refusal of two entries of the same name; each archive is inflated once against the budget and the parser is handed **the checked entries, packed again**, never the original bytes, so what is parsed is what was counted (an entry that only the zip's central directory lists is not parsed). All of these fail the call with `suspected zip bomb`. The ratio guards do not stop a bomb that stays under the ratio, the absolute limit does; the legacy binary formats (`doc`, `xls`, `ppt`) and RTF are not zip based and are bounded by `max-document-size`, `max-text-length` and the parse timeout only. A document is read on a pooled daemon thread under a deadline (`parse-timeout`) and a bound on concurrent parses (`max-concurrent-parses`). The connector reads no file and no URL named by process data and starts no external process; `tika.config` and `TIKA_CONFIG` are not read. A document password is a parameter, never logged and never part of a message by the connector. **With the `${tika}` delegate the `password` is a local variable of the activity** (an input parameter), which the engine stores in the runtime tables and, at history level `audit` or `full`, in the history tables. Use the `tika` connector (its input parameters are not process variables) or a transient variable for the password when that matters. |
| Embedded documents | The attachments of an e-mail and the parts of a container are read with the same parser, charset detectors and limits as the document itself (nested messages too): the text of a readable attachment follows the text of the body, and it counts against `max-text-length`; the metadata is the one of the outer document. **An attachment that Tika cannot read (encrypted, malformed, a malformed part inside an attached Office file) fails the whole call**, the body included: the process cannot choose to accept the partial text. **An embedded document of a type without a parser (a PDF, an image) is left out of the text, and reported:** the output `skippedEmbedded` of `EXTRACT_TEXT` and `EXTRACT_METADATA` lists them as `mediaType=count` entries sorted by type (`application/pdf=1, image/png=2`), empty when nothing was skipped; no file names, no content, at most 10 types (then `(+n more types)`). The images of an Office file are embedded documents too. The extraction itself succeeds, so route on the output when a skipped part matters. Embedded documents may be nested 20 levels deep (an attached message is one level); a deeper document fails the call. Every embedded document is read into memory and **all of its bytes are charged to the same `max-unpacked-size` budget** (a zip's inflated entries too), so the buffers of nested documents never exceed it together; the media type of a zip is detected only after it was checked against the budget, because Tika's detection reads entries. A password protected Office Open XML file (also as an attachment, with the call's `password`) is decrypted with Apache POI by the connector, bounded by the same budget, and the plain package is what the parser reads. A file that is protected only against writing opens without a `password` (POI's default read-only password is tried); any other password is required. A zip whose entry is stored uncompressed and uses a data descriptor, which some non-Java tools write, is refused as `not a readable ZIP archive`. Tests: `EmbeddedDocumentsTest`. |
| Truncation | With `truncate=true` the parse stops at the limit, so a problem later in the same document (a malformed part, a zip bomb that follows) is not seen: the call returns the first characters with `truncated=true`, without the failure. |
| Logging | Apache POI logs through the Log4j 2 API. Without a Log4j 2 implementation or `log4j-to-slf4j` on the class path (Spring Boot has it) the API prints POI's error messages to the console, where they can quote a fragment of a malformed document. Add `org.apache.logging.log4j:log4j-to-slf4j` to route them to SLF4J. This is a documented limitation that no test covers (a test would need a Log4j 2 setup), and the guarantee that messages quote no document content holds for errors and incidents, not for this console output. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.tika</groupId>
  <artifactId>tika-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin after the connect plugin. It validates the limits at startup, makes the `tika` connector use the configuration and exposes the `tika` delegate bean:

```java
TikaConnectorPlugin tika = new TikaConnectorPlugin();
tika.setMaxDocumentBytes(10L * 1024 * 1024);
tika.setParseTimeoutMillis(20_000);
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(tika);
// after the engine is closed: tika.close() stops the parse threads (daemon threads that also end 30 seconds after their last parse)
```

Without the plugin, the `tika` connector still works with the default limits; the delegate needs the plugin. The Operaton Connect registry is JVM-wide, so use one plugin per JVM.

Spring Boot: the starter configures everything from properties and closes the service with the application context.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.tika</groupId>
  <artifactId>tika-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Shared engine or distribution: put `tika-connector` and its dependencies (`tika-core`, the `tika-parser-*-module` and `tika-langdetect-optimaize` jars, Apache POI, `jsoup`, Bouncy Castle, Jackcess, Apache James mime4j, `commons-*`, `optimaize` language-detector, ...: the output of `mvn dependency:copy-dependencies` for the artifact) into the engine's `lib` folder, make sure `operaton-engine-plugin-connect` is active, and add the plugin to `bpm-platform.xml` (`org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` entry with class `io.github.kthoms.operaton.connector.tika.TikaConnectorPlugin` and its properties; every property of the plugin is text or a primitive type, so no subclass is needed).

### Add a parser

The parsers are found through Java's service loader, so a Tika parser module on the class path of the connector is used without any configuration: add for example `org.apache.tika:tika-parser-pdf-module` (Apache-2.0, with PDFBox) in the same version as the connector's `tika-core` (see the manifest), and `application/pdf` becomes a supported type. The connector's tests and compatibility claim cover the bundled parsers only.

## Usage

One connector id `tika` with an `operation` parameter. The delegate `${tika}` takes the same parameters as input parameters of the service task and returns its outputs as local variables `tikaMediaType`, `tikaSupported`, `tikaText`, `tikaTruncated`, `tikaSkippedEmbedded`, `tikaMetadata`, `tikaLanguage`, `tikaConfidence`, `tikaScore`.

`document` takes a file variable, a byte array or a stream. In an expression `${invoice}` resolves a file variable to its content, which loses the file name; the delegate keeps the typed value, so a file variable's name is used as the detection hint there. With the connector pass the name as `fileName` when it matters (see [Detect](#detect)).

### Detect

```xml
<serviceTask id="detectMediaType" name="Detect media type">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">DETECT</operaton:inputParameter>
        <operaton:inputParameter name="document">${document}</operaton:inputParameter>
        <operaton:outputParameter name="mediaType">${mediaType}</operaton:outputParameter>
        <operaton:outputParameter name="readable">${supported}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>tika</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

The media type comes from the content (magic bytes, the structure of a zip container) and, as a hint, the file name: a CSV file is `text/plain` by content and `text/csv` with the name `data.csv`. The name is `fileName`, or the name of the file variable with the delegate. Text in a legacy 8-bit charset (ISO-8859-1) without a name is not recognised as text at all (`application/octet-stream`): pass a name such as `letter.txt`.

`supported` is `true` when a parser for the detected type is on the class path, so the process can route the rest to manual handling instead of failing.

### Extract text

```xml
<operaton:inputParameter name="operation">EXTRACT_TEXT</operaton:inputParameter>
<operaton:inputParameter name="document">${document}</operaton:inputParameter>
<operaton:inputParameter name="maxChars">1500</operaton:inputParameter>
<operaton:inputParameter name="truncate">true</operaton:inputParameter>
<operaton:outputParameter name="text">${text}</operaton:outputParameter>
<operaton:outputParameter name="textTruncated">${truncated}</operaton:outputParameter>
```

The text is the body of the document (not the title of an HTML head) in reading order, lines separated by `\n`, spreadsheet cells by a tab. Leading and trailing whitespace is removed. The text is bounded by `max-text-length` (default 1 million characters): a longer text **fails** the call, unless `truncate` is `true`, which keeps the first characters and sets the output `truncated` to `true`. `maxChars` lowers the bound for one call (1 to `max-text-length`), which with `truncate=true` reads the beginning of a document. The bound counts the characters of the returned text; a run of whitespace between two pieces of text counts, trailing whitespace does not, and a trailing run of more than the bound counts as an overflow.

`password` opens an encrypted Office document (`docx`, `xlsx`, `pptx`). A document that is encrypted needs it: without it, or with a wrong one, the call fails with `'document' is encrypted and the 'password' parameter is missing or wrong`.

**Long text and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the transaction when it is flushed, and a job retry would extract again. Both surfaces therefore keep a longer text out of a string variable, with the same limit, `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start; on a database other than Oracle you may raise it up to 4000):

- The **delegate** stores `tikaText` (and every other string output) as an object value in the JSON data format when it is longer than the limit; it reads back as the same `String`.
- The **connector** stores the text in the variable named by the parameter `textVariable`, through the same conversion: a text up to the limit is a string variable, a longer one a JSON object value that reads back as the same `String`. A text over the limit **without** `textVariable` is refused at the step, before the output mapping: `The text of 'document' has 4999 characters, more than the string-variable-limit of 2000 that a string variable of the process can hold: name a variable to store it in with the parameter textVariable, or lower the text with maxChars and truncate=true`. (An output mapping reads the response of a connector as plain values, so `${text}` would become a string variable again and fail at the database when the transaction ends.)

```xml
<operaton:inputParameter name="operation">EXTRACT_TEXT</operaton:inputParameter>
<operaton:inputParameter name="document">${document}</operaton:inputParameter>
<operaton:inputParameter name="textVariable">documentText</operaton:inputParameter>
```

Both need Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`) for a text over the limit; without it the call fails with an explanation instead of the database error. `textVariable` sets the variable in the scope of the calling activity like the `resultVariable` of the data-transform connector; the output `text` is still part of the response, so map it only when the text is short. Where a plain mapping of the delegate's `tikaText` is wanted, map the typed value, which keeps the conversion (`${tikaText}` alone is unwrapped to a string):

```xml
<!-- delegate: the typed local variable keeps the JSON object value -->
<operaton:outputParameter name="documentText">${execution.getVariableLocalTyped('tikaText')}</operaton:outputParameter>
```

A text stored this way is a database row of its own (`ACT_GE_BYTEARRAY`), also in the history tables at the history levels `audit` and `full`; with the default 1 million characters a busy process grows its history accordingly. Lower `max-text-length` or use `maxChars` with `truncate=true` where the whole text is not needed.

### Extract metadata

```xml
<operaton:inputParameter name="operation">EXTRACT_METADATA</operaton:inputParameter>
<operaton:inputParameter name="document">${document}</operaton:inputParameter>
<operaton:outputParameter name="metadata">${metadata}</operaton:outputParameter>
<operaton:outputParameter name="title">${metadata['dc:title']}</operaton:outputParameter>
```

`metadata` is a `java.util.TreeMap<String, Object>` of Tika's field names, sorted by name; a field with one value is a `String`, a field with several (the recipients of an e-mail, `X-TIKA:Parsed-By`) is a `List<String>`.

- The **delegate** stores `tikaMetadata`, and the **connector** the variable named by the parameter `metadataVariable` (`<operaton:inputParameter name="metadataVariable">documentMetadata</operaton:inputParameter>`), as an object value in the **JSON data format**: Cockpit and the REST API show it as JSON, other languages' external task clients read it, no Java serialization is needed (it works on an engine with `javaSerializationFormatEnabled=false`, which the tests check), and expressions read it as a map (`${documentMetadata['dc:title']}`). It needs Spin JSON in the engine and fails with an explanation without it.
- A plain output mapping of the connector's `metadata` (as the second example above shows) reads the response as plain values, so the map becomes a **Java-serialized object variable**: Cockpit shows it only as serialized and only Java clients read it. Use `metadataVariable` for the whole map and map the fields a process needs to variables of their own (the `title` output parameter above).

The names depend on the format; the ones the tests assert:

| Format | Fields |
|---|---|
| Word | `dc:title`, `dc:creator`, `dcterms:created` (for example `2026-03-04T05:06:07Z`) |
| OpenDocument | `dc:title`, `dc:creator` (the initial creator) |
| HTML | `dc:title` (the `title` element), `dc:creator` (`meta author`), `dc:description`, `Content-Language` |
| E-mail | `dc:title` (the subject), `Message:From-Email`, `Message:From-Name`, `Message-To` (a list for several recipients), `dcterms:created` (the `Date` header) |
| all | `Content-Type`, `X-TIKA:Parsed-By` |

More than `max-metadata-entries` fields, more than `max-metadata-values` values of one field, a value longer than `max-metadata-value-length` characters, or metadata that Tika itself had to truncate fail the call; the messages name the limit, not the field (a field name can come from the document). `max-metadata-value-length` defaults to 2000, is at most 4000 and may not be above `string-variable-limit`: a value is mapped to a string variable of its own, which the database column bounds.

### Detect language

```xml
<operaton:inputParameter name="operation">DETECT_LANGUAGE</operaton:inputParameter>
<operaton:inputParameter name="text">${text}</operaton:inputParameter>
<operaton:outputParameter name="language">${language}</operaton:outputParameter>
```

`text` (a string) or `document` (read with the same rules as `EXTRACT_TEXT`), exactly one. Only the first 20 000 characters are examined. `language` is the ISO 639-1 code of the language (`en`, `de`, `fr`, ...; the Optimaize detector knows about 70), `confidence` is `HIGH`, `MEDIUM`, `LOW` or `NONE`, `score` the detector's raw score between 0 and 1. When no language can be determined (numbers only, a few words, a blank text, a document without text), `language` is `und` (BCP 47 for undetermined) and `confidence` is `NONE`: a documented result, not an error. `fileName` and `password` belong to a `document` and are rejected together with `text`. Detection is statistical and unreliable for very short texts: route on `confidence`, not on `language` alone.

### Parameters

| Parameter | Operation | Meaning |
|---|---|---|
| `operation` | all | `DETECT`, `EXTRACT_TEXT`, `EXTRACT_METADATA` or `DETECT_LANGUAGE` (case-insensitive, `-` accepted for `_`). Required. |
| `document` | all but `DETECT_LANGUAGE` with `text` | The document: a file variable, a byte array or a stream. Required for the first three operations; for `DETECT_LANGUAGE` exactly one of `document` and `text`. |
| `fileName` | all with `document` | The file name that hints at the media type. Default: the name of the file variable, if the value is one. |
| `password` | `EXTRACT_TEXT`, `EXTRACT_METADATA`, `DETECT_LANGUAGE` with `document` | Password of an encrypted document. |
| `maxChars` | `EXTRACT_TEXT` | Largest number of characters to return, 1 to `max-text-length`. Default `max-text-length`. |
| `truncate` | `EXTRACT_TEXT` | `true` keeps the first characters of a longer text, `false` (default) fails on it. |
| `textVariable` | `EXTRACT_TEXT` | Name of the process variable to store the text in (a JSON object value above the `string-variable-limit`). Needed by the connector for a text that can be longer than that limit; see [Extract text](#extract-text). |
| `metadataVariable` | `EXTRACT_METADATA` | Name of the process variable to store the metadata map in, as a JSON object value. See [Extract metadata](#extract-metadata). |
| `text` | `DETECT_LANGUAGE` | The text to examine. |

Outputs: `DETECT`: `mediaType` (without parameters, for example `application/vnd.openxmlformats-officedocument.wordprocessingml.document`), `supported`. `EXTRACT_TEXT`: `text`, `mediaType`, `truncated`, `skippedEmbedded`. `EXTRACT_METADATA`: `metadata`, `mediaType`, `skippedEmbedded`. `DETECT_LANGUAGE`: `language`, `confidence`, `score`. All: `operation`. An unknown parameter name, and a parameter that the operation does not take, fails the task with the names it knows. The `${tika}` delegate reads only the parameter names listed above from the local variables of the activity and ignores every other local variable, like the delegates of the PDF and Redis connectors: a misspelled input parameter is not reported there, it is simply missing (a required one then fails the task).

## Configuration

Spring Boot properties under `operaton.extensions.connector.tika`; the plugin has a setter of the same meaning for each (`setMaxDocumentBytes`, `setMaxTextLength`, `setParseTimeoutMillis`, `setMaxConcurrentParses`, `setMaxMetadataEntries`, `setMaxMetadataValueLength`, `setMaxMetadataValues`, `setMaxUnpackedBytes`, `setStringVariableLimit`). The plugin validates its configuration when the engine starts (every limit below its minimum stops the start, naming the limit) and is frozen from then on: a setter called after that throws an `IllegalStateException`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the starter configures the connector. |
| `max-document-size` | data size | `50MB` | Largest document accepted as input; a larger one fails the call. Minimum 1 byte, at most 2 GiB minus 9 bytes (a document is held in a byte array); anything else stops the start. |
| `max-text-length` | integer | `1000000` | Largest number of characters one text extraction returns; more fails unless the call has `truncate=true`. Minimum 1. |
| `parse-timeout` | duration | `30s` | The longest a parse may take, waiting for a free parse slot included; longer fails the call and cancels the parse. Minimum 1 ms (plugin: `parseTimeoutMillis`, in milliseconds). |
| `max-concurrent-parses` | integer | `4` | Largest number of parses that run at the same time in this engine; a call waits for a slot up to `parse-timeout`. A parse that ignores the cancellation keeps its slot until it ends. Range 1 to 1000 (a value outside it stops the engine at startup). |
| `max-metadata-entries` | integer | `500` | Largest number of metadata fields one extraction returns. Minimum 1. |
| `max-metadata-values` | integer | `100` | Largest number of values of one metadata field (the recipients of an e-mail, repeated HTML `meta` tags). Minimum 1. |
| `max-metadata-value-length` | integer | `2000` | Longest value of a metadata field in characters, 1 to 4000 and at most `string-variable-limit` (a value is mapped to a string variable of its own); anything else stops the start. |
| `max-unpacked-size` | data size | `100MB` | Largest total size of the parts of an Office Open XML or OpenDocument file after decompression, per call. Minimum 1 byte. A larger one fails the call with `suspected zip bomb`. |
| `string-variable-limit` | integer | `2000` | Longest text the delegate (and the connector's `textVariable`) stores as a string variable; longer text becomes a JSON object value (needs Spin JSON), and the connector refuses a longer text without a `textVariable`. 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. See [Extract text](#extract-text). |

The plugin also has `setRegisterDelegateBean(boolean)` (default `true`): set it to `false` where expressions resolve beans from a container (the starter does).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against Apache Tika 3.4 (`tika.version` of the extension's POM; the manifest declares its major and minor) with fixture documents generated by Apache POI and by the tests themselves. The starter is built against the Spring Boot version of the parent POM. The connector uses the public connector SPI and one engine-internal accessor (`Context.getProcessEngineConfiguration()`, to check for a JSON serializer before it stores a long text), which the tests exercise on every verified minor.

## Example

[`example/`](example/): a mail room that receives documents as file variables, detects their media type, reads the text, metadata and language of what it can read and routes each document to accounting, legal or the mail room, with an unreadable document going to manual review.

## Development

```bash
cd connectors/tika   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                      # needs Docker for the example
./mvnw -B -pl tika-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The artifact's tests need no container: they generate small documents (Word, Excel and OpenDocument files, an encrypted and a malformed Word document, a zip bomb, e-mail, HTML, text, XML with external entities) and read them back on an embedded engine (H2) and with the service directly. No binary fixture is committed. The example's integration test runs the process against PostgreSQL (Testcontainers). The password of the encrypted test document and of the example's encrypted document are throwaway values that protect nothing.

Design decisions and best guesses:

- Fresh implementation on Apache Tika 3.4 (Apache-2.0); the only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the PDF connector of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value. Every output that reaches a process variable (the delegate's outputs, `textVariable`, `metadataVariable`) passes through it and `internal/Outputs.java`.
- **Tika 3.x, not 4.x.** The issue asks for Tika 3.x; 3.4.0 is the newest 3.x release. A move to 4.x is a change of `tika.version` and the manifest, with its own verification.
- **Parser modules and licenses.** The artifact depends on `tika-core`, `tika-parser-text-module`, `-html-module`, `-xml-module`, `-miscoffice-module`, `-microsoft-module`, `-mail-module` and `tika-langdetect-optimaize`, not on `tika-parsers-standard-package`: that package adds the PDF, image, audio/video, archive, OCR, font, CAD, Apple and crypto modules (native decoders, many more transitive libraries, external program integrations). All remaining dependencies are Apache-2.0 (Tika, POI, Commons, Jackcess, Apache James mime4j, java-libpst, xmlbeans, Optimaize language-detector with its Guava and JSONIC), MIT (jsoup, Bouncy Castle) or BSD-3-Clause (curvesapi, the Jakarta XML Binding and Activation runtimes, including angus-activation, under their EDL 1.0); `NOTICE` lists them. **`juniversalchardet` is excluded**: the Tika text module declares it, but it is tri-licensed MPL 1.1 / GPL 3.0 / LGPL 3.0, which `docs/conventions/licensing-and-attribution.md` does not allow without a decision. Tika's ICU-derived charset detector remains (ICU License, permissive; `NOTICE`).
- **A charset detector of our own for ASCII.** Without `juniversalchardet` Tika's remaining statistical detector guessed an EBCDIC charset (`IBM500`) for short pure-ASCII documents (a one-line text, a small HTML page). `AsciiEncodingDetector` decodes a document whose first 8192 bytes are printable ASCII as UTF-8 and runs after the declared charset of HTML and before the statistical detector. Legacy 8-bit text without a file name is then not recognised as text (`application/octet-stream`) and fails loudly; with a name (`letter.txt`) the statistical detector reads ISO-8859-1 correctly. The charset detection of other, short, non-ASCII text without a declared charset stays a guess: declare the charset in the document (HTML meta, e-mail header) or convert to UTF-8 before the process.
- **Four operations in one connector id** with an `operation` parameter, like the PDF connector, plus a delegate with the same parameters. `DETECT` also returns `supported`, so a process can route unsupported types without an error path.
- **Failures are exceptions**, no BPMN error: an unreadable, encrypted or hostile document is a defect of the data or the model, not a business outcome, and a BPMN error would need an error code contract per failure. A process that wants to branch can test `supported` first, or catch the exceptions with an error boundary on its own delegate.
- **Truncation is an opt-in per call** (`truncate=true`), never a configuration switch: a lossy result must be visible in the model that asks for it (ERR-6). The text of a longer document fails by default.
- **Text limit default 1 million characters** (the PDF connector allows 10 million): the text is held in memory and, over the `string-variable-limit`, stored as a database row by the delegate; a million characters is about 500 pages. A best guess; the limit is a property.
- **Parse timeout and slots.** Tika parsers cannot be interrupted from outside. Each parse runs on a daemon thread; on timeout the thread is interrupted and the SAX handler aborts at the next event, and a parser that never reaches the handler keeps its permit of `max-concurrent-parses` until it ends, so a hostile document can occupy at most that many threads, never more. A call that gives up (timeout, interrupt) before its parse started returns its slot itself and the parse never runs; a slot is returned exactly once on every path.
- **Parse timeout, operational notes.** Cooperative cancellation happens in the SAX handlers, at every element and every run of text the parser emits (a parser that never emits either, or is blocked in native or library code, is not cancellable). Keep `parse-timeout` below the lock duration of the job: the wait for a parse slot counts against the same deadline (slot wait and parse share one `parse-timeout`) and holds the job. A call that hits the timeout (the slot wait counts: the message says `waiting for a slot included`) is a failed attempt of the job and uses a retry. A parse that never reaches a check keeps its slot until it ends; the connector then refuses calls with `No parse slot became free within N ms: M parses are running (max-concurrent-parses)` once all slots are stuck, until those parses end, and logs a WARN naming the operation, the timeout and the free slots (no document content) when a started parse is abandoned. Set the Spring property with a unit (`parse-timeout=30s`); a bare number is read as milliseconds. A timeout of any size is accepted (the deadline arithmetic saturates). The starter's `TikaService` bean is closed by the plugin, not by Spring, so it outlives the job executor on shutdown.
- **Parse warnings fail the call.** Tika's tolerant mode records a malformed part as `X-TIKA:EXCEPTION:*` metadata and returns an empty or partial text; a process that routes on text must not mistake that for an empty document.
- **Metadata as a JSON object value, not a Java-serialized `TreeMap`.** It maps directly to expressions (`${metadata['dc:title']}`), reads in Cockpit and the REST API and needs no Java serialization (which engines may disable); the price is a dependency on Spin JSON for the map, which the engine needs for a long text anyway. The connector's plain output mapping still yields a Java object variable (see [Extract metadata](#extract-metadata)).
- **`und` instead of an error** when the language cannot be determined: a numbers-only document is a normal input of a mail room, not a failure. `confidence` is `NONE` then.
- **Language detection examines 20 000 characters**, the size Optimaize works with by default; the language of the rest of a long document is not looked at.
- **A text over the limit is refused by the connector instead of failing late.** The alternatives were a `resultVariable`-like parameter only (as in the data-transform connector, which documents the late failure) or converting the response, which the output mapping would unwrap; a loud early refusal that names `textVariable` and `maxChars` was chosen, so no retry repeats a parse that ends in a database error.
- **Charset detection looks at the first 8 KiB.** `AsciiEncodingDetector` and Tika's own statistical detectors decide on the beginning of a document: a legacy 8-bit text, HTML or e-mail whose first 8 KiB are plain ASCII and whose accented bytes come later is decoded as UTF-8, and those bytes become U+FFFD without an error. Declare the charset in the document (HTML meta, e-mail header) or convert to UTF-8.
- Known limitations: no PDF, image or archive parsing (add the Tika module, see [Add a parser](#add-a-parser); the PDF connector covers PDF), no OCR, no external program is started, a document of more than `max-document-size` is refused rather than streamed (everything is in memory), the charset of short non-ASCII text without a declaration is a guess (mitigation above), and Tika's metadata field names are Tika's, not a stable schema of this extension (the table under [Extract metadata](#extract-metadata) lists the ones the tests assert).

Untested, stated so that nobody relies on them: the console output of POI through Log4j 2 (see Logging above); the Oracle limit of 2000 characters (the tests run on H2, whose column is 4000 wide, and exercise the same code with a limit of 2000); the legacy binary `doc` and `ppt` and the other formats of Tika's miscellaneous Office module beyond `odt`; Operaton versions other than the three of the compatibility matrix.
