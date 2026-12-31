# Archive (ZIP, TAR, GZIP)

Create, extract and list ZIP, TAR and GZIP archives of file variables in service tasks, with limits against path traversal and decompression bombs.

## When to use

- A process **receives an archive** (an upload portal, a mail attachment, a file transfer) and needs its documents as file variables, or needs to check what it contains before it goes on.
- A process must **hand several documents over as one file**: a download bundle, an export for an archive system, a delivery to a partner.
- A process must compress one file with **gzip**, or read one that arrives compressed.

Not for: archives larger than the configured limits (everything is held in memory, see [Behaviour worth knowing](#behaviour-worth-knowing)), password-protected archives (encrypted entries are refused), formats other than ZIP, tar and gzip (7z, RAR, bzip2 or xz tar files), or unpacking onto a file system. For very large or encrypted archives run a file-processing service next to the engine and call it with the REST or HTTP connectors.

Transactions and retries: the connectors write nothing outside the engine. Every result is a process variable, written in the engine transaction of the task, so a rollback discards it and a retried job (at-least-once) simply runs the operation again: `archive-list` and `archive-extract` give the same result for the same archive, and `archive-create` gives the same entries with a new modification time. No operation needs to be made idempotent by the process. Details: [Behaviour worth knowing](#behaviour-worth-knowing).

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident (inside an `asyncBefore`/`asyncAfter` job) or the engine call fails and rolls back. There is no BPMN error and no partial result: a refused entry or an exceeded limit fails the whole call and stores no variable. **Messages never contain entry names, file content or other data of the archive** (they are stored in the database and shown in Cockpit): an entry is named by its position (`Entry 3 is a symbolic link: links are refused`), a limit by its property (`The archive has more than 1000 entries (max-entries)`). A library failure keeps the class name and stack frames of the library exception as the cause, but not its message, which can quote entry names. |
| Hostile archives | Refused, whatever the format: a path that could leave the directory the archive is unpacked into ("zip slip": an absolute path, a Windows drive, a `..` segment, a backslash), a colon (a Windows drive or alternate data stream), a Windows device name as a path segment (`CON`, `PRN`, `AUX`, `NUL`, `COM1`-`COM9`, `LPT1`-`LPT9`, also with an extension such as `nul.txt`), a segment ending in a dot or a space (Windows drops it), control characters, bidirectional, zero-width and TAG (U+E0000 to U+E007F) format characters (they disguise a name, `invoice\u202Efdp.exe`), a name longer than 1024 characters, two entries whose paths are equal ignoring case and Unicode normalization (`Report.txt` and `report.TXT`, NFC and NFD forms: a case-insensitive or normalizing file system would unpack them onto one file), a path that is a file in one entry and a folder in another, symbolic and hard links, devices and FIFOs, encrypted ZIP entries, ZIP compression methods Commons Compress cannot read, stored ZIP entries with a data descriptor (their end can only be guessed), and a ZIP whose local headers and central directory disagree: every central directory name (and Unicode path extra field) is checked like an entry path, the entry counts must match, and each entry must have the same name, method, sizes and CRC-32 in both. ZIP entry names are read as stored (UTF-8), not from a Unicode path extra field. The same path checks apply when an archive is created, so the connector never writes such an archive either. |
| Decompression bombs | Sizes are counted from the bytes actually expanded, never taken from the headers, which an attacker writes. The expansion stops at the first exceeded limit: `max-entries`, `max-entry-size`, `max-total-size`, or `max-compression-ratio` (uncompressed bytes per compressed byte, checked once more than 1 MiB were expanded, because small blank files compress by more than any sensible ratio). The tar records the library expands by itself before it returns an entry (PAX headers, GNU long names and links, sparse maps) are counted too: at most 1 MiB of header records per entry, and the whole tar stream at most `max-total-size` plus 4 KiB per entry and 20 KiB at the end, so a small gzip that expands into a huge PAX header or long name is refused like any other bomb. |
| Memory and time | Everything is held in memory: the archive, the files of an extraction or a creation, the result. Each call runs on a worker thread under `parse-timeout` (the wait for a free slot included; the inputs are read from the file variables on the caller's thread before that) and at most `max-concurrent-parses` calls run at the same time; a call that times out stops at its next entry or 8 KiB chunk. An extracted file is held once (its buffer is sized from the declared size, bounded by the limits, and handed over without a copy). The slot is released when the archive is read, but the files stay in memory until the engine has written them, so plan the heap per engine, see [Sizing the heap](#sizing-the-heap). |
| Entry paths | Normalized: `/` separators, no leading `./`, no empty or `.` segments (`./docs//a.pdf` becomes `docs/a.pdf`). The root directory entry (`./`, from `tar -C dir .`) is counted against `max-entries` but not listed. |
| Idempotency | No side effect outside the process: a retried task extracts or creates the same content again. Created archives carry the time of the call as the modification time of their entries, so the bytes of two runs differ. |
| Variables | A file variable keeps its name and mime type only when it is passed as a typed value: `archiveVariable`, `fileVariables` and `variablePrefix` work with process variables by name for that reason. An expression `${upload}` resolves a file variable to its content (a stream), so `archive` given as `${upload}` loses the file name. |

### Sizing the heap

Worst case of one engine, with `T` = `max-total-size`, `A` = `max-archive-size`, `S` = `max-concurrent-parses` and `J` = the job executor's (or other callers') threads that run archive tasks:

- while archives are read: `S × (A + T)` (each running call holds its archive and its expanded files);
- after a slot is released, until the transaction commits: each finished `archive-extract` call holds its files (`T`) and the engine copies each file variable once more into its byte array entity when it writes it, so up to `2 × T` per thread;
- `archive-create` and the input of `archive-extract` and `archive-list` are read into memory on the calling thread before a slot is taken (each at most `max-archive-size`, or `max-total-size` for the files `archive-create` bundles), so the callers' threads `J` hold up to `A` or `T` each at that moment, outside the `S` bound; the created archive is held as well (at most `max-archive-size`: the writing stops at the first byte beyond it and fails the creation);
- together, about `S × (A + T) + J × 2 × T`, plus `J × max(A, T)` for the inputs read before a slot is free.

With the defaults (`A` = 50 MB, `T` = 100 MB, `S` = 4) and 3 job threads that is 600 MB + 600 MB = 1.2 GB. For an engine with a smaller heap lower `max-total-size` first (it is the factor that appears twice), then `max-concurrent-parses`; an upload portal rarely needs more than `max-total-size: 50MB` and `max-concurrent-parses: 2`. `archive-list` keeps no content, so a process that only checks archives needs only `S × A` plus a small buffer per call.

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.archive</groupId>
  <artifactId>archive-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin after the connect plugin. It hands the configured limits to the three connectors and adds the delegate beans to the engine:

```java
ArchivePlugin archive = new ArchivePlugin();
archive.setMaxEntries(500);
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(archive);
```

Without the plugin the connectors fail every call with a message that names it. The Operaton Connect registry is JVM-wide, so use one plugin per JVM. `archive.close()` stops the worker threads after the engine is closed (they are daemon threads that end 30 seconds after their last call in any case).

Spring Boot: the starter registers the plugin and the delegate beans from the properties under [Configuration](#configuration), and closes the plugin with the context; set `operaton.extensions.connector.archive.enabled=false` to switch it off. The engine needs Spin JSON (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`) for `entriesVariable` and the list outputs of the delegates.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.archive</groupId>
  <artifactId>archive-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Shared engine or distribution: put `archive-connector` and its dependencies (`commons-compress`, `commons-io`, `commons-lang3`, `commons-codec`) into the engine's `lib` folder, make sure `operaton-engine-plugin-connect` is active, and add the plugin to `bpm-platform.xml`:

```xml
<plugin>
  <class>io.github.kthoms.operaton.connector.archive.ArchivePlugin</class>
  <properties>
    <property name="maxArchiveBytes">20971520</property>
    <property name="maxEntries">500</property>
  </properties>
</plugin>
```

## Usage

Three connectors, `archive-create`, `archive-extract` and `archive-list`, and a delegate for each: `${archiveCreate}`, `${archiveExtract}`, `${archiveList}`.

A process author reaches no system outside the engine with them: they read and write only process variables and the archive bytes passed in, open no network connection and no file, and take no credentials.

### Create an archive

```xml
<serviceTask id="bundleDocuments" name="Bundle documents">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="format">ZIP</operaton:inputParameter>
        <operaton:inputParameter name="fileVariables">invoice, terms</operaton:inputParameter>
        <operaton:inputParameter name="fileName">order-4711.zip</operaton:inputParameter>
        <operaton:inputParameter name="resultVariable">bundle</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>archive-create</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

`fileVariables` names process variables that hold file values (the entry path is the file name) or byte arrays (the entry path is the variable name). To choose the paths yourself, pass `files`, a map of entry path to content; the content is a file variable, a byte array or a stream:

```xml
<operaton:inputParameter name="files">
  <operaton:map>
    <operaton:entry key="report/summary.txt">${summary}</operaton:entry>
    <operaton:entry key="report/data.csv">${data}</operaton:entry>
  </operaton:map>
</operaton:inputParameter>
```

The entries follow the iteration order of the map; an `operaton:map` does not keep the order of its entries, a map built by a bean (a `LinkedHashMap`, as in the example) does. `files` also takes a list of file values, named by their file names. `GZIP` compresses exactly one file; its name is written into the gzip header when ISO-8859-1 can encode it (the header's charset) and left out otherwise.

### Extract an archive

```xml
<serviceTask id="extractUpload" name="Extract upload" operaton:asyncBefore="true">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="archiveVariable">upload</operaton:inputParameter>
        <operaton:inputParameter name="variablePrefix">document</operaton:inputParameter>
        <operaton:inputParameter name="entriesVariable">documents</operaton:inputParameter>
        <operaton:outputParameter name="documentCount">${fileCount}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>archive-extract</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

Each file becomes a file variable `document1`, `document2`, ... in archive order, with the entry path as its file name and a mime type guessed from the extension (`application/octet-stream` when unknown). Directories create no variable. `documents` lists every entry, each file with the variable that holds it. Without `variablePrefix` the files are available to output mappings only, as the list `files` (`${files[0]}` is a file value). The format is detected from the content unless `format` is given; a gzip file whose header names no file gets the archive's file name without `.gz`, or `data` when the archive has no file name.

### List an archive

`archive-list` reads an archive the same way, under the same limits, and discards the content: use it to check an upload before anything is stored.

```xml
<operaton:inputParameter name="archiveVariable">upload</operaton:inputParameter>
<operaton:inputParameter name="entriesVariable">uploadEntries</operaton:inputParameter>
<operaton:outputParameter name="uploadFiles">${fileCount}</operaton:outputParameter>
```

An entry is a map: `name` (the normalized path), `directory` (boolean), `size` (uncompressed bytes, as counted), `lastModified` (ISO-8601 instant, or `null` when the archive records none) and, after an extraction with `variablePrefix`, `variable` on files. An empty archive has no entries; that is a result, not an error.

### Delegates

The delegates take the same parameters as input parameters of the service task and read only those from the local variables of the activity; other local variables are left alone, except `token`, `password`, `secret` and `url` (case-insensitive), which are refused because credentials and endpoints are configuration. They store the outputs as local variables: `archiveFile` (the created archive), `archiveEntryCount`, `archiveSize`, `archiveFormat`, `archiveEntries`, `archiveFileCount`, `archiveTotalSize`, `archiveFileVariables`. Lists are stored as JSON object values (Spin JSON). `${archiveExtract}` needs `variablePrefix`, because the list of files cannot be stored as a variable. A file value keeps its name only when mapped typed:

```xml
<serviceTask id="createTar" operaton:delegateExpression="${archiveCreate}">
  <extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="format">TAR_GZ</operaton:inputParameter>
      <operaton:inputParameter name="fileVariables">invoice, terms</operaton:inputParameter>
      <operaton:outputParameter name="bundle">${execution.getVariableLocalTyped('archiveFile')}</operaton:outputParameter>
    </operaton:inputOutput>
  </extensionElements>
</serviceTask>
```

### Parameters

| Parameter | Connector | Type | Default | Meaning |
|---|---|---|---|---|
| `format` | `archive-create` | string | required | `ZIP`, `TAR`, `TAR_GZ` (also `TGZ`, `tar.gz`) or `GZIP`, case-insensitive. |
| `files` | `archive-create` | map of string to file value, byte array or stream; or list of file values | none (one of `files`, `fileVariables` is required) | The files of the archive: entry path to content, or file values named by their file names. |
| `fileVariables` | `archive-create` | comma-separated string or list of strings | none (one of `files`, `fileVariables` is required) | Names of process variables holding file values (entry path: the file name) or byte arrays (entry path: the variable name). |
| `fileName` | `archive-create` | string | `archive.zip`, `archive.tar`, `archive.tar.gz`, or `<file>.gz` for `GZIP` | File name of the archive, without a path. |
| `resultVariable` | `archive-create` | string (variable name) | none: the archive is only the output `archive` | Process variable that receives the archive as a file value. |
| `format` | `archive-extract`, `archive-list` | string | detected from the content (ZIP, gzip, a tar inside gzip, POSIX tar) | As above. A tar archive without the POSIX `ustar` signature needs `TAR` or `TAR_GZ`. |
| `archive` | `archive-extract`, `archive-list` | file value, byte array or stream | none (one of `archive`, `archiveVariable` is required) | The archive. |
| `archiveVariable` | `archive-extract`, `archive-list` | string (variable name) | none (one of `archive`, `archiveVariable` is required) | Name of the process variable holding the archive; keeps its file name for a gzip file without a name in its header. |
| `variablePrefix` | `archive-extract` | string (variable name) | none: no file variables, the files are only the output `files`; required by `${archiveExtract}` | Each file is stored as the file variable `<variablePrefix><n>`, n from 1. Pattern `[A-Za-z_][A-Za-z0-9_]*`. A variable of the same name is overwritten, as with every output mapping (a name from an earlier call, or from another source, is lost); choose a prefix no other variable of the scope starts with. |
| `entriesVariable` | `archive-extract`, `archive-list` | string (variable name) | none: the entries are only the output `entries` | Process variable that receives the entries as a JSON object value (needs Spin JSON). |

The delegates take exactly these parameters, as input parameters of the service task; they have no parameter of their own.

Outputs: `archive-create`: `archive` (file value), `entryCount`, `size` (bytes). `archive-extract` and `archive-list`: `format`, `entries`, `entryCount` (directories included), `fileCount`, `totalSize` (uncompressed bytes); `archive-extract` also `files` (list of file values) and, with `variablePrefix`, `fileVariables` (the variable names). An unknown parameter name fails the connector call. A plain output mapping of `${entries}` stores a Java list, which needs Java serialization in the engine; use `entriesVariable` instead.

## Configuration

Spring Boot properties under `operaton.extensions.connector.archive`; the plugin has a setter for each (`setMaxArchiveBytes`, `setMaxEntries`, `setMaxEntryBytes`, `setMaxTotalBytes`, `setMaxCompressionRatio`, `setParseTimeoutMillis`, `setMaxConcurrentParses`, in bytes and milliseconds). The plugin validates its configuration when the engine starts (a limit below 1, or `max-concurrent-parses` above 1000, stops the start, naming the property) and is frozen from then on: a setter called after that throws an `IllegalStateException`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the starter configures the connector. |
| `max-archive-size` | data size | `50MB` | Largest archive accepted as input, and largest archive `archive-create` produces (a longer one fails the creation, naming the limit). Minimum 1 byte. |
| `max-entries` | integer | `1000` | Largest number of entries of an archive that is read or created, directories included. Minimum 1. |
| `max-entry-size` | data size | `50MB` | Largest uncompressed size of one entry. Minimum 1 byte. |
| `max-total-size` | data size | `100MB` | Largest uncompressed size of all entries of one archive together. Minimum 1 byte. |
| `max-compression-ratio` | integer | `100` | Largest ratio of uncompressed to compressed bytes an archive may expand by, checked once more than 1 MiB were expanded. Minimum 1. |
| `parse-timeout` | duration | `30s` | The longest one call may take, waiting for a free slot included; longer fails the call and cancels it. Minimum 1 ms. In Spring use a unit (`30s`, `2m`); a bare number is milliseconds (plugin: `parseTimeoutMillis`). |
| `max-concurrent-parses` | integer | `4` | Largest number of calls (create, extract, list) that run at the same time in this engine; a call waits for a slot up to `parse-timeout`. 1 to 1000. |

Plugin only: `registerDelegateBeans` (boolean, default `true`): whether `preInit` adds the delegates to the engine's expression beans (`ProcessEngineConfigurationImpl#getBeans()`); the starter sets it to `false` and declares Spring beans instead.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The starter is built against the Spring Boot version of the parent POM. Besides the public connector SPI the connector uses two engine-internal accessors, `Context.getBpmnExecutionContext()` (the variable scope for `archiveVariable`, `fileVariables`, `variablePrefix`, `resultVariable` and `entriesVariable`) and `Context.getProcessEngineConfiguration()` (to check for a JSON serializer before a list is stored), which the engine tests exercise on every verified minor.

## Example

[`example/`](example/): a document submission portal. An applicant's ZIP upload is listed and checked for the required documents, extracted into file variables, reviewed by a clerk and answered with a ZIP of the decision letter and the documents; a zip-slip upload ends in an incident. Run it from `connectors/archive` with its own `./mvnw`, see the example's README.

## Development

```bash
cd connectors/archive   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                         # needs Docker for the example
./mvnw -B -pl archive-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The artifact's tests need no container: they write real archives with Commons Compress, among them crafted hostile ones (zip slip with `..` and absolute paths, symbolic and hard links, devices, the ZIP encryption flag, an entry hidden from the central directory, bombs that break the ratio, the total size and the entry count), and run the connectors and delegates on an embedded engine (H2) up to the incident. The example's integration test runs the process against PostgreSQL (Testcontainers).

Design notes and best-guess decisions:

- Fresh implementation; nothing is ported. **Library**: Apache Commons Compress 1.28.0 (Apache-2.0) with its dependencies commons-io, commons-lang3 and commons-codec (Apache-2.0); Spring Boot does not manage it, so the version is the property `commons-compress.version`. The JDK's `java.util.zip` was considered: it has no tar, and its `ZipInputStream` does not expose the Unix file type that marks a symbolic link.
- **Three connectors and three delegates** (`archive-create`, `archive-extract`, `archive-list`), one per operation, as `CODE-7` asks and `connectors/mongodb` does; the parameter handling, limits and worker threads follow `connectors/pdf` and `connectors/tika`.
- **ZIP is streamed, after a walk of its central directory.** `ZipArchiveInputStream` reads entry by entry, so the entry count and every size are counted as the data is expanded. The Unix file type (a symbolic link) is recorded only in the central directory, so `ZipCentralDirectory` walks it first, in memory: it refuses links and encrypted entries, checks every name, counts the entries against `max-entries` before it keeps a small record (name, method, sizes, CRC-32) of each, and requires its count to match the end record. The reader then compares every streamed entry with its record (name, method, sizes, CRC-32), after the entry's data descriptor is read, and refuses a difference. `ZipFile`, which reads the central directory too, was not used because it builds a full entry object for every central directory record before any limit can apply.
- **Messages name positions, not names**: entry names are data of the archive (a file name can carry a person's name or a case number), so they stay out of incidents and logs, as the PDF and Tika connectors keep document content out.
- **Not supported, by decision**: encrypted ZIP entries (no password is ever handled, so a password-protected upload is refused instead of half-read); 7z, RAR, bzip2 and xz (each format adds a decoder with its own bomb surface; add them when a process needs them); unpacking to the file system (the connector produces file variables only; the path rules still refuse what would escape a directory, for the tools that receive the files later).
- **gzip without a file name**: the entry takes the archive's file name without `.gz`/`.gzip`, or `data`. This is a documented name, as `gunzip` names its output after the input.
- **The ratio threshold of 1 MiB** is a constant, not a property: below it the other limits already bound the work, and a configurable threshold would let a deployment switch the ratio check off by accident.
- **The connectors fail without the plugin** instead of falling back to default limits, so a missing plugin is found at the first call and not after a bomb.
- **No string variables**: the connector stores file values, numbers and JSON lists, never long text, so it does not need the `string-variable-limit` handling of the text-producing connectors.
- Known limitation: everything is in memory, so the limits must fit the heap; the formula and sizing advice are under [Sizing the heap](#sizing-the-heap).
