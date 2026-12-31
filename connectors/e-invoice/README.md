# E-Invoice connector

Read, create and validate ZUGFeRD, Factur-X and XRechnung electronic invoices (EN 16931) from BPMN processes: parse a PDF or XML invoice into a map, create XRechnung XML or a ZUGFeRD PDF/A-3 from data, and check an invoice against the EN 16931 and XRechnung rules.

## When to use

- A process **receives invoices** (accounts payable): the supplier sends a ZUGFeRD or Factur-X PDF, or an XRechnung XML (CII or UBL), and the process needs the data (number, parties, lines, VAT, totals) and an answer to "is this a valid e-invoice?" before anyone books it.
- A process **sends invoices** (billing): the order data becomes an XRechnung XML for the public sector, or a ZUGFeRD / Factur-X PDF/A-3 (the XML embedded in a readable PDF) for everyone else, without a hand-written XML template.
- The document comes from outside, so it is read **defensively**: no DTD, no external entities, a cap on size, depth, element and line count, and failures that never echo the document (messages are stored with incidents and shown in Cockpit).

Not for: the **official validation** (see [Validation scope](#validation-scope): the connector checks a documented subset of the EN 16931 and XRechnung rules, not the full schematron suites; run the KoSIT validator or your network's validator where a legal check is required), sending or receiving invoices over a network (Peppol, e-mail, a portal: use a connector for the channel), archiving, other Factur-X documents such as Order-X, **creating UBL** (UBL is read and validated; creation writes CII, which is what XRechnung and ZUGFeRD both carry), the profiles MINIMUM and BASIC WL for creation (they carry no invoice lines; they are read and validated), and credit-note or attachment features beyond the keys listed under [Usage](#usage). **No network access is made, ever.**

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Validation scope | `VALIDATE` applies the rules listed under [Validation scope](#validation-scope) to the invoice read from the document. A rule that is not listed is not checked: a clean result is **not** a certificate. |
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident. Messages name the field path (`invoice.lines[2].unitPrice`) or the rule (`BR-CO-15`), never the value: a rule finding locates a VAT breakdown line by its position (`vatBreakdown[2]`), and a parameter name, map key, operation, profile or language that came from the caller is quoted only when it is a short identifier (letters, digits and `_ - . $ :`, at most 100 characters), otherwise a placeholder says so. No message carries a line break or more than a few hundred characters, because it is stored with the job, shown in Cockpit and, as the message of a BPMN error, kept in a string variable. A parse failure names the problem (`The document contains a DOCTYPE declaration; DTDs are not accepted`) but never quotes the document, and a library failure is reported by its class only (the cause carries no message). Failures caused by the **data** are deterministic: give the task a retry cycle of `R1` or use `bpmnErrorCode`. |
| `VALIDATE` result | An invoice that breaks a rule is a **result**, not a failure: `valid` is `false` and `findings` lists the rules, so the process can route the invoice back to the supplier. A document that cannot be read at all (not an invoice, not well-formed, hostile, over a limit, a PDF without an embedded invoice) is one `SYNTAX-1` error finding. Set `failOnInvalid=true` to make it an exception instead. |
| BPMN error | With the parameter `bpmnErrorCode`, a failure caused by the data (a document that is no invoice, input data that breaks a rule, a PDF without an invoice) throws a BPMN error with that code, for an error boundary event. A **wrong call** (unknown or missing parameter, a `double` amount, an unknown key in the invoice data) is never converted: it fails the job. **Trap:** an output parameter on a task with an error boundary event fails with `Unknown property used in expression` when the error interrupts the task; do not map outputs on a task with an error boundary event, and read the results on the normal path in a task of their own. |
| Create checks itself | The invoice data is written by the Mustang library, read back from the written XML, compared with the input (a value the library rounds, drops or writes differently fails the task) and checked with the rules; with `validate=true` (default) a broken rule fails with `EInvoiceDataException`, with `false` the findings are returned. The invoice in the result is the **read-back**, with the computed totals and VAT breakdown. |
| Amounts | `BigDecimal` everywhere. Input amounts are `BigDecimal`, integers or plain decimal strings; a `double` or `float` is rejected as ambiguous. Totals are computed per EN 16931 (line total = quantity x price rounded to two decimals, VAT per category and rate on the sum of the line totals, rounded half up). No default locale and no time zone is used for any value; dates are ISO strings (`2026-03-15`). |
| Output | `invoice` is a map with nested maps and lists, stored by the engine as an object variable in Java serialization format (works with the default engine configuration; only JDK types are stored). Documents are file values. Every top-level text output (`profile`, `format`, `syntax`, finding fields) is short by construction, so none needs the string variable limit. |
| Idempotency | No operation has a side effect outside the process: the same input gives the same XML, so a retried task does no harm. There is no external system and so no confirmed effect that a retry could repeat. |
| Hostile input | XML is scanned with the JDK's StAX parser (DTD support off) before it is mapped: a `DOCTYPE` or an entity reference is rejected, and the size, nesting depth, element count and invoice line count are capped. Amounts are limited to 40 digits (checked before arithmetic, so `1E999999999` is refused), a PDF is **read with a bound on what it can inflate to**. PDFBox 3.0.8 decodes a compressed stream completely into a heap buffer, and the stream cache option of its loader plays no part in that, so a stream of a few hundred kilobytes can inflate to gigabytes. The connector bounds exactly these decodes: (1) the embedded invoice XML is decoded filter by filter into a buffer of at most `maxDocumentBytes`, the XMP metadata into at most 1 MiB; (2) every object stream and every cross reference stream, which the PDFBox parser decodes while it reads the file, is decoded by the connector instead, from the parsed stream objects (never from a text scan of the bytes), against **one budget for the whole document of twice `maxDocumentBytes` plus 1 MiB** (about 41 MiB at the default; it follows `maxDocumentBytes`, there is no separate setting), and handed to PDFBox already decoded, so PDFBox never inflates them. The budget counts the output of **every filter step** of every such stream, together, so many small streams are caught as well as one big one, and so is a step whose output the next step throws away (white space inflated and then skipped by ASCIIHexDecode); a refusal is a data error naming the budget. Only the filters FlateDecode, LZWDecode, ASCII85Decode, ASCIIHexDecode and RunLengthDecode are decoded (chains are decoded step by step), a duplicated filter in a chain counts once as in PDFBox, and a predictor is checked the way PDFBox computes its row (`int` arithmetic): a color count below 1, a bit depth other than 1, 2, 4, 8 or 16, columns below 1, an overflow or a row longer than the budget is refused. The PDF is parsed strictly: PDFBox's repair of a damaged file decodes object streams without any bound and cannot be hooked, so a damaged PDF is refused (`The PDF cannot be read`) instead of repaired. The embedded file tree is walked with a visited set and a cap of 1000 nodes, so a node that lists itself or a fan-out of repeated kids is refused at once. Also refused: a PDF with more than one invoice attachment, an embedded invoice file stored with a filter other than the five above, and a `documentVariable` holding an object variable (it is never deserialized). **Not bounded, and why the base PDF must be a trusted template:** page content, fonts and images are never decoded by the connector. Of a base PDF (`pdf`, the document to embed into) the connector decodes the object streams **that its cross reference lists**, within the budget, and refuses an XMP with a `DOCTYPE` or `ENTITY`. Mustang then loads the base PDF itself with PDFBox in its lenient mode (and a PDF/A-1 base also goes through Preflight): that loader may rebuild the cross reference from the bytes and decode object streams the connector never checked, with no bound. Nothing here protects against a hostile base PDF; use a template of your own, not a PDF received from outside. Incoming PDFs (`PARSE`, `VALIDATE`) are not loaded by Mustang and are covered by the bounds above. Any unchecked exception of PDFBox on a damaged PDF is a `SYNTAX-1` finding or a data error. |

### Validation scope

`VALIDATE` and the check inside `CREATE_*` implement these rules of EN 16931 and XRechnung (all are errors unless noted):

- document level: `BR-01`..`BR-16`, `BR-21`..`BR-27`, `BR-45`, `BR-46`, `BR-48`;
- code lists: `BR-CL-04` (currency), `BR-CL-14` (country codes);
- calculation: `BR-CO-04`, `BR-CO-09`, `BR-CO-10`..`BR-CO-18`, `BR-CO-25`, `BR-CO-26`;
- decimals: `BR-DEC-09`..`BR-DEC-14`, `BR-DEC-16`..`BR-DEC-20`, `BR-DEC-23` (BR-DEC-15 concerns the VAT total in the accounting currency, which is not read);
- VAT categories: for S `BR-S-01`, `BR-S-05`, `BR-S-08`; for Z, E, AE, K, G and O `BR-<category>-01`, `-05`, `-08` and `-09` (the category K is `IC` in the rule id: `BR-IC-01`), and for E, AE, K, G and O also `-10`;
- XRechnung (profile `XRECHNUNG` only): `BR-DE-1`..`BR-DE-9`, `BR-DE-15`, `BR-DE-17`, `BR-DE-23`, plus `XRECHNUNG-BT-34` and `XRECHNUNG-BT-49` (electronic addresses of seller and buyer; own identifiers);
- own findings: `SYNTAX-1` (error: the document is not a readable invoice), `PROFILE-1` (warning: no specification identifier of a known profile), `PDF-1` (warning: the PDF does not identify itself as PDF/A-3 in its XMP metadata).

**Why a subset:** the official rules ship as Schematron artefacts (EUPL-1.2 in the KoSIT and ConnectingEurope releases) and the Mustang `validator` module pulls veraPDF (dual-licensed GPL-3.0 or MPL-2.0) and a Schematron engine. Those licences do not fit a library that is embedded in other teams' engines under Apache-2.0, so the connector depends only on the Mustang `library` module (Apache-2.0) and implements the rules above in Java. **Mitigation:** for a legally binding check, run the official validator (KoSIT validator for XRechnung, the Mustang validator or the Factur-X checks for ZUGFeRD) on the file; the connector's findings use the official rule ids, so a finding and an official report can be compared.

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.e-invoice</groupId>
  <artifactId>e-invoice-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

Register the plugin next to the connect plugin (the order does not matter). It validates the limits at startup, makes the `e-invoice` connector use them and exposes the `einvoice` delegate bean:

```java
EInvoiceConnectorPlugin einvoice = new EInvoiceConnectorPlugin();
einvoice.setMaxLines(1_000);
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(einvoice);
```

Without the plugin the connector still works with the default limits (and logs a warning once); the delegate needs the plugin. The Connect registry keeps one connector instance per JVM, but the connector looks up the plugin of the engine that runs the call, so **every engine of a JVM keeps its own limits**.

Spring Boot: the starter configures everything from properties.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.e-invoice</groupId>
  <artifactId>e-invoice-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Shared engine or distribution: put `e-invoice-connector` and all of its runtime dependencies into the engine's `lib` folder. The complete list is the output of `./mvnw -pl connectors/e-invoice/e-invoice-connector dependency:copy-dependencies -DincludeScope=runtime` (measured: 54 runtime jars, which with `e-invoice-connector` itself are 55 files; Operaton, the Connect plugin and SLF4J are `provided` and not among them): `org.mustangproject:library`, `Saxon-HE` with `xmlresolver` and `xmlresolver:data`, `fop-core` with the Apache XML Graphics and Batik jars, `commons-io`, `pdfbox`, `pdfbox-io`, `fontbox`, `preflight`, `xmpbox`, `dom4j`, `en16931-cii2ubl` with the `ph-*` jars, `jakarta.xml.bind-api` and `jakarta.activation-api`, `commons-logging`. A jar missing from the folder shows as a `NoClassDefFoundError` on the first PDF or creation call. The extension's [NOTICE](NOTICE) lists the licences of the bundled jars. Make sure `operaton-engine-plugin-connect` is active, and add the plugin to `bpm-platform.xml`. All of its properties are numbers or booleans, which `bpm-platform.xml` can set, so **no subclass is needed**:

```xml
<plugin>
  <class>io.github.kthoms.operaton.connector.einvoice.EInvoiceConnectorPlugin</class>
  <properties>
    <property name="maxLines">1000</property>
    <property name="maxDocumentBytes">10485760</property>
  </properties>
</plugin>
```

The engine ships its own Jackson. The connector excludes Mustang's `jackson-databind` (Mustang uses only its annotations) because a newer databind than the engine's breaks the engine's Jackson modules; keep it excluded when you copy the jars by hand.

## Usage

One connector id `e-invoice` with an `operation` parameter: `PARSE`, `CREATE_XML`, `CREATE_PDF`, `VALIDATE`. The delegate `${einvoice}` takes the same parameters as input parameters and returns its outputs as local variables prefixed with `einvoice` (`einvoiceInvoice`, `einvoiceProfile`, `einvoiceValid`, ...). Do not name a process variable `einvoice`: it would shadow the delegate bean.

### Validate and read an incoming invoice

```xml
<serviceTask id="validate" name="Validate invoice">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">VALIDATE</operaton:inputParameter>
        <operaton:inputParameter name="documentVariable">invoiceDocument</operaton:inputParameter>
        <operaton:outputParameter name="valid">${valid}</operaton:outputParameter>
        <operaton:outputParameter name="findings">${findings}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>e-invoice</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

`PARSE` takes the same `documentVariable` (a file value, byte array or stream holding a PDF or XML) and gives `invoice`, `format` (`PDF` or `XML`), `syntax` (`CII` or `UBL`), `profile`, `lineCount` and `xml` (the invoice XML as a file value, the embedded XML for a PDF).

The `invoice` map has the keys `guidelineId`, `number`, `typeCode`, `issueDate`, `dueDate`, `deliveryDate`, `currency`, `buyerReference`, `note`, `paymentTerms`, `seller`, `buyer` (each with `name`, `street`, `additionalStreet`, `postalCode`, `city`, `country`, `vatId`, `taxNumber`, `legalId`, `endpointId`, `endpointScheme`, `contactName`, `contactPhone`, `contactEmail`), `payment` (`meansCode`, `iban`, `bic`, `accountName`), `lines` (`id`, `name`, `description`, `quantity`, `unit`, `unitPrice`, `lineTotal`, `vatCategory`, `vatRate`), `allowancesCharges` (`charge`, which is `true` for a charge and `false` for an allowance, `amount`, `reason`, `vatCategory`, `vatRate`; document level only, and only when the document has any), `vatBreakdown` (`category`, `rate`, `basisAmount`, `taxAmount`, `exemptionReason`, `exemptionReasonCode`) and `totals` (`lineTotal`, `allowanceTotal`, `chargeTotal`, `taxBasisTotal`, `taxTotal`, `grandTotal`, `prepaid`, `rounding`, `duePayable`). A value the document lacks is an absent key, not `null`.

### Create an XRechnung or a ZUGFeRD PDF

```xml
<operaton:inputParameter name="operation">CREATE_PDF</operaton:inputParameter>
<operaton:inputParameter name="invoice">${invoiceData}</operaton:inputParameter>
<operaton:inputParameter name="profile">EN16931</operaton:inputParameter>
<operaton:inputParameter name="language">DE</operaton:inputParameter>
<operaton:inputParameter name="resultVariable">invoiceFile</operaton:inputParameter>
```

`invoice` is a map with the keys `number`, `issueDate`, `currency`, `seller`, `buyer`, `lines` (required) and `dueDate`, `deliveryDate`, `typeCode` (default `380`), `buyerReference`, `note`, `paymentTerms`, `payment`. A party takes `name`, `street`, `additionalStreet`, `postalCode`, `city`, `country`, `vatId`, `taxNumber`, `legalId`, `endpointId`, `endpointScheme` (default `EM`), `contactName`, `contactPhone`, `contactEmail`; `payment` takes `meansCode` (default `58`), `iban`, `bic`, `accountName`; a line takes `name`, `quantity`, `unitPrice`, `vatRate` (required) and `id`, `description`, `unit` (default `C62`), `vatCategory` (default `S`). **Totals, the VAT breakdown and the guideline are computed, not input**: a key outside these lists fails the call naming it, so a parsed invoice cannot be fed back unchanged (take the keys you need from it). When `dueDate` is given and `paymentTerms` is not, the terms text is `Payment due by <date>`.

**What each profile holds.** Before a document is returned it is read back and compared with the input key by key (`note`, `paymentTerms`, the party and payment keys above, the line keys, the dates and the amounts). A key the written document does not hold makes the call fail with a data error that names the key (`The chosen profile cannot hold 'payment.bic'`) and never quotes the value, because a document that silently lacks a key is worse than no document. `EN16931`, `EXTENDED` and `XRECHNUNG` hold every key of the input. `BASIC` holds no `payment.bic` and no `buyer.contactName`, `buyer.contactPhone` or `buyer.contactEmail` (its seller contact is held); give those keys only with another profile. `paymentTerms` is compared only when given: the writer derives a text from `dueDate` when it is absent.

With `CREATE_PDF` and no base PDF the invoice is rendered by the Mustang visualizer as a PDF/A-3 in the language `EN`, `DE` or `FR`; with `pdf` or `pdfVariable` (a PDF/A-1 or PDF/A-3 document without an invoice) the XML is embedded in your layout.

### Parameters

| Parameter | Operation | Meaning |
|---|---|---|
| `operation` | all | One of the four operations (case-insensitive). Required. |
| `bpmnErrorCode` | all | Turn a failure caused by the data into a BPMN error with this code. Optional. |
| `document` / `documentVariable` | `PARSE`, `VALIDATE` | The invoice, or the name of the process variable that holds it (file value, byte array or stream). Exactly one. |
| `failOnInvalid` | `VALIDATE` | Make an invoice that breaks a rule an exception. Default `false`. |
| `invoice` | `CREATE_*` | The invoice data, see above. Required. |
| `profile` | `CREATE_*` | `BASIC`, `EN16931` (default), `EXTENDED` or `XRECHNUNG`. |
| `version` | `CREATE_*` | The XRechnung version; optional, only with `XRECHNUNG`, and `3.0` is the only value (the guideline `urn:xeinkauf.de:kosit:xrechnung_3.0` and the BR-DE rules of 3.0). Any other value, or the parameter with another profile, fails the call: nothing is written under a version it does not match. ZUGFeRD and Factur-X are written as ZUGFeRD 2 / Factur-X 1.0 whatever the profile. |
| `validate` | `CREATE_*` | Fail when the invoice breaks a rule. Default `true`; with `false` the findings are returned. |
| `pdf` / `pdfVariable` | `CREATE_PDF` | A PDF/A to embed the XML in. At most one; without either the invoice is rendered. |
| `language` | `CREATE_PDF` | `EN` (default), `DE` or `FR`, for the rendered invoice only. |
| `fileName`, `resultVariable` | `CREATE_*` | Name of the file value (no path, no control characters, at most 255 characters; default `invoice.xml` / `invoice.pdf`) and the variable that also receives it. |

Outputs: `PARSE`: `invoice`, `format`, `syntax`, `profile`, `lineCount`, `xml`. `VALIDATE`: `valid`, `errorCount`, `warningCount`, `findings` (a list of maps with `severity`, `rule`, `location`, `message`), `format`, `profile`, and `syntax`, `lineCount` when the document could be read. `CREATE_XML` and `CREATE_PDF`: `document` (file value), `size`, `profile`, `invoice` (read back), `findings`, `errorCount`, `warningCount`, and `xml` for `CREATE_PDF`. All: `operation`. A parameter that is unknown or does not apply to the operation fails the task with the connector. The delegate reads only the listed names from the local variables of the activity and ignores any other (a misspelled input parameter is simply missing); use `documentVariable` with it. An output mapping `${document}` alone stores only the content, because expressions resolve a file value to its content: use `resultVariable` to keep the file value.

## Configuration

Spring Boot properties under `operaton.extensions.connector.e-invoice`; the plugin has a setter of the same meaning for each (`setMaxDocumentBytes`, `setMaxXmlDepth`, `setMaxXmlElements`, `setMaxLines`, `setParseTimeoutMillis`, `setMaxConcurrentParses`) in `EInvoiceConnectorPlugin`, which also has `setRegisterDelegateBean` (default `true`: register the delegate as bean `einvoice`; the starter registers the bean itself). The plugin validates its configuration when the engine starts (an invalid value fails the startup naming the limit) and is frozen from then on. Memory is bounded by the document size: a document is held in memory several times (bytes, DOM, model).

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the Spring Boot auto-configuration is active (Spring Boot only). |
| `max-document-size` | data size | `20MB` | The largest PDF or XML read or written (also the largest embedded XML); 1 to 2147483639 (`setMaxDocumentBytes`). |
| `max-xml-depth` | integer | `32` | The deepest element nesting accepted; 4 to 1000 (`setMaxXmlDepth`). |
| `max-xml-elements` | integer | `1000000` | The largest number of elements in an invoice XML; at least 1 (`setMaxXmlElements`). |
| `max-lines` | integer | `10000` | The largest number of invoice lines read or written; at least 1 (`setMaxLines`). |
| `parse-timeout` | duration | `30s` | The longest a read, a validation or the embedding in a base PDF may take, waiting for a free parse slot included; longer fails the call and cancels the parse. Minimum 1 ms. Give a unit in the Spring property (`30s`, `2m`); a bare number is milliseconds (plugin: `setParseTimeoutMillis`, always milliseconds). |
| `max-concurrent-parses` | integer | `4` | Largest number of such parses that run at the same time in this engine; a call waits for a slot up to `parse-timeout`. A parse that ignores the cancellation keeps its slot until it ends. Range 1 to 1000 (`setMaxConcurrentParses`; a value outside it stops the engine at startup). Keep `parse-timeout` below the job's lock duration: the slot wait holds the job. |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

There is no external system: the tests run Mustang 2.27.0 (creating CII XML and PDF/A-3, FOP rendering) and the connector's own reader and rules on the embedded engine (H2) of each version, and the example runs against PostgreSQL 17. The connector uses the public connector SPI and engine-internal accessors (`Context.getProcessEngineConfiguration()` and `CompositeProcessEnginePlugin`, to find the plugin of the running engine; `Context.getBpmnExecutionContext()`, for `documentVariable` and `resultVariable`), which the tests exercise on every verified minor.

## Example

[`example/`](example/): an accounts-payable process that validates, reads and routes supplier invoices by gross total, and a billing process that turns an order into an XRechnung XML for a public sector customer (an order with a buyer reference) or a ZUGFeRD PDF for any other.

## Development

```bash
cd connectors/e-invoice   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl e-invoice-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

Dependencies: [Mustang project](https://www.mustangproject.org/) `library` 2.27.0 (Apache-2.0; creates the CII XML, embeds it in PDF/A, renders with FOP). Transitive: Saxon-HE (**MPL-2.0**, used unmodified as a binary dependency, which MPL-2.0 permits in an Apache-2.0 work), Apache FOP and PDFBox (Apache-2.0), dom4j (BSD-style), `jakarta.xml.bind-api` (EDL-1.0/BSD-3-Clause), `en16931-cii2ubl` (Apache-2.0), `jsr305` (BSD-3-Clause). `xml-apis-ext` is excluded from the Mustang dependency: it only carries `org.w3c.css.sac`, `org.w3c.dom.svg` and `org.w3c.dom.smil`, which Batik needs to render SVG images, and invoice rendering loads none of them (the tests render and read PDFs without it). The Mustang `validator` module is **not** used (veraPDF is GPL-3.0/MPL-2.0 dual-licensed, the bundled Schematron artefacts are EUPL-1.2). Fresh code: nothing is ported from another project. The document and value helpers, the exception pair and the per-engine plugin lookup are adapted from `connectors/iso20022` of this repository (an extension may not depend on another), with an "Adapted from" note in the file.

Tested against: the real Mustang library and a real PDFBox/FOP rendering (no stub of either), the real embedded engine of each Operaton minor, PostgreSQL 17 in the example. There is no external service.

Tests: reading CII (written by the connector) and UBL (a made-up fixture), the rules at their boundaries (a wrong sum, a missing buyer reference, a zero rate without an exemption reason, a currency and a country outside the code lists), creating every creatable profile and reading each back, PDF creation, embedding into a PDF/A (a base PDF is parsed strictly) and rejecting a PDF that is none or already holds an invoice, hostile input (XXE, billion laughs, depth, element and line caps, a 1E999999999 amount, an unreadable PDF; messages never contain the document), and BPMN on the embedded engine through connector and delegate (async included, BPMN error, incidents without the content, the plugin's limits, the shared-engine registration with `PropertyHelper`), a table test with one row per documented rule (the README's rule list is parsed, so a listed rule without a row fails), hostile values (a long multi-line marker in every attribute and text of three invoices, in every create input leaf and in every parameter, checked on every message, location and cause), flate bombs as the embedded XML, the XMP metadata and an object stream (run with a 255 MB heap: object stream, cross reference stream, LZW, chained filters, escaped names, 1 KiB of dictionary padding, each `stream` keyword form, many streams beyond the total, a huge predictor row, and the Mustang fixtures still read), and two invoices of another producer (a CII XML and a ZUGFeRD PDF of the Mustang project, see [NOTICE](NOTICE)). The other sample invoices are made up for this repository.

### Design notes and best-guess decisions

- **One connector id with an `operation` parameter**, and the delegate in the `connector` package next to the connector (as `connectors/iso20022` and `connectors/pdf` do): the parameters of all four operations are validated in one place, `EInvoiceAction`, which the connector and the delegate share, so an unknown or inapplicable parameter fails the same way in both and a new operation is added once.
- **Own reader and rules instead of Mustang's importer and validator**: the importer logs and ignores PDF errors, reads CII only, and the validator brings licences that do not fit (see above). The reader accepts CII and UBL; the rules are a documented subset.
- **Mustang is used for writing only**; the generated XML is read back, compared with the input and checked, so a Mustang quirk (it formats dates with `SimpleDateFormat` in the JVM's default zone and locale, and writes a "Please remit until" sentence when there is a due date but no terms) cannot silently change the invoice. Dates are handed over as midnight of the default zone, the payment terms text is always set explicitly.
- **Create writes CII only**; UBL creation is not offered. It would need the helger CII to UBL conversion, which is not part of what ZUGFeRD or XRechnung-CII users need; UBL invoices can still be read and validated.
- **A parsed invoice cannot be fed back into create**: computed keys are rejected loudly instead of being ignored, so a stale total never overrides the computed one.
- **Parse timeout and slots.** `PARSE` and `VALIDATE` (PDF and XML) and the embedding of an invoice in a caller's base PDF (`CREATE_PDF` with a base PDF) read untrusted documents, so each runs on a pooled daemon thread (`einvoice-parse-N`) instead of the engine's job thread, under `parse-timeout` and at most `max-concurrent-parses` at a time. On timeout the thread is interrupted and the parse stops at the next XML element, PDF object or chunk of decompressed data; a timeout fails the task with an `EInvoiceOperationException` that names `parse-timeout` (no BPMN error: the document was not judged, so `VALIDATE` does not turn it into a `SYNTAX-1` finding; the job retries and ends in an incident). PDFBox and the JDK XML parser cannot be interrupted inside one object or one DOM build, so a parse that never reaches a check keeps its slot until it ends: a hostile document can occupy at most `max-concurrent-parses` threads, never more. A call that gives up (timeout, interrupt) before its parse started returns its slot itself and the parse never runs; a slot is returned exactly once on every path (also when starting the parse thread fails, for example with `OutOfMemoryError: unable to create native thread`). Cooperative cancellation happens at: every element of the XML scan, every node of the embedded file tree walk, every object the PDF parser loads, every chunk of a decoded stream and, for the embedding in a base PDF, every object stream that is loaded; the library calls between these checks cannot be cancelled. A call that times out while its parse is already running counts as a failed attempt and uses a retry; the call fails with `parse-timeout` in its message, but the parse keeps its slot until it reaches its next check or ends, and a WARN is logged naming the operation, the timeout and the free slots. When all slots are stuck this way the connector refuses further calls (`max-concurrent-parses` in the message) until those parses end. Keep `parse-timeout` below the job's lock duration, because the wait for a slot holds the job. A retried job parses again, which has no side effect outside the engine. The plugin's `close()` stops the parse threads and makes a call that waits for a slot fail at once with `The E-Invoice service is closed` (the starter calls it when the context closes).
- **`VALIDATE` returns findings, `CREATE_*` fails**: a received invoice that is wrong is a normal business case; a created one that is wrong is a bug in the process data.
- **Top-level outputs are bounded strings**, nested maps and lists are object variables; no `LongText` helper and no string variable limit handling is needed.
- **Profiles**: creation supports `BASIC`, `EN16931`, `EXTENDED`, `XRECHNUNG`; the delegate bean is `einvoice` because `${e-invoice}` would be read as a subtraction.
- **PDF/A input is not verified by a PDF/A validator** (veraPDF is not used): the connector checks the XMP part identification and lets Mustang refuse documents it cannot handle.

### Internal API

The connector uses these engine-internal (non-public) types:

- `EInvoiceConnectorPlugin`: extends `AbstractProcessEnginePlugin` and receives `ProcessEngineConfigurationImpl` (`org.operaton.bpm.engine.impl.cfg`), the usual way a plugin registers itself.
- `EInvoiceConnector`: `Context.getProcessEngineConfiguration()` with `ProcessEngineConfigurationImpl`, `ProcessEnginePlugin` and `CompositeProcessEnginePlugin` find the `EInvoiceConnectorPlugin` of the running engine, to read its limits; `Context.getBpmnExecutionContext()` with `BpmnExecutionContext` reaches the running activity for `documentVariable` and `resultVariable`.
- `EInvoiceConnector`, `EInvoiceRequest`, `EInvoiceResponse`: the connector SPI base classes `AbstractConnector`, `AbstractRequestInvocation`, `AbstractConnectorRequest` and `AbstractConnectorResponse` (`org.operaton.connect.impl`), as every Operaton connector uses them.

The tests exercise them on Operaton 2.0, 2.1 and 2.2.
