# Spreadsheet connector

Read CSV and XLSX files into lists of maps and write them back in service tasks, with typed columns, header mapping and limits against hostile files.

## When to use

- A process receives a **CSV or Excel file** (price list, order import, customer export, bank statement) and needs its rows as process data: a list of maps, one per row, keyed by column name, with cells converted to the types the process works with (`Long`, `BigDecimal`, `LocalDate`, `Boolean`, ...).
- A process must **produce a CSV or Excel file** from rows it holds (a report, an export for another system, a list of rejected records for a person to fix), delivered as a file variable.
- The file comes from outside, so it must be read **defensively**: bounded rows, columns, cell size and file size, a zip bomb guard for XLSX, no entity expansion, an explicit charset, and an option that keeps formulas from running when somebody opens a CSV you wrote.

Not for: Excel features beyond cell values (formulas are read as their last computed value and are never evaluated, written files have no formulas, styles beyond a bold header and date formats, charts, pivot tables, macros), the legacy `.xls` format (save it as XLSX or CSV), password-protected workbooks, streaming of files that do not fit in memory (everything is held in memory, bounded by the limits), or deciding what the data means: the connector reads and writes rows, validation belongs in the process (a delegate, a DMN table, a script). To turn an Excel sheet into a decision table, use the [DMN from Excel plugin](../../plugins/dmn-xlsx/README.md).

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident, or the engine call fails and rolls back. There is no BPMN error and no partial result. Messages name the parameter, the row and the column (a row of an XLSX file is the sheet row, as Excel numbers it; a row of a CSV file is the number of the record, counting the header and not counting empty lines, so a quoted field that spans lines is one record). **Error and incident messages never contain cell values or document content** (they are stored in the database and shown in Cockpit); a library failure is reported by the library's exception class only, and the stack trace keeps its frames but neither its message nor its causes. Column names from the file appear only when they look like identifiers (letters, digits, space, `_`, `.`, `-`, at most 60 characters), else the column letter is used; sheet names are treated the same way. The failures are deterministic (the same file fails again), so a retry of a bad upload only repeats the failure before the incident: give such a task a retry cycle of `R1` (one attempt), or check the file in a delegate upstream. |
| Empty cells | **Blank means empty**: a cell without a value or an empty CSV field (no characters at all) is `null` in the row map, whatever the column type, and a row whose cells are all empty is skipped. A cell that holds only spaces is **text**, not blank: it stays a string in a text column, makes its row a row, and fails a number, date or boolean column (`is not a number`) instead of being read as empty. Writing an empty string produces an empty cell, which reads back as `null`: the empty string is not round-tripped. A document without any non-empty row fails with `has no header row` when `hasHeader` is `true`; a file with only a header row gives zero rows. |
| Rows | Every row is a `LinkedHashMap` in column order; a row shorter than the header has `null`s for the missing columns; a value in a column without a header fails (nothing is dropped). A header that is empty or occurs twice fails. |
| Output | `rows` is a list of maps, stored by the engine as an object variable in the Java serialization format. **This works with a default engine configuration**: `javaSerializationFormatEnabled` stays `false` (its default in 2.0.0, 2.1.6 and 2.2.3; the engine consults it only for values handed in as already serialized data, `VariableUtil.isJavaSerializationProhibited`, not for objects a delegate or connector sets), and `ProcessTest` runs on that default. What a consumer cannot do is read the list as JSON: Cockpit and the REST API show the serialized form unless they are allowed to deserialize it, and a process that must expose rows as JSON converts them in a script or delegate. Only JDK types are stored (`ArrayList`, `LinkedHashMap`, `String`, `Long`, `Double`, `BigDecimal`, `Boolean`, `java.time`), so no class of this extension is needed to read it back. `READ` of an XLSX also returns the sheet name. `WRITE` returns a file value; with `resultVariable` it is also stored as a file variable of that name. An output mapping `${document}` alone stores only the content, as a byte array, because expressions resolve a file value to its content. |
| Idempotency | Neither operation has a side effect outside the process: the same input gives the same output, so a retried task is safe. |
| Limits | Exceeding a limit fails the task; nothing is truncated (see [Configuration](#configuration)). |
| Hostile files | An XLSX file is inflated once, in memory, by the connector's own zip reader, which counts the bytes it actually inflates (never the sizes a header declares) and fails when the archive has more parts than `max-zip-entries`, more than `max-uncompressed-size` bytes after decompression, or two parts of the same name; Apache POI is then handed those same inflated parts, so it parses exactly what was checked (the central directory of the archive is not consulted by either). POI rejects `DOCTYPE` declarations in the XML parts, so entity expansion and external entities are not processed (checked with POI 5.5.1 for the sheet, shared strings, workbook, styles and content types parts). **What is bounded before POI builds its object model is the decompressed size only.** Rows, columns, cells (`max-cells`) and the length of a text cell are enforced while the model is walked, after it exists, so for XLSX the heap is governed by `max-uncompressed-size`, see [Memory](#memory). For a CSV the limits are enforced record by record while parsing, and the document itself is bounded by `max-document-size`. A CSV is decoded in an explicit charset and **fails on bytes that are invalid in it** instead of replacing them. **Every read (CSV and XLSX) runs on a pooled daemon thread under a deadline (`parse-timeout`) and a bound on concurrent reads (`max-concurrent-parses`)**, so a pathological workbook cannot hold the engine thread past the timeout. |
| Formula injection | A CSV field that starts with `=`, `+`, `-`, `@`, a tab or a carriage return is run as a formula by Excel when somebody opens the file. With `escapeFormulas=true`, a CSV `WRITE` prefixes such **text** (and header texts) with an apostrophe (OWASP's recommendation); the apostrophe counts against `max-cell-length`. **The default is `false`**, because the prefix changes the data (`-5-pack` becomes `'-5-pack`) and the usual consumer of a written CSV is a machine (an ERP import, a database load) that would store the apostrophe. **Turn it on when the CSV is opened by a person in a spreadsheet application and any of its text can come from outside the process** (a previously read upload, a form field, a supplier's data); leave it off for files that feed another system. Numbers are never escaped. It applies to CSV only: an XLSX text cell is stored as a string and Excel never evaluates it, so nothing would be gained and the data would change; `escapeFormulas` on an XLSX `WRITE` therefore fails the task like any parameter that does not apply to the format. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.spreadsheet</groupId>
  <artifactId>spreadsheet-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin next to the connect plugin (the order does not matter). It validates the limits at startup, makes the `spreadsheet` connector use them and exposes the `spreadsheet` delegate bean:

```java
SpreadsheetConnectorPlugin spreadsheet = new SpreadsheetConnectorPlugin();
spreadsheet.setMaxRows(10_000);
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(spreadsheet);
```

Without the plugin, the `spreadsheet` connector still works with the default limits and logs a warning once; the delegate needs the plugin. The Operaton Connect registry keeps one connector instance per JVM, but the connector looks up the plugin of the engine that runs the call, so **every engine of a JVM keeps its own limits**: a second engine or plugin neither replaces nor weakens the limits of the first.

Spring Boot: the starter configures everything from properties.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.spreadsheet</groupId>
  <artifactId>spreadsheet-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Shared engine or distribution: put `spreadsheet-connector` and its dependencies (`poi`, `poi-ooxml`, `poi-ooxml-lite`, `xmlbeans`, `commons-csv`, `commons-io`, `commons-compress`, `commons-collections4`, `commons-codec`, `commons-math3`, `SparseBitSet`, `curvesapi`, `log4j-api`) into the engine's `lib` folder, make sure `operaton-engine-plugin-connect` is active, and add the plugin to `bpm-platform.xml` (`org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` entry with class `io.github.kthoms.operaton.connector.spreadsheet.SpreadsheetConnectorPlugin` and its properties).

## Usage

One connector id `spreadsheet` with an `operation` parameter. The delegate `${spreadsheet}` takes the same parameters as input parameters of the service task and returns its outputs as local variables `spreadsheetRows`, `spreadsheetRowCount`, `spreadsheetHeaders`, `spreadsheetSheet`, `spreadsheetDocument`, `spreadsheetSize`. (Do not name a process variable `spreadsheet`: it would shadow the delegate bean in expressions.)

### Read

```xml
<serviceTask id="readPriceList" name="Read price list">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">READ</operaton:inputParameter>
        <operaton:inputParameter name="documentVariable">priceList</operaton:inputParameter>
        <operaton:inputParameter name="sheet">Prices</operaton:inputParameter>
        <operaton:inputParameter name="headerMapping">
          <operaton:map>
            <operaton:entry key="Item no.">sku</operaton:entry>
            <operaton:entry key="Unit price">price</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:inputParameter name="columnTypes">
          <operaton:map>
            <operaton:entry key="Unit price">DECIMAL</operaton:entry>
            <operaton:entry key="Valid from">DATE</operaton:entry>
          </operaton:map>
        </operaton:inputParameter>
        <operaton:outputParameter name="prices">${rows}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>spreadsheet</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

The document is `documentVariable` (the name of a process variable holding a file value, a byte array or a stream; the format is then taken from the file name's `.csv` or `.xlsx`) or `document` (an expression such as `${upload}`, which resolves a file variable to its content and so needs `format`). **The format is never guessed**: without a usable file name `format` is required.

Column types turn cells into Java types. Without a type a cell keeps its natural type: CSV text stays text; in XLSX text stays text, a number is a `Long` when it is integral and a `Double` otherwise, a date is a `LocalDateTime`, a boolean a `Boolean`, a formula its last computed value (an error value, or a formula without a computed value, fails).

| Type | Java type | CSV text | XLSX cell |
|---|---|---|---|
| `STRING` | `String` | as it is | the text; a number or date as Excel shows it (a zip code `01234` keeps its zero) |
| `INTEGER` | `Long` | whole number, `1e3` allowed | integral number |
| `DECIMAL` | `BigDecimal` | number, `decimalSeparator` applies | number (its shortest decimal form) |
| `DOUBLE` | `Double` | finite number | number |
| `BOOLEAN` | `Boolean` | `true` or `false`, any case | boolean cell or that text |
| `DATE` | `LocalDate` | ISO `yyyy-MM-dd` or `dateFormat` | date cell without a time of day (a time of day fails) |
| `DATETIME` | `LocalDateTime` | ISO `yyyy-MM-ddTHH:mm:ss` or `dateFormat` | date cell |

CSV: `charset` (default `UTF-8`, a byte order mark is dropped), `delimiter` (one character, `\t` for tab; default `,`), quotes follow RFC 4180. A document without a header row: `hasHeader=false`, with `headers` naming the columns, else they are named `A`, `B`, `C`, ...

### Write

```xml
<operaton:inputParameter name="operation">WRITE</operaton:inputParameter>
<operaton:inputParameter name="rows">${accepted}</operaton:inputParameter>
<operaton:inputParameter name="columns">sku, price, validFrom</operaton:inputParameter>
<operaton:inputParameter name="fileName">accepted-prices.csv</operaton:inputParameter>
<operaton:inputParameter name="delimiter">;</operaton:inputParameter>
<operaton:inputParameter name="escapeFormulas">true</operaton:inputParameter>
<operaton:inputParameter name="resultVariable">acceptedPrices</operaton:inputParameter>
```

`rows` is a list of maps with string keys. `columns` selects and orders the keys (rows may have more keys; a missing key is an empty cell); without it every key of every row is written in order of first appearance. `headerMapping` renames keys to header texts. Values: `null`, strings, booleans, integers, `BigInteger`, `BigDecimal`, `Double`/`Float` (finite), `LocalDate`, `LocalDateTime`, `Instant`, `OffsetDateTime`, `ZonedDateTime`, `java.util.Date`; any other type fails the task. CSV writes dates in ISO-8601 (zone-aware values with their offset) and numbers in plain notation; XLSX writes numbers as number cells and dates as date cells (`yyyy-mm-dd` or `yyyy-mm-dd hh:mm:ss`; zone-aware values as UTC, because Excel has no time zones). A `java.sql.Date` is written as the calendar date it is, a `java.sql.Timestamp` and a `java.util.Date` as an instant; a `java.sql.Time` has no date and fails (pass it as text). XLSX refuses what a number cell cannot hold exactly (more than about 15 significant digits: pass such a number as text) and dates before 1 March 1900 (Excel's 1900 date system counts a 29 February 1900 that never existed, so earlier serial numbers are ambiguous). An empty string is written as an empty cell and reads back as `null`. The CSV charset is explicit (`UTF-8` by default; a character the charset cannot encode fails instead of becoming `?`), `byteOrderMark=true` adds a UTF-8 byte order mark, which Excel needs to open a UTF-8 CSV with non-ASCII text correctly.

### Parameters

| Parameter | Operation | Meaning |
|---|---|---|
| `operation` | all | `READ` or `WRITE` (case-insensitive). Required. |
| `document` / `documentVariable` | `READ` | The document, or the name of the process variable that holds it. Exactly one. |
| `format` | both | `CSV` or `XLSX`. Required unless the file name (`READ`: the file value's, `WRITE`: `fileName`) ends in `.csv` or `.xlsx`. |
| `hasHeader` | `READ` | Whether the first non-blank row names the columns. Default `true`. |
| `headers` | `READ` | Names of the columns (list or comma-separated) when `hasHeader` is `false`. Default `A`, `B`, ... |
| `headerMapping` | both | `READ`: header in the file to key in the row map. `WRITE`: key to header text. A name that is not a header (`READ`) or a written column (`WRITE`) fails. |
| `columnTypes` | `READ` | Header in the file to column type. A header that does not exist fails. |
| `dateFormat` | `READ` | A `java.time` pattern for text in `DATE` and `DATETIME` columns. Default ISO-8601. Parsing is **strict**: a date that does not exist (`31.02.2024`) fails instead of becoming the last day of the month, a number of letters must match the digits exactly (`dd` needs two digits, use `d` for one or two), and `y` is read as `u` (the year), because the strict resolver needs an era for `y`. |
| `locale` | `READ` | A language tag such as `en` or `de-DE` for the month and day names of the `dateFormat` pattern (`MMM`, `MMMM`, `EEE`). Default `en`; never the locale of the JVM, so the result does not depend on the host. Needs `dateFormat`. |
| `decimalSeparator` | `READ` | `.` (default) or `,`. With `,` a `.` is accepted **only as a thousands separator in groups of three digits** (`1.234,5`, `1.234`, `-12.345.678,90`); any other dot (`1.5`, `12.34`, `0.125`) fails instead of being read as 15, 1234 or 125. With `.` a comma fails. |
| `sheet` | both, XLSX | `READ`: sheet name, default the first sheet. `WRITE`: sheet name, default `Sheet1`. |
| `charset` | both, CSV | Charset name. Default `UTF-8`. |
| `delimiter` | both, CSV | One character or `\t`. Default `,`. |
| `rows` | `WRITE` | List of maps. Required. |
| `columns` | `WRITE` | Keys to write, in order (list or comma-separated). Default: every key. |
| `writeHeader` | `WRITE` | Default `true`. |
| `escapeFormulas` | `WRITE`, CSV | Default `false`, see [Formula injection](#behaviour-worth-knowing). |
| `byteOrderMark` | `WRITE`, CSV | Default `false`; UTF-8 only. |
| `fileName` | `WRITE` | Name of the file value, without a path or control characters. Default `data.csv` / `data.xlsx`. |
| `resultVariable` | `WRITE` | Process variable that receives the file value. |

Outputs: `READ`: `rows` (list of maps), `rowCount`, `headers` (the keys, in order), and for XLSX `sheet`. `WRITE`: `document` (file value; `text/csv` with the charset as encoding, or the XLSX media type), `rowCount`, `size` (bytes). All: `operation`. A parameter that is unknown, does not apply to the operation (`rows` in a `READ`), or does not apply to the format (`sheet` for a CSV) fails the task. The `${spreadsheet}` delegate reads only the parameter names listed above from the local variables of the activity and ignores every other local variable: a misspelled input parameter is not reported there, it is simply missing (a required one then fails the task). Use `documentVariable` with the delegate: an input parameter `${upload}` would store the file's stream as a local variable.

## Configuration

Spring Boot properties under `operaton.extensions.connector.spreadsheet`; the plugin has a setter of the same meaning for each (`setMaxDocumentBytes`, `setMaxRows`, `setMaxColumns`, `setMaxCellLength`, `setMaxUncompressedBytes`, `setMaxZipEntries`, `setMaxCells`, `setParseTimeoutMillis`, `setMaxConcurrentParses`). The plugin validates its configuration when the engine starts (a limit below 1 or above what the formats can hold stops the start) and is frozen from then on: a setter called after that throws an `IllegalStateException`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the starter configures the connector. |
| `max-document-size` | data size | `20MB` | Largest document accepted as input or produced as output. |
| `max-rows` | integer | `100000` | Largest number of data rows (the header row not counted) read or written; at most `1048575`, so that the header row still fits the `1048576` rows of an XLSX sheet. |
| `max-columns` | integer | `500` | Largest number of columns of a row; at most `16384`. |
| `max-cell-length` | integer | `32767` | Largest number of characters of a text cell; at most `32767`, the number of characters an XLSX cell holds (also enforced for CSV, so one limit fits both formats). |
| `max-uncompressed-size` | data size | `100MB` | Largest total size of the parts of an XLSX file after decompression. |
| `max-zip-entries` | integer | `1000` | Largest number of parts of an XLSX file. |
| `max-cells` | integer | `2000000` | Largest total number of cells of a read or a write: rows (the header row included) times columns. Checked while reading, and again before the row maps are built, because every row becomes a map with one entry per column even where the cells are empty. |
| `parse-timeout` | duration | `30s` | The longest a read may take, waiting for a free parse slot included; longer fails the call with `... took longer than the parse timeout of N ms, waiting for a slot included (parse-timeout)` and cancels the read. Same name, meaning and default as in the tika connector. Minimum 1 ms (plugin: `parseTimeoutMillis`, in milliseconds). |
| `max-concurrent-parses` | integer | `4` | Largest number of reads that run at the same time in this engine; a call waits for a slot up to `parse-timeout` and then fails with `No parse slot became free within N ms: M parses are running (max-concurrent-parses)`. A read that ignores the cancellation keeps its slot until it ends. Range 1 to 1000 (a value outside it stops the engine at startup). |

### Memory

Everything is held in memory, per call, and several job executor threads can read at once: choose the limits for the heap of the engine. `max-concurrent-parses` caps the number of reads that hold memory at the same time, so it caps the multiplier of the per-read figures below: the worst case for reads is that many reads times the per-read heap (writes are not under the cap).

- **XLSX.** The connector keeps the inflated parts (up to `max-uncompressed-size`) and Apache POI then builds its object model of the whole workbook from them, before the first row can be checked, so only the decompressed size bounds that step. This project has **not measured** the heap that takes. As a planning figure, not a guarantee, reserve about **10 MiB of heap per MiB of decompressed XLSX data per concurrent read** on top of the inflated parts themselves (so the default `100MB` can need on the order of 1 GiB for one read), and lower `max-uncompressed-size` to what your largest legitimate file needs; measure with your own files before relying on it.
- **Parse timeout and slots.** Apache POI and the CSV parser cannot be interrupted from outside. Each read runs on a pooled daemon thread; on timeout the thread is interrupted and the read stops at its next cooperative check. The checks are exactly these four: per record of a CSV, per inflated chunk of an XLSX part (the ZIP scan), per row of the XLSX sheet walk, and per row while the rows are turned into maps. A read that is inside POI's workbook construction reaches none of them, so it keeps its slot of `max-concurrent-parses` until it ends; a hostile workbook can keep at most that many reads running, never more. When all slots are stuck like this, the connector refuses further reads (each fails after `parse-timeout` with `No parse slot became free ...`; a call that is waiting when the service is closed fails at once with `The spreadsheet service is closed`) until those parses end; a WARN in the log names the timeout and the free slots whenever a read that had already started is given up. Writing is not under the timeout: it is bounded by `max-rows`, `max-columns`, `max-cells` and `max-document-size` before any work starts. A call that gives up (timeout, interrupt) before its read started returns its slot itself and the read never runs; a slot is returned exactly once on every path. A read is idempotent, so a retried job repeats no side effect.
  - **Keep `parse-timeout` below the lock duration of the job** (default 5 minutes): the wait for a slot and the read both hold the job, and a job whose lock expires can be picked up a second time while the first read still runs.
  - **A timed-out call is a failed attempt**: it fails the job, uses one retry and ends in an incident after the last one; it never returns partial rows.
  - **Units.** The Spring property takes a duration (`30s`, `2m`, `500ms`); a bare number is milliseconds. The plugin setter `setParseTimeoutMillis` is always in milliseconds. The plugin accepts up to the largest `long` of milliseconds; the Spring property needs at least `1ms` (a smaller or missing value stops the startup naming `parse-timeout`) and saturates a huge duration to that largest value.
- **Rows.** Each read cell is held twice for a moment (the raw row and the row map). Plan on the order of 100 to 200 bytes per cell (a `LinkedHashMap` entry plus the value; also an assumption, not measured), so the default `max-cells` of 2,000,000 is a few hundred MiB for the rows alone, and the list is then Java-serialized into a process variable, which is a second copy and a database row.
- **CSV.** A record is buffered whole before its checks, bounded by `max-document-size`.
- A file variable written by `WRITE` is stored in the database like any file, and kept per update with a full history level: keep `max-document-size` at what the database can carry.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The starter is built against the Spring Boot version of the parent POM. The connector uses the public connector SPI and one engine-internal accessor (`Context.getBpmnExecutionContext()`, to reach the process variables for `documentVariable` and `resultVariable`), which the tests exercise on every verified minor.

## Example

[`example/`](example/): a price list import process for a purchasing department that reads a supplier's Excel price list, validates the rows, writes the good rows as a CSV file for the ERP and the rejected rows as an Excel report for a buyer to review.

## Development

```bash
cd connectors/spreadsheet   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                      # needs Docker for the example
./mvnw -B -pl spreadsheet-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The artifact's tests need no container: they read the committed CSV fixtures in `src/test/resources/fixtures` and XLSX files built with Apache POI (including a zip bomb and XML entity expansion files), and run the connector and the delegate on an embedded engine (H2). The example's integration test runs the process against PostgreSQL (Testcontainers).

Design decisions and best guesses:

- Fresh implementation; no code was ported. The n8n spreadsheet-file node was an idea source only; nothing of it was used.
- **Libraries and licenses.** Apache POI 5.5.1 (`poi-ooxml`, Apache-2.0) reads and writes XLSX; Apache Commons CSV 1.14.1 (Apache-2.0) reads and writes CSV. POI 5.5.1 is also what the DMN from Excel plugin pins today, in its own POM property; nothing keeps the two equal, so when both extensions are in one engine's `lib` folder put one version of the POI jars there.
- **One connector id with an `operation` parameter**, like the PDF and Redis connectors, plus a delegate with the same parameters, and a starter for Spring Boot.
- **Rows are a list of maps in an object variable.** The engine stores it Java-serialized (this works with the default engine configuration, see [Behaviour worth knowing](#behaviour-worth-knowing)); the rows hold only JDK types (`String`, `Long`, `Double`, `BigDecimal`, `Boolean`, `java.time` values), so they survive a restart and need no custom classes. A large list is a large variable: keep `max-rows` at what the database and the history level can carry, or process in a delegate and keep only the result.
- **Empty means `null`; whitespace is text.** An empty CSV field and an empty XLSX cell are `null` in every column type, a row of only empty cells is skipped. A cell of spaces is data: it is not collapsed to `null` (that would hide a mistake in a typed column) and it is not skipped as a row. A required value is a check for the process, not for the reader.
- **Header names are the keys.** `headerMapping` and `columnTypes` are keyed by the header as it is in the file, so the model does not depend on the mapping. A header is trimmed; empty and duplicate headers fail.
- **The format is explicit.** It comes from `format` or from the name of a file value, never from sniffing the content, because a wrong guess (for example an old `.xls` read as CSV) would produce garbage silently. Only the legacy XLS and encrypted XLSX signatures are recognised, to fail with a clear message.
- **Zip bomb guard per call, not through the static `ZipSecureFile` settings** of POI, which are JVM-wide and would make one extension's limits another's. The XLSX file is inflated once by a `ZipInputStream` that counts bytes and parts; POI's `OPCPackage` is then opened over those inflated parts (a `ZipEntrySource` in memory) instead of over the original bytes. POI opened from a stream reads local file headers too (`ZipInputStreamZipEntrySource` in POI 5.5.1), but handing it the checked parts removes the question of whether two readers agree: tests cover a central directory that understates sizes, a central directory that disagrees with the local headers, and duplicate part names. Because POI no longer inflates, its own inflate-ratio check does not run; the decompressed-size cap replaces it. POI's rejection of `DOCTYPE` in XML parts applies as before.
- **POI's user model, not the event model.** `XSSFWorkbook` gives typed cells (dates, booleans, cached formula results) with little code; the price is memory, bounded before the model exists only by `max-uncompressed-size` (see [Memory](#memory)). A streaming reader (`XSSFSheetXMLHandler`) would need type information that its formatted-string callbacks do not carry.
- **Dates in XLSX.** A date-formatted number is a `LocalDateTime` (Excel stores no time zone); `DATE` accepts it only at midnight; the 1904 date system of a workbook is honoured. Excel's 1900 date system has a 29 February 1900 that never existed, so serial numbers below 61 (anything before 1 March 1900, and a time of day without a date) are not dates a reader can trust: reading such a date cell fails, and writing a date before 1 March 1900 fails.
- **Numbers.** An integral XLSX number is a `Long` up to 2^53, a decimal one a `Double`; `DECIMAL` uses the shortest decimal form of the double (`12.5`, not `12.4999...`). Text numbers are parsed with `BigDecimal`, with a bound on the exponent, so `1e999999999` cannot exhaust memory.
- **Formula injection option off by default, CSV only.** Escaping changes the data (`'=1+1`), so it is a choice of the model, documented above with the case for turning it on. The apostrophe prefix is what OWASP recommends. It is not applied to XLSX, where text is never evaluated. Best guess recorded for the review: data fidelity for machine consumers over protection of people who open the file, hence the default.
- **String variable limit.** The connector's outputs are file values, lists, numbers and the sheet name (at most 31 characters, the limit of the XLSX format; a workbook that names a longer sheet is refused on read); no output is a long string variable, so there is no string-length setting. `max-cell-length` bounds a single cell, which lives inside the serialized row list, not in a string variable.
- **Plugin and starter keep the shape of the PDF connector** (frozen configuration), except that the connector finds the plugin of the running engine (as the Salesforce connector finds its registry) instead of receiving one shared service, so limits are per engine.
- Known limitations: no `.xls`; a macro-enabled `.xlsm` is read like an XLSX (macros are never run or read); the delegate reads any local variable of the activity whose name is a parameter name (`rows`, `format`, `sheet`, `document`, `operation`, ...), so a local variable of that name, for instance a multi-instance loop variable, becomes a parameter; a header that is not an identifier (`Größe`, `2024 price`) appears as its column letter in messages; the formatted text of every numeric XLSX cell is computed even when the column type does not need it; no encrypted workbooks, formulas are read as cached values and never evaluated (a formula without a cached value, as written by some generators, fails the task), merged cells read as a value in the top-left cell only, hidden rows and sheets are read like visible ones, one sheet per call, no streaming, no styles other than a bold header and date formats, XLSX numbers beyond 15 digits are refused on write, POI logs through the Log4j 2 API: without a binding Log4j prints one `could not find a logging provider` line (add `log4j-to-slf4j` or a Log4j binding to route it).
