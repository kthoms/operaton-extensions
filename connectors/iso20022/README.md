# ISO 20022 connector

Generate SEPA credit transfer and direct debit files (pain.001, pain.008) and parse bank statements and notifications (camt.053, camt.054) into process variables, for payment-run and reconciliation processes.

## When to use

- A process **pays suppliers or collects money by SEPA**: it holds the payments as process data and must hand the bank an ISO 20022 file (`pain.001.001.09` for credit transfers, `pain.008.001.08` for direct debits), without a hand-written XML template.
- A process **reconciles the bank's report**: the bank delivers a statement (`camt.053.001.08`) or a debit/credit notification (`camt.054.001.08`), and the process needs its entries as data (amount, currency, credit or debit, booking date, end-to-end id, remittance information) to match them with open items.
- The message comes from outside, so it is read **defensively**: no DTD, no external entities, a cap on size, depth and element count, and failures that never echo the content (messages are stored with incidents and shown in Cockpit).

Not for: other message types or versions (`pain.001.001.03`, `camt.052`, `pacs.*`, SWIFT MT), non-SEPA payments (only EUR, only SEPA countries' IBANs), several payment information blocks in one file (one run is one block: one debtor, one execution date), transferring the file to the bank (EBICS, SFTP, a bank API: use a connector for the channel), or deciding what a payment means: the connector writes and reads messages, matching belongs in the process (a delegate, a DMN table). **No network access is made, ever.**

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Validation | A generated file is checked by rules that mirror the facets of the schema and the EPC rulebook instead of an XSD: IBAN mod-97 checksum and the length of each SEPA country, BIC layout, the SEPA character set (a character outside it fails, or is replaced with `transliterate=true`), field lengths, the SEPA creditor identifier's check digits, EUR only, amounts above zero and up to `999999999.99` with at most two decimals (kept as `BigDecimal`, a `double` is rejected), unique end-to-end ids (except `NOTPROVIDED`), and the number and sum of the transactions. **The XSDs are not bundled** (the ISO and EPC licences for redistribution are not clear), so the output is not validated against the XSD itself; the message is built from the typed Prowide model, which only produces the elements of the schema. A bank's XSD check remains the last gate, run it in your test environment with the XSD you are licensed to use. |
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident. Messages name the field path (`payments[2].creditorIban has an invalid checksum`), never the value. A parse failure names the problem (`The message contains a DOCTYPE declaration; DTDs are not accepted`) but never quotes the document, and a library failure is reported by the class only. The Prowide library logs through `java.util.logging` (logger names under `com.prowidesoftware`) and may quote statement content (names, IBANs) in its own messages when a parse fails: in production keep `com.prowidesoftware` at `WARN` or above, route it to a restricted log, or silence it. Failures caused by the **data** are deterministic: give the task a retry cycle of `R1` or use `bpmnErrorCode`. |
| BPMN error | With the parameter `bpmnErrorCode`, a failure caused by the data (an invalid IBAN, a statement that is not well-formed, hostile or over a limit) throws a BPMN error with that code, for an error boundary event. A **wrong call** (unknown or missing parameter) is never converted: it fails the job. **Trap:** an output parameter on a task with an error boundary event fails with `Unknown property used in expression` when the error interrupts the task (the engine maps the outputs of the interrupted task, and the output variables do not exist), shown for a delegate (`${iso20022Entries}`); do not map outputs on a task with an error boundary event, and read the results on the normal path in a task of their own. |
| Statement entries | Every transaction is one entry: a batch entry with several `TxDtls` gives one entry per transaction. Absent values are absent keys, not `null`. `creditDebit`, `counterpartyName` and `counterpartyIban` are **as booked**: they follow the `CdtDbtInd` of the transaction (else of the entry) and ignore the `reversal` flag, so a reversal of a debit has `creditDebit` `DEBIT` and `reversal` `true`; test `reversal` before you treat an entry as a payment. A batch entry whose transactions carry no amount of their own (`Amt` or `AmtDtls/TxAmt`) is rejected, because the entry amount cannot be split between them: the statement fails with a data error. Dates are ISO strings (`2026-12-28`), amounts `BigDecimal`. A booking or value date the bank gives as a date-time keeps the date as written in the message: its offset is not applied, so a booking never moves to another day. Statements with several accounts give entries with `statementId` and `accountIban`. |
| Output | `entries` is a list of maps (up to `max-entries`, 50,000 by default) stored by the engine as an object variable in Java serialization format (works with the default engine configuration; only JDK types are stored); a large statement makes a large variable, written to the runtime and again to the history tables, so lower `max-entries` or map out only what the process needs. `messageId` must have at most 35 characters (Max35Text) or the statement fails with a data error. A generated file is a file value; with `resultVariable` it is also stored under that name. An output mapping `${document}` alone stores only the content, because expressions resolve a file value to its content. |
| Idempotency | No operation has a side effect outside the process. The same input gives the same file, except for the generated creation time, which `creationDateTime` pins. |
| Limits | Exceeding a limit fails the task; nothing is truncated (see [Configuration](#configuration)). |
| Hostile XML | Statements are scanned before they are mapped to the model: a `DOCTYPE`, an entity reference or a wrong namespace of the `Document` element is rejected, and the size, the nesting depth and the element count are capped, and so is the number of `Ntry` and of `TxDtls` elements (each over `max-entries` is refused before the message is mapped, so empty entries cannot use up memory); the scan reads with the JDK's StAX parser with DTD support off. Amounts given as a string are limited to 24 characters (checked before any arithmetic), and a `documentVariable` holding an object variable is refused without being deserialized. Tested with an external entity file, an external DTD and parameter entity (no connection is made), billion laughs, a UTF-16 `DOCTYPE`, 50,000 nested elements (no stack overflow) and exact boundaries of every limit. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.iso20022</groupId>
  <artifactId>iso20022-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

Register the plugin next to the connect plugin (the order does not matter). It validates the limits at startup, makes the `iso20022` connector use them and exposes the `iso20022` delegate bean:

```java
Iso20022ConnectorPlugin iso20022 = new Iso20022ConnectorPlugin();
iso20022.setMaxEntries(20_000);
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(iso20022);
```

Without the plugin the connector still works with the default limits (and logs a warning once); the delegate needs the plugin. The Connect registry keeps one connector instance per JVM, but the connector looks up the plugin of the engine that runs the call, so **every engine of a JVM keeps its own limits**.

Spring Boot: the starter configures everything from properties.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.iso20022</groupId>
  <artifactId>iso20022-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

Shared engine or distribution: put `iso20022-connector` and its dependencies (`pw-iso20022`, `pw-swift-core`, `jaxb-impl` and its API, `commons-lang3`, `commons-text`, `gson`) into the engine's `lib` folder, make sure `operaton-engine-plugin-connect` is active, and add the plugin to `bpm-platform.xml` (a `ProcessEnginePlugin` entry with class `io.github.kthoms.operaton.connector.iso20022.Iso20022ConnectorPlugin` and its properties).

## Usage

One connector id `iso20022` with an `operation` parameter: `GENERATE_PAIN001`, `GENERATE_PAIN008`, `PARSE_CAMT053`, `PARSE_CAMT054`. The delegate `${iso20022}` takes the same parameters as input parameters and returns its outputs as local variables prefixed with `iso20022` (`iso20022Document`, `iso20022Entries`, `iso20022EntryCount`, ...). Do not name a process variable `iso20022`: it would shadow the delegate bean.

### Generate a credit transfer file

```xml
<serviceTask id="generatePaymentFile" name="Generate payment file">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">GENERATE_PAIN001</operaton:inputParameter>
        <operaton:inputParameter name="messageId">${runId}</operaton:inputParameter>
        <operaton:inputParameter name="debtor">${debtor}</operaton:inputParameter>
        <operaton:inputParameter name="requestedExecutionDate">${executionDate}</operaton:inputParameter>
        <operaton:inputParameter name="payments">${payments}</operaton:inputParameter>
        <operaton:inputParameter name="resultVariable">paymentFile</operaton:inputParameter>
        <operaton:outputParameter name="controlSum">${controlSum}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>iso20022</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

`debtor` is a map `{name, iban, bic?}`; `payments` is a list of maps `{endToEndId, amount, creditorName, creditorIban, creditorBic?, remittanceInfo?, instructionId?, currency?}` with `amount` as `BigDecimal` (or an integer, or a plain decimal string) and `currency`, if given, must be `EUR`. `GENERATE_PAIN008` takes `creditor` (`{name, iban, creditorId, bic?}`), `requestedCollectionDate`, `sequenceType` (`OOFF`, `FRST`, `RCUR`, `FNAL`), `localInstrument` (`CORE` default, `B2B`) and `collections` (`{endToEndId, amount, debtorName, debtorIban, mandateId, mandateSignatureDate, debtorBic?, remittanceInfo?, currency?}`, `currency` again only `EUR`).

### Read a bank statement

```xml
<operaton:inputParameter name="operation">PARSE_CAMT053</operaton:inputParameter>
<operaton:inputParameter name="documentVariable">statement</operaton:inputParameter>
<operaton:inputParameter name="bpmnErrorCode">STATEMENT_INVALID</operaton:inputParameter>
<operaton:outputParameter name="entries">${entries}</operaton:outputParameter>
```

An entry is a map with `amount`, `currency`, `creditDebit` (`CREDIT` or `DEBIT`), `reversal`, and when the message has them `statementId`, `accountIban`, `accountCurrency`, `entryReference`, `status`, `bookingDate`, `valueDate`, `endToEndId`, `instructionId`, `paymentInformationId`, `mandateId`, `accountServicerReference`, `counterpartyName`, `counterpartyIban`, `remittanceInfo`, `creditorReference` and `additionalInfo`.

### Parameters

| Parameter | Operation | Meaning |
|---|---|---|
| `operation` | all | One of the four operations (case-insensitive). Required. |
| `bpmnErrorCode` | all | Turn a failure caused by the data into a BPMN error with this code. Optional. |
| `messageId` | `GENERATE_*` | Message identification, up to 35 characters. Required. |
| `debtor` / `creditor` | pain.001 / pain.008 | The account holder, see above. Required. |
| `requestedExecutionDate` / `requestedCollectionDate` | pain.001 / pain.008 | A `LocalDate` or `yyyy-MM-dd`. Required. |
| `payments` / `collections` | pain.001 / pain.008 | The transactions (at most `max-payments`). Required. |
| `sequenceType` | pain.008 | `OOFF`, `FRST`, `RCUR` or `FNAL`. Required. |
| `localInstrument` | pain.008 | `CORE` or `B2B`. Default `CORE`. |
| `creationDateTime` | `GENERATE_*` | A `LocalDateTime` or an ISO-8601 string without zone, such as `2026-12-31T08:00:00`. Pins the creation time (default: now, UTC). |
| `initiatingPartyName` | `GENERATE_*` | Default: the debtor's or creditor's name. |
| `paymentInformationId` | `GENERATE_*` | Default: the message id. |
| `batchBooking` | `GENERATE_*` | Default `true`. |
| `transliterate` | `GENERATE_*` | Replace umlauts, accents and `&` instead of rejecting them. Default `false`. |
| `fileName`, `resultVariable` | `GENERATE_*` | Name of the file value (no path, no control characters; default `pain.001.xml` / `pain.008.xml`) and the variable that also receives it. |
| `document` / `documentVariable` | `PARSE_*` | The message, or the name of the process variable that holds it (file value, byte array or stream). Exactly one. |

Outputs: `GENERATE_*`: `document` (file value, `application/xml`), `messageId`, `paymentCount`, `controlSum`, `size`. `PARSE_*`: `entries`, `entryCount`, `messageId`, `creationDateTime`, `reportCount`, `accountIbans`. All: `operation`. `entryCount` is the number of items of `entries`, that is the number of **transactions** (a batch entry counts once per transaction). A parameter that is unknown or does not apply to the operation fails the task with the connector. The delegate reads only the listed names from the local variables of the activity and ignores any other (a misspelled input parameter is simply missing); use `documentVariable` with it.

## Configuration

Spring Boot properties under `operaton.extensions.connector.iso20022`; the plugin has a setter of the same meaning for each (`setMaxDocumentBytes`, `setMaxXmlDepth`, `setMaxXmlElements`, `setMaxEntries`, `setMaxPayments`) in `Iso20022ConnectorPlugin`, which also has `setRegisterDelegateBean` (default `true`: register the delegate as bean `iso20022`; the starter registers the bean itself). The plugin validates its configuration when the engine starts (an invalid value fails the startup naming the limit) and is frozen from then on. Memory is bounded by the document size: the message is held in memory several times (bytes, text, model, entries).

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the Spring Boot auto-configuration is active (Spring Boot only). |
| `max-document-size` | data size | `10MB` | The largest message read or written, in bytes; 1 to 2147483639 (`setMaxDocumentBytes`). |
| `max-xml-depth` | integer | `32` | The deepest element nesting accepted; 4 to 1000 (`setMaxXmlDepth`). |
| `max-xml-elements` | integer | `1000000` | The largest number of elements in a statement; at least 1 (`setMaxXmlElements`). |
| `max-entries` | integer | `50000` | The largest number of entries read from a statement; at least 1 (`setMaxEntries`). |
| `max-payments` | integer | `10000` | The largest number of payments or collections in one file; at least 1 (`setMaxPayments`). |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

There is no external system: the tests run Prowide ISO 20022 SRU2025-10.4.2 (generating pain.001.001.09 and pain.008.001.08, reading camt.053.001.08 and camt.054.001.08) on the embedded engine (H2) of each version, and the example runs against PostgreSQL 17. The connector uses the public connector SPI and engine-internal accessors (`Context.getProcessEngineConfiguration()` and `CompositeProcessEnginePlugin`, to find the plugin of the running engine; `Context.getBpmnExecutionContext()`, for `documentVariable` and `resultVariable`), which the tests exercise on every verified minor.

## Example

[`example/`](example/): a month-end payment run that generates a pain.001 file for the open invoices and reconciles the bank's camt.053 statement by end-to-end id.

## Development

```bash
cd connectors/iso20022   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl iso20022-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

Dependencies: [Prowide ISO 20022](https://github.com/prowide/prowide-iso20022) `SRU2025-10.4.2` (Apache-2.0; `pw-swift-core` Apache-2.0, `jaxb-impl` EDL/BSD, `commons-lang3`, `commons-text` and `gson` Apache-2.0). Fresh code: nothing is ported. Parts of the connector scaffolding (the document and value helpers, the connector's plugin lookup per engine and the delegate) are adapted from `connectors/spreadsheet` and `connectors/data-transform`, with an "Adapted from" note in the file.

Tests, in three rounds: happy path (generate pain.001 and pain.008, read camt.053 and camt.054, through the connector and the delegate in an embedded engine), bad input (invalid IBAN and BIC, characters outside the SEPA set, duplicate ids, wrong amounts, hostile and unparseable statements, BPMN error boundary) and failure (an async job that fails and is retried without duplicate output, incidents that do not contain statement content, identical files on a re-run). `HostileXmlTest` holds the XML attacks.

Best-guess decisions (recorded for review):

- **Rule-based validation instead of the XSD**, because the XSDs are not bundled (see Behaviour). Rules follow the schema facets and the EPC rulebook.
- **EUR only**, SEPA countries' IBANs only (non-SEPA countries are rejected). Reconciliation helpers match EUR only because the connector produces EUR-only SEPA payments; matching an entry to an open item is one-to-one.
- **No `LongText` and no string-variable limit handling**: every string the connector stores in a variable is bounded (`messageId` at most 35 characters, `fileName` at most 255 characters, the other outputs are numbers, counts or IBANs), and statement text lives only inside the `entries` object, never in a string variable.
- **One payment information block per message**; the agent's BIC is optional and written as `NOTPROVIDED` where the schema demands an agent.
- **Default namespace output** (no `pain:` prefix); the creation time is written with a UTC offset.
- **Transliteration is opt-in**: a character outside the SEPA set fails by default instead of changing the data.
- **Duplicate end-to-end ids are rejected** (except `NOTPROVIDED`): they make reconciliation ambiguous.
- **Dates are ISO strings** in the entries; `java.util.Date` and `double` amounts are rejected as ambiguous.
- Statements: only the versions `camt.053.001.08` and `camt.054.001.08` are accepted; another namespace fails naming it.

### Internal API

The connector uses these engine-internal (non-public) types:

- `Iso20022ConnectorPlugin`: extends `AbstractProcessEnginePlugin` and receives `ProcessEngineConfigurationImpl` (`org.operaton.bpm.engine.impl.cfg`), the usual way a plugin registers itself.
- `Iso20022Connector`: `Context.getProcessEngineConfiguration()` with `ProcessEngineConfigurationImpl`, `ProcessEnginePlugin` and `CompositeProcessEnginePlugin` find the `Iso20022ConnectorPlugin` of the running engine, to read its limits; `Context.getBpmnExecutionContext()` with `BpmnExecutionContext` reaches the running activity for `documentVariable` and `resultVariable`.
- `Iso20022Connector`, `Iso20022Request`, `Iso20022Response`: the connector SPI base classes `AbstractConnector`, `AbstractRequestInvocation`, `AbstractConnectorRequest` and `AbstractConnectorResponse` (`org.operaton.connect.impl`), as every Operaton connector uses them.

The tests exercise them on Operaton 2.0, 2.1 and 2.2.
