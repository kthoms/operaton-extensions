# PDF connector

Generate PDF documents from templates and process variables, extract text from PDFs and merge PDFs in service tasks.

## When to use

- A process must **produce a document** (invoice, confirmation letter, contract summary, report) from process data: a Mustache template over an HTML subset, laid out as a PDF with Apache PDFBox, delivered as a file variable.
- A process receives PDFs and needs their **text** (to index, classify, search, or hand to a decision) without a separate service.
- A process must **bundle** several PDFs (invoice plus terms, cover letter plus attachments) into one document.

Not for: pixel-exact HTML or CSS rendering (there is no CSS, no images, no web fonts and no JavaScript, see [the template subset](#templates-and-the-html-subset)), OCR of scanned documents (text extraction reads the text layer only), filling PDF forms, signing, PDF/A, or editing existing PDFs beyond concatenation. For those, run a dedicated document service and call it with the REST or HTTP connectors.

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident (inside an `asyncBefore`/`asyncAfter` job) or the engine call fails and rolls back. There is no BPMN error and no empty result. Messages name the parameter, element or variable at fault. **Error and incident messages never contain parameter values, template data or document content** (they are stored in the database and shown in Cockpit): an unreadable PDF is reported as `cannot be read as a PDF (IOException)` with the library's message kept out of it, a rejected parameter by its name and the expected form, an unencodable character by its code point. They do contain identifiers: parameter, variable, template, element and attribute names, the path of a template data value (`data.items[2].price`; a map key that is not an identifier (`[A-Za-z_][A-Za-z0-9_]*`), such as an e-mail address or an IBAN, shows as `[key-<position>]`), limits and counts. The stack trace stored with a failed job and incident keeps the stack frames and the class name of a PDF library exception as its cause, but neither the library's message nor its own causes, so no document text reaches Cockpit; the library exception is not logged. |
| Idempotency | The operations have no side effect outside the process: the same input produces a document with the same content, so a retried task is safe. |
| Missing data | A variable the template uses but the data does not provide, a `null` value, a section variable that is missing, an unsupported element or attribute, a character the font cannot show: each fails the task. Nothing is dropped or replaced. |
| Output | `document` is a file value (name, `application/pdf`, content). With `resultVariable` it is also stored as a file variable of that name in the process. An output mapping `${document}` alone stores only the content, as a byte array, because expressions resolve a file value to its content. |
| Limits | Every operation has bounds on the work process data can cause; exceeding one fails the task, nothing is truncated (see [Configuration](#configuration)). `MERGE`: `max-merge-documents` (50) and `max-merge-size` (100 MB) in total, each input `max-document-size` (50 MB), the result `max-pages` (500). `EXTRACT_TEXT`: input `max-document-size`, a page range of at most `max-pages` pages, at most `max-text-length` (10 million) characters of text. `GENERATE`: an inline template and the HTML it renders at most `max-html-length` (5 million) characters, data nested at most 32 levels deep, the result `max-pages`. Everything is held in memory. |
| Security | Templates are logic-less and the data is restricted to maps, lists and scalars: a template, even one taken from a process variable, cannot call methods or reach Java objects (partials are not supported, so a template cannot load other templates). The connector never reads files or URLs named by process data: templates come from the configuration or the process, fonts from the configuration. A PDF password is a parameter, never logged and never part of a message by the connector. **With the `${pdf}` delegate the `password` is a local variable of the activity** (an input parameter), which the engine stores in the runtime tables and, at history level `audit` or `full`, in the history tables. Use the `pdf` connector (its input parameters are not process variables) or a transient variable for the password when that matters. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.pdf</groupId>
  <artifactId>pdf-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin after the connect plugin. It compiles the named templates at startup, makes the `pdf` connector use the configuration and exposes the `pdf` delegate bean:

```java
PdfConnectorPlugin pdf = new PdfConnectorPlugin();
pdf.setTemplates(Map.of("invoice", "classpath:templates/invoice.html"));
pdf.setPageSize(PageSize.LETTER);
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(pdf);
```

Without the plugin, the `pdf` connector still works with the defaults (A4, built-in fonts, inline templates only); the delegate and named templates need the plugin. The Operaton Connect registry is JVM-wide, so use one plugin per JVM.

Spring Boot: the starter configures everything from properties.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.pdf</groupId>
  <artifactId>pdf-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Shared engine or distribution: put `pdf-connector` and its dependencies (`pdfbox`, `fontbox`, `pdfbox-io`, `commons-logging`, `jmustache`, `jsoup`) into the engine's `lib` folder, make sure `operaton-engine-plugin-connect` is active, and add the plugin to `bpm-platform.xml` (`org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin` entry with class `io.github.kthoms.operaton.connector.pdf.PdfConnectorPlugin` and its properties).

## Usage

One connector id `pdf` with an `operation` parameter. The delegate `${pdf}` takes the same parameters as input parameters of the service task and returns its outputs as local variables `pdfDocument`, `pdfPages`, `pdfSize`, `pdfText`.

### Generate

```xml
<serviceTask id="generateInvoice" name="Generate invoice">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">GENERATE</operaton:inputParameter>
        <operaton:inputParameter name="templateName">invoice</operaton:inputParameter>
        <operaton:inputParameter name="data">${invoiceData.forOrder(orderId, customer)}</operaton:inputParameter>
        <operaton:inputParameter name="fileName">invoice.pdf</operaton:inputParameter>
        <operaton:inputParameter name="resultVariable">invoice</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>pdf</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

`data` is a map (strings, numbers, booleans, dates, lists, maps; no other objects). Build it with a bean method, a script or `${...}` expression; a file or object variable is rejected with its path in the message. The template is either a configured one (`templateName`) or inline (`template`, for example from a process variable), exactly one.

### Extract text

```xml
<operaton:inputParameter name="operation">EXTRACT_TEXT</operaton:inputParameter>
<operaton:inputParameter name="document">${bundle}</operaton:inputParameter>
<operaton:outputParameter name="archiveText">${text}</operaton:outputParameter>
<operaton:outputParameter name="pages">${pages}</operaton:outputParameter>
```

This mapping stores `${text}` as a plain string variable, so it suits texts shorter than the limit of your database (2000 characters on Oracle, 4000 elsewhere); for longer texts see the next paragraphs.

`document` takes a file variable (`${invoice}` resolves to its content), a byte array, or a stream. Lines are separated by `\n`. `startPage` and `endPage` select a range (1-based, validated against the page count), `sortByPosition=true` orders text by its position on the page instead of the content order, `password` opens an encrypted document.

**Long text and the string variable limit.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`: 2000 characters on Oracle (`NVARCHAR2(2000)`), 4000 on the other databases (`activiti.<db>.create.engine.sql` in `operaton-engine`). A longer string fails the transaction when it is flushed, and a job retry would extract again. The delegate therefore stores `pdfText` (and every other string output) as an object value in the JSON data format when it is longer than `string-variable-limit` (default 2000, 1 to 4000, anything else stops the start); it reads back as the same `String`. That needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`); without it the call fails with an explanation instead of the database error. On a database other than Oracle you may raise the limit up to 4000.

An output mapping unwraps values, so a plain `${pdfText}` (delegate) or `${text}` (connector) becomes a string variable again and fails over the limit of your database. `${S(text)}` does not help: extracted text is not JSON. Map the typed value instead, which keeps the conversion:

```xml
<!-- delegate: the typed local variable keeps the JSON object value -->
<operaton:outputParameter name="archiveText">${execution.getVariableLocalTyped('pdfText')}</operaton:outputParameter>
```

The connector cannot offer this: its response parameters are read by the mapping as plain values, so with the connector a text over your database's limit (2000 on Oracle, 4000 otherwise) fails the task when the transaction ends. Use the delegate for documents that can have that much text, or select fewer pages with `startPage` and `endPage`.

### Merge

```xml
<operaton:inputParameter name="operation">MERGE</operaton:inputParameter>
<operaton:inputParameter name="documentVariables">cover, body, annex</operaton:inputParameter>
<operaton:inputParameter name="resultVariable">bundle</operaton:inputParameter>
```

`documentVariables` names the process variables that hold the documents (comma-separated string or a list of names), in order; `documents` takes the documents themselves (a list of byte arrays, streams or typed values). Exactly one of the two, at least two documents. Merging does not renumber page footers: each generated part keeps its own.

### Parameters

| Parameter | Operation | Meaning |
|---|---|---|
| `operation` | all | `GENERATE`, `EXTRACT_TEXT` or `MERGE` (case-insensitive, `-` accepted for `_`). Required. |
| `template` / `templateName` | `GENERATE` | Template text, or the name of a configured template. Exactly one. |
| `data` | `GENERATE` | Map for the template. Default: empty. |
| `title` | `GENERATE` | PDF title; default the HTML `<title>`. |
| `pageSize` | `GENERATE` | `A3`, `A4`, `A5`, `LETTER`, `LEGAL`; default the configured one. |
| `margin` | `GENERATE` | Page margin in millimetres, 10 to 60 (a finite number; `NaN` and the infinities fail). |
| `pageNumbers` | `GENERATE` | `true` adds a centred `n / total` footer. |
| `fileName` | `GENERATE`, `MERGE` | Name of the file value, without a path, `.`/`..` or control characters. Default `document.pdf` / `merged.pdf`. |
| `resultVariable` | `GENERATE`, `MERGE` | Process variable that receives the file value. |
| `document` | `EXTRACT_TEXT` | The PDF. Required. |
| `password` | `EXTRACT_TEXT` | Password of an encrypted PDF. |
| `startPage`, `endPage` | `EXTRACT_TEXT` | Page range, 1-based. |
| `sortByPosition` | `EXTRACT_TEXT` | Order text by position. |
| `documents` / `documentVariables` | `MERGE` | The documents, or the names of the variables holding them. Exactly one. |

Outputs: `GENERATE` and `MERGE`: `document` (file value), `pages`, `size` (bytes). `EXTRACT_TEXT`: `text`, `pages`. All: `operation`. With the `pdf` connector an unknown parameter name fails the task. The `${pdf}` delegate reads only the parameter names listed above from the local variables of the activity and ignores every other local variable, like the delegates of the Redis and AWS SQS/SNS connectors: a misspelled input parameter is not reported there, it is simply missing (a required one then fails the task).

### Templates and the HTML subset

The template is [Mustache](https://mustache.github.io/mustache.5.html) (`{{name}}`, `{{#list}}...{{/list}}`, `{{^empty}}`, `{{{raw}}}`; no lambdas and no partials: `{{> name}}` and parent templates (`{{<name}}`) fail with `partials are not supported: <name>` when the template is compiled, so a named template with one stops the engine from starting and an inline one fails the task). Values are HTML-escaped. The rendered HTML is laid out by this connector, not by a browser engine, and the subset is strict: an element or attribute outside it fails the task.

| Group | Supported |
|---|---|
| Blocks | `h1`-`h6`, `p`, `div`, `hr`, `ul`/`ol`/`li` (nested lists), `table` with `thead`/`tbody`/`tfoot`/`tr`/`th`/`td` (equal column widths, a row is never split across pages, a row taller than a page fails) |
| Inline | `strong`/`b`, `em`/`i`, `code`, `span`, `a` (its text), `br` |
| Document | `html`, `head`, `title`, `meta`, `body` |
| Attributes | `id`, `class`, `title`, `lang`, `href` (no effect on the layout), `align="left\|center\|right"` on blocks and cells |

Text is wrapped at word boundaries, a word wider than a line is broken between characters, and the document paginates automatically. A table row without cells (`<tr></tr>`) fails the task.

Fonts: the built-in Helvetica and Courier cover the WinAnsi characters (Latin-1 plus the euro sign, dashes and typographic quotes). Any other character fails the task; the message names the first such character as a code point (for example `U+017C`), never the text, because the text is process data. Configure a TrueType or OpenType file for the regular font (`fonts.regular`) to embed it (subset): styles without their own file use the regular font, so `bold`, `italic`, `bold-italic` and `mono` need `regular`.

## Configuration

Spring Boot properties under `operaton.extensions.connector.pdf`; the plugin has a setter of the same meaning for each (`setTemplates`, `setPageSize`, `setMarginMillimetres`, `setPageNumbers`, `setMaxDocumentBytes`, `setMaxPages`, `setMaxMergeDocuments`, `setMaxMergeBytes`, `setMaxTextLength`, `setMaxHtmlLength`, `setParseTimeoutMillis`, `setMaxConcurrentParses`, `setStringVariableLimit`, `setFontRegular`, ...). The plugin validates its configuration when the engine starts (a non-finite or out-of-range margin, a limit below its minimum, a missing template or font stop the start) and is frozen from then on: a setter called after that throws an `IllegalStateException`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the starter configures the connector. |
| `templates.<name>` | string | none | Named template: `classpath:<resource>` or a file path (UTF-8). Loaded and compiled at startup; a missing file or an invalid template stops the engine from starting. |
| `page-size` | `A3`, `A4`, `A5`, `LETTER`, `LEGAL` | `A4` | Default page size. |
| `margin` | number (mm) | `20` | Default page margin, 10 to 60. |
| `page-numbers` | boolean | `false` | Default for the `n / total` footer. |
| `max-document-size` | data size | `50MB` | Largest PDF accepted as input. |
| `max-pages` | integer | `500` | Largest page count of a generated or merged document and largest page range of a text extraction. |
| `max-merge-documents` | integer | `50` | Largest number of documents of one merge (at least 2). |
| `max-merge-size` | data size | `100MB` | Largest total size of the documents of one merge. |
| `max-text-length` | integer | `10000000` | Largest number of characters one text extraction may return; more fails, the text is never truncated. |
| `parse-timeout` | duration | `30s` | The longest a text extraction or a merge may take, waiting for a free parse slot included; longer fails the call and cancels the parse. Minimum 1 ms; there is no maximum (a very large value means practically no timeout). In Spring use a unit (`30s`, `2m`); a bare number is milliseconds (plugin: `parseTimeoutMillis`, in milliseconds). |
| `max-concurrent-parses` | integer | `4` | Largest number of extractions and merges that run at the same time in this engine; a call waits for a slot up to `parse-timeout`. A parse that ignores the cancellation keeps its slot until it ends. Range 1 to 1000 (a value outside it stops the engine at startup). |
| `string-variable-limit` | integer | `2000` | Longest text the delegate stores as a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. See [Extract text](#extract-text). |
| `max-html-length` | integer | `5000000` | Largest number of characters of an inline template and of the HTML a template renders. |
| `fonts.regular` | file path | none | TrueType/OpenType file for all text; without it the built-in fonts are used. |
| `fonts.bold`, `fonts.italic`, `fonts.bold-italic`, `fonts.mono` | file path | `fonts.regular` | Files for `b`, `i`, `b` and `i` together, `code`. Need `fonts.regular`. |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The starter is built against the Spring Boot version of the parent POM. The connector uses the public connector SPI and one engine-internal accessor (`Context.getBpmnExecutionContext()`, to reach the process variables for `documentVariables` and `resultVariable`), which the tests exercise on every verified minor.

## Example

[`example/`](example/): an order confirmation process that generates an invoice PDF from a template, generates the terms, merges both into one bundle, extracts the bundle's text for the archive and waits for an accountant to review it.

## Development

```bash
cd connectors/pdf   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                      # needs Docker for the example
./mvnw -B -pl pdf-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The artifact's tests need no container: they generate real PDFs and read them back with PDFBox, and run the connector and the delegate on an embedded engine (H2). The example's integration test runs the process against PostgreSQL (Testcontainers).

Design decisions and best guesses:

- Fresh implementation; the only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the AI LLM connector of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value. The delegate's outputs pass through it.
- **Libraries and licenses.** Apache PDFBox 3.0.8 (Apache-2.0) writes, reads and merges PDFs; JMustache 1.17 (BSD-2-Clause per its POM) renders templates; jsoup 1.24.1 (MIT) parses the rendered HTML. The test scope alone adds DejaVu Sans from the `org.webjars.npm:dejavu-sans` WebJar to test font embedding; it is not part of the artifact and is not distributed. What was verified: the WebJar's POM (`dejavu-sans-1.0.0.pom`) declares the license `MIT`; the font files' own license text (the DejaVu/Bitstream Vera license) was not inspected, which is acceptable only because nothing from the WebJar is shipped. Rejected because of their license: OpenHTMLtoPDF and Flying Saucer (LGPL), OpenPDF (LGPL/MPL) and iText 5 (AGPL); the repository forbids LGPL/AGPL dependencies. Apache FOP (Apache-2.0) was considered; its input is XSL-FO, which is not a template format users know, and it brings a large dependency tree.
- **Own HTML subset instead of an HTML/CSS renderer.** The permissively licensed route to HTML to PDF is a layout engine of our own on PDFBox. It covers the structure business documents need (headings, paragraphs, lists, tables, emphasis, alignment) and is strict about everything else, so a document never silently differs from its template. Images, CSS, multi-column layout, repeating table headers and page-break control are not supported.
- **Mustache, logic-less.** A template may come from a process variable, so it must not be able to run code: JMustache is used with a collector that resolves names in maps only (no reflection) and data restricted to maps, lists and scalars. FreeMarker and Thymeleaf evaluate expressions against Java objects and need a sandbox; Mustache has nothing to sandbox. Missing and `null` values fail the rendering (a document with a hole in it is worse than a failed task).
- **Parse timeout and slots.** `EXTRACT_TEXT` and `MERGE` read untrusted PDFs, so each runs on a pooled daemon thread (`pdf-parse-N`) instead of the engine's job thread, under `parse-timeout` and at most `max-concurrent-parses` at a time. On timeout the thread is interrupted and the parse stops cooperatively: `EXTRACT_TEXT` is checked before each page and on each chunk of text; `MERGE` is checked only between documents (while their page counts are read) and once before the merge step, and the merge itself is not cancellable; a timeout fails the task with a message that names `parse-timeout` (an exception like every other failure of this connector: the job retries and ends in an incident, no BPMN error). PDFBox cannot be interrupted inside one page, so a parse that never reaches a check keeps its slot until it ends: hostile documents can keep at most `max-concurrent-parses` parses running at the same time (a finished parse's thread may briefly outlive its slot). A call that gives up (timeout, interrupt) before its parse started returns its slot itself and the parse never runs; a slot is returned exactly once on every path. `GENERATE` renders the caller's own template and does not use a slot. A retried job parses again, which has no side effect outside the engine. The plugin's `close()` stops the parse threads (the starter calls it when the context closes, after the engine); callers still waiting for a slot fail the same way at once; the connector keeps the closed service, so every operation after `close()` (`GENERATE`, `EXTRACT_TEXT`, `MERGE`) fails with "The PDF service is closed" instead of running under other limits. When a timed-out parse had already started, the connector logs a WARN naming the operation, the timeout and the free slots.

  Operational notes:
  - Keep `parse-timeout` below the job's lock duration: waiting for a slot holds the job thread, and the wait and the parse share one deadline.
  - A timed-out call is a failed attempt and uses one retry of the job.
  - A parse that never reaches a check keeps its slot until it ends; once all slots are stuck this way the connector refuses calls ("No parse slot became free within N ms: M parses are running (max-concurrent-parses)") until those parses end.
  - A template whose markup nests elements deeper than 100 levels (`html` and `body` not counted) is refused by `GENERATE` (stack protection).
- **One connector id with an `operation` parameter**, like the Redis connector, plus a delegate with the same parameters.
- **`resultVariable`.** Output mapping flattens a file value to bytes (see above); `resultVariable` writes the file value into the process variable scope of the calling activity directly. It uses `Context.getBpmnExecutionContext()` for connectors, the engine-internal accessor the other connectors use too.
- **Failures are exceptions**, no BPMN error: an invalid template, a missing value or an unreadable PDF is a defect of the model or the data, not a business outcome. A process that wants to branch can catch them with an error boundary on its own delegate.
- **Page numbers belong to a generated document**: merged documents keep the footers of their parts.
- **PDFBox scans the system fonts** the first time the built-in fonts are used and caches the result (`~/.pdfbox.cache`); the first generation in a JVM can take about a second on a machine with many fonts. Configure `fonts.regular` to use only that file for text; the scan still happens when the built-in fonts are created, which they are not when a regular font is configured.
- Known limitations: no images, no CSS, no right-to-left or complex-script shaping (PDFBox does not shape text), no password-protected output, no PDF/A, text extraction reads the text layer only, everything is in memory.
