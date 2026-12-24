# Data Transform Connector

Evaluate JSONata, XSLT, XPath and JSON Pointer expressions on JSON and XML process data in service tasks, with secure XML processing and limits on time, depth and size.

## When to use

- A process receives data in **another party's schema** (a vendor's JSON order, a carrier's XML notice) and must map it to its own schema before the next step: write the mapping once as a JSONata expression or an XSLT stylesheet, keep it as a **resource of the deployment** next to the process model, and call it from a service task. No script task, no code in the model, no redeployment of the application to change a mapping.
- A process needs **one value out of a document** (a tracking number, an order id, a nested field) to route on or to display: XPath for XML, JSON Pointer or a JSONata path for JSON.
- The mapping must be **safe to run on data from outside**: XML is parsed with the JDK's parser and processor with secure processing, no DOCTYPE (so no external entity and no entity expansion), no extension functions and no access to files or the network, and every call is bounded in evaluation time, nesting depth, input size and output size.

Not for: XSLT 2.0 or 3.0, XQuery or XPath 2.0 and later (the JDK implements 1.0; the stylesheet runs in the processor's forwards-compatible mode, so 2.0 features fail or behave as 1.0), JMESPath (JSONata covers path queries, filters and aggregation on JSON), schema validation (use a delegate or a script task), transforming data that is larger than the limits (everything is held in memory), or calling other systems from an expression (no expression can reach a file, the network or a Java class). For one trivial field access, a process expression such as `${S(order).prop('id')}` with Spin is enough.

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident, or the engine call fails and rolls back. There is no BPMN error. A JSONata **syntax** error names its code and position (`JSONata syntax error S0207 at position 3: Unexpected end of expression`); a JSONata **runtime** error names its code and position only (`JSONata evaluation failed with error T2001 at position 3`), because the library's message can quote data. XML and XSLT errors name line and column and carry the parser's or processor's message, which names elements, not text content (they are localised to the default locale of the JVM). **Messages never contain document values from JSON input or JSONata**: JSON parse errors name line, column and a fixed category (`syntax error`, `unexpected end of input`, `duplicate object key`, ...), never the offending text. They are stored with the incident and shown in Cockpit. One exception you control: the text of an `xsl:message terminate="yes"` in a stylesheet is carried into the message, and a stylesheet can build it from the document, so do not put document values into it. The full library message goes to the engine log at `DEBUG`. |
| Nothing selected | A JSONata expression that is undefined (no match), a JSON Pointer that points nowhere and an XPath expression that selects no node (a location path, for any `resultType`; a function such as `concat()` always has a value) **fail the task** by default (`onNoResult=FAIL`): a mapping that finds nothing is almost always a wrong path. With `onNoResult=NULL` the result is `null` and `found` is `false`. A JSON `null` that the expression does select is a result (`found` is `true`, the result is `null`), and so is an empty XSLT output (an empty string). |
| JSON model | Input text is parsed strictly: duplicate keys, content after the document, comments and unquoted names fail. A string input is always JSON text. A Spin `json` or `xml` variable is not accepted (the call fails with an unsupported type): pass its text, `${S(x).toString()}`. A map, list, number or boolean (for instance the value of a process variable) is used as it is and is not changed; its map keys must be strings and its values JSON types (`String`, `Number`, `Boolean`, `null`, maps, lists). A whole number result is an integer (`19`, not `19.0`), a decimal a double. The JSON `null` as the whole input of a JSONata call fails. |
| Output | `result` is a map, list, string, number or boolean (`resultFormat=VALUE`, the default; a map or list is stored by the engine as an object variable in the Java serialization format, which works with the default engine configuration, and is read back as the same collections) or the compact JSON text (`resultFormat=JSON`). XSLT returns text, XPath a string, number, boolean or list of strings. |
| Long text | The engine stores a string variable in at most 2000 characters on Oracle and 4000 on the other databases. A **text result** longer than `string-variable-limit` (default 2000) is stored as an object value in the JSON data format, which reads back as the same `String`; that needs Spin JSON in the engine (`operaton-engine-plugin-spin` with `operaton-spin-dataformat-json-jackson`), and without it the call fails with an explanation instead of a database error at flush time. The conversion happens in the **delegate** (map `${execution.getVariableLocalTyped('dataTransformResult')}`, a plain `${dataTransformResult}` is unwrapped to a string again) and with the **`resultVariable`** parameter of the connector and the delegate. The connector's response parameters are read as plain values by an output mapping, so an output mapping of `${result}` stores a string and fails over the limit of your database: use `resultVariable` for results that can be long. |
| Idempotency | No operation has a side effect outside the process: the same input gives the same output, so a retried task is safe. |
| Limits | Exceeding a limit fails the task; nothing is truncated (see [Configuration](#configuration)). |
| Time limit | The evaluation time limit is checked cooperatively: in every evaluation step of a JSONata expression (the library's own guard), and at every write of output of an XSLT transformation. It is **not** a hard stop: see [Known limitations](#known-limitations-and-their-mitigation). |
| Who supplies an expression | An expression, stylesheet or pointer is code that runs with the privileges of the engine (it cannot reach files, the network or Java classes, but **an expression author can exhaust the CPU and the heap of the engine**: the JVM cannot bound the memory of one evaluation, see the known limitations). **Inline** (a parameter in the process model) and **deployment** (a resource found by name in the deployment of the running process definition) are on by default: whoever can deploy a model can already run a script task. **Variable** is off by default: whoever can start an instance or set a process variable could then supply the expression. Memory and time of an evaluation are only partly bounded, so **expression authors must be trusted**: this is why `variable` is off by default. Turn it on with `expression-sources` only where that is who you want to give it to. |
| Reach of an expression | No file, no network, no class loading: JSONata has no such functions; XSLT runs with secure processing, with `document()`, `xsl:import` and `xsl:include` refused (nothing external can be loaded, so a stylesheet must be one resource) and extension functions (`java:`, `xalan:`, script elements) refused; XPath runs with secure processing and no extension functions; a DOCTYPE in any XML (input or stylesheet) is refused. There is no request to a host a process author can influence, so there is no server-side request forgery surface. |

## Installation

Plain engine or any JVM application:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.data-transform</groupId>
  <artifactId>data-transform-connector</artifactId>
  <version>0.1.0</version>
</dependency>
```

The artifact brings the JSONata library (`com.dashjoin:jsonata`, Apache-2.0) and expects `operaton-engine-plugin-connect`, SLF4J and Jackson (`jackson-databind` 2.15 or later) on the class path: a Spring Boot application and the engine's FEEL implementation bring Jackson, otherwise add it.

Register the plugin next to the connect plugin (the order does not matter). It validates the limits at startup, makes the `data-transform` connector use them and exposes the `dataTransform` delegate bean:

```java
DataTransformConnectorPlugin transform = new DataTransformConnectorPlugin();
transform.setMaxEvaluationTimeMillis(2_000);
transform.setExpressionSources("inline,deployment");
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(transform);
```

Without the plugin, the `data-transform` connector still works with the default limits and logs a warning once; the delegate needs the plugin. The Operaton Connect registry keeps one connector instance per JVM, but the connector looks up the plugin of the engine that runs the call, so **every engine of a JVM keeps its own limits**: a second engine or plugin neither replaces nor weakens the limits of the first.

Spring Boot: the starter configures everything from properties.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.data-transform</groupId>
  <artifactId>data-transform-connector-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

```yaml
operaton:
  extensions:
    connector:
      data-transform:
        max-evaluation-time: 2s
        expression-sources: inline, deployment
```

To find a mapping resource by name, deploy it in the same deployment as the process model, under the name the model uses: `repositoryService.createDeployment().addClasspathResource("bpmn/order.bpmn").addClasspathResource("mappings/order.jsonata").deploy()`. With Spring Boot, do that in code (as [`VendorOrderDeployer`](example/src/main/java/io/github/kthoms/operaton/connector/datatransform/example/VendorOrderDeployer.java) does, with `operaton.bpm.auto-deployment-enabled: false`): the auto-deployment names a resource by its full location (a file path or a jar URL), which is no name to look a resource up by.

Shared engine or distribution: put `data-transform-connector` and `jsonata` into the engine's `lib` folder, make sure `operaton-engine-plugin-connect` is active, and add the plugin to `bpm-platform.xml` (a `plugin` entry with class `io.github.kthoms.operaton.connector.datatransform.DataTransformConnectorPlugin` and these properties, all text or primitive: `maxInputBytes`, `maxOutputBytes`, `maxExpressionBytes`, `maxEvaluationTimeMillis`, `maxRecursionDepth`, `stringVariableLimit`, `expressionSources`, `registerDelegateBean`):

```xml
<plugin>
  <class>io.github.kthoms.operaton.connector.datatransform.DataTransformConnectorPlugin</class>
  <properties>
    <property name="maxEvaluationTimeMillis">2000</property>
    <property name="expressionSources">inline,deployment</property>
  </properties>
</plugin>
```

## Usage

One connector id `data-transform` with an `operation` parameter: `JSONATA`, `XSLT`, `XPATH` or `JSON_POINTER`. The delegate `${dataTransform}` takes the same parameters as input parameters of the service task and returns its outputs as local variables `dataTransformResult`, `dataTransformFound`, `dataTransformSize` and `dataTransformOperation`. (Do not name a process variable `dataTransform`: it would shadow the delegate bean in expressions.)

### JSONata: map a vendor order from a deployed resource

```xml
<serviceTask id="mapOrder" name="Map order to internal schema">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">JSONATA</operaton:inputParameter>
        <operaton:inputParameter name="inputVariable">vendorOrder</operaton:inputParameter>
        <operaton:inputParameter name="expressionResource">mappings/vendor-to-internal.jsonata</operaton:inputParameter>
        <operaton:outputParameter name="order">${result}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>data-transform</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

The resource `mappings/vendor-to-internal.jsonata` (see [`example/`](example/src/main/resources/mappings/vendor-to-internal.jsonata)):

```
(
  $lines := lines.{ "sku": sku, "quantity": qty, "unitPrice": price, "amount": qty * price };
  { "orderId": orderId, "buyer": customer.name, "lines": [$lines], "total": $sum($lines.amount) }
)
```

An expression can also be written in the model (`expression`, escape `<` and `&`), and values of the process can be passed as variables of the expression with `bindings` (`$min` below); they are values, never part of the expression text:

```xml
<operaton:inputParameter name="expression">items[price &gt;= $min].sku</operaton:inputParameter>
<operaton:inputParameter name="bindings"><operaton:map><operaton:entry key="min">${minimumPrice}</operaton:entry></operaton:map></operaton:inputParameter>
```

JSONata documentation: https://docs.jsonata.org/. A syntax error fails the task with the position of the error in the expression.

### XSLT: render a carrier notice with a stylesheet of the deployment

```xml
<serviceTask id="writeCustomerMessage" name="Write customer message" operaton:delegateExpression="${dataTransform}">
  <extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">XSLT</operaton:inputParameter>
      <operaton:inputParameter name="inputVariable">shipmentNotice</operaton:inputParameter>
      <operaton:inputParameter name="expressionResource">mappings/shipment-notice.xsl</operaton:inputParameter>
      <operaton:inputParameter name="bindings"><operaton:map><operaton:entry key="customerName">${order.buyer}</operaton:entry></operaton:map></operaton:inputParameter>
      <operaton:outputParameter name="customerMessage">${dataTransformResult}</operaton:outputParameter>
    </operaton:inputOutput>
  </extensionElements>
</serviceTask>
```

This mapping stores the result as a plain string, which suits short text like this message; for a result that can exceed `string-variable-limit`, map `${execution.getVariableLocalTyped('dataTransformResult')}` or use `resultVariable` (see [Behaviour worth knowing](#behaviour-worth-knowing)).

`bindings` become the values of the stylesheet's `xsl:param`s (strings, numbers, booleans). The result is the output of the stylesheet as text, whatever its `xsl:output` method is.

### XPath: read one value

```xml
<operaton:inputParameter name="operation">XPATH</operaton:inputParameter>
<operaton:inputParameter name="inputVariable">shipmentNotice</operaton:inputParameter>
<operaton:inputParameter name="expression">/c:ShipmentNotice/c:Tracking/c:Number</operaton:inputParameter>
<operaton:inputParameter name="namespaces"><operaton:map><operaton:entry key="c">http://example.org/carrier</operaton:entry></operaton:map></operaton:inputParameter>
<operaton:outputParameter name="trackingNumber">${result}</operaton:outputParameter>
```

`resultType` is `STRING` (default; for a node set the string value of its first node), `NUMBER` (a number that is not a number fails instead of returning NaN), `BOOLEAN` or `NODESET` (a list of the string values of the nodes). The prefixes of the expression must be declared in `namespaces`: the default namespace of the document has no prefix in XPath 1.0.

### JSON Pointer (RFC 6901): read one value

```xml
<operaton:inputParameter name="operation">JSON_POINTER</operaton:inputParameter>
<operaton:inputParameter name="input">${vendorOrderJson}</operaton:inputParameter>
<operaton:inputParameter name="expression">/customer/country</operaton:inputParameter>
<operaton:inputParameter name="onNoResult">NULL</operaton:inputParameter>
<operaton:outputParameter name="country">${result}</operaton:outputParameter>
```

### From Java

```java
DataTransformService service = new DataTransformService(Settings.defaults());
Result result = service.jsonata("{'total': $sum(lines.(qty * price))}", orderJson, Map.of(), ResultFormat.VALUE);
```

### Parameters

| Parameter | Operations | Meaning |
|---|---|---|
| `operation` | all | `JSONATA`, `XSLT`, `XPATH` or `JSON_POINTER` (case-insensitive, `-` accepted for `_`). Required. |
| `input` | all | The document: JSON or XML text, a file variable (`${upload}` resolves to its content), a byte array or a stream; for JSON also a map, list, number or boolean. |
| `inputVariable` | all | The name of the process variable that holds the document (`input` and `inputVariable`: exactly one). |
| `expression` | all | The JSONata expression, XSLT stylesheet, XPath expression or JSON Pointer, written in the model. Needs the source `inline`. |
| `expressionVariable` | all | The name of the process variable that holds the text (a string, or a file value in UTF-8). Needs the source `variable`. |
| `expressionResource` | all | The name of a resource of the deployment of the running process definition. Needs the source `deployment`. Exactly one of the three expression parameters. |
| `bindings` | `JSONATA`, `XSLT`, `XPATH` | A map of values: the variables `$name` of the expression, or the stylesheet's parameters. JSON-compatible values for JSONata; strings, numbers and booleans otherwise. |
| `resultFormat` | `JSONATA`, `JSON_POINTER` | `VALUE` (default) or `JSON`. |
| `resultType` | `XPATH` | `STRING` (default), `NUMBER`, `BOOLEAN` or `NODESET`. |
| `namespaces` | `XPATH` | A map of prefix to namespace URI. |
| `onNoResult` | `JSONATA`, `XPATH`, `JSON_POINTER` | `FAIL` (default) or `NULL`. |
| `resultVariable` | all | The name of a process variable that receives the result, with the long-text conversion (see [Behaviour worth knowing](#behaviour-worth-knowing)). |

Outputs: `operation`; `result`; `found` (whether the expression selected something); `size` (bytes of the result: UTF-8 bytes of its JSON text or text). A parameter that is unknown or does not apply to the operation fails the task. The `${dataTransform}` delegate reads only the parameter names listed above from the local variables of its activity: a local variable of that name, for instance a multi-instance loop variable called `input`, becomes a parameter.

## Configuration

Spring Boot properties under `operaton.extensions.connector.data-transform`; the plugin has a setter of the same meaning for each (`setMaxInputBytes`, `setMaxOutputBytes`, `setMaxExpressionBytes`, `setMaxEvaluationTimeMillis`, `setMaxRecursionDepth`, `setStringVariableLimit`, `setExpressionSources`). The plugin validates its configuration when the engine starts (a value outside its bounds stops the start and the message names the limit) and is frozen from then on: a setter called after that throws an `IllegalStateException`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the starter configures the connector. |
| `max-input-size` | data size | `5MB` | Largest input document in bytes (UTF-8 for text), 1 byte to just under 2 GB. |
| `max-output-size` | data size | `5MB` | Largest result in bytes (UTF-8 of its text or JSON); the transformation stops when it passes the limit. |
| `max-expression-size` | data size | `256KB` | Largest expression, pointer or stylesheet in bytes, at most 16 MB. |
| `max-evaluation-time` | duration | `10s` | Longest evaluation, 1 millisecond to 1 hour. Plugin: milliseconds. |
| `max-recursion-depth` | integer | `250` | Deepest nesting of evaluation steps of a JSONata expression (this is the guard against a recursion that does not end), 1 to 1000. |
| `string-variable-limit` | integer | `2000` | Longest result text stored as a string variable; longer text becomes a JSON object value (needs Spin JSON). 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it; anything else stops the start. |
| `expression-sources` | list | `inline, deployment` | Where expressions may come from: `inline`, `deployment`, `variable`; at least one. `variable` lets whoever can set a process variable supply an expression, and with it exhaust the engine's CPU and heap (see the known limitations): leave it off unless that is intended. Plugin: a comma-separated string. |

### Memory

Everything is held in memory, per call, and several job executor threads can run at once: choose the limits for the heap of the engine. An XML input is parsed into a tree (DOM for XPath, the processor's own tree for XSLT) that is several times the size of its text; this project has **not measured** the factor, so as a planning figure only, reserve about 20 times `max-input-size` of heap per concurrent XML call. JSON input becomes maps and lists of about the same order. The output is bounded by `max-output-size` while it is produced.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

There is no external system: the tests run the real JSONata library, the JDK's XML processors and the embedded engine (H2) of each version, and the example runs against PostgreSQL 17. The connector uses the public connector SPI and one engine-internal accessor (`Context.getBpmnExecutionContext()`, to reach the running activity for the variable and resource lookups), which the tests exercise on every verified minor.

## Example

[`example/`](example/): a vendor order intake process that maps a webshop vendor's JSON order to the internal schema with a JSONata resource of the deployment, validates it, waits for the carrier's XML shipment notice, reads the tracking number with XPath and writes the customer message with an XSLT stylesheet of the deployment.

## Development

```bash
cd connectors/data-transform   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                           # needs Docker for the example
./mvnw -B -pl data-transform-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The artifact's tests need no container: they run the library, the XML processors and the connector and the delegate on an embedded engine (H2) with committed fixtures in `src/test/resources`. The example's integration test runs the process against PostgreSQL (Testcontainers). The XML processors localise their messages; the tests set the default locale to English while they run.

Design notes and best-guess decisions:

- Fresh implementation. The only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the PDF and AI LLM connectors of this repository, see `NOTICE` and `origin.yml`): text over the `string-variable-limit` becomes a JSON object value.
- **JSONata library: `com.dashjoin:jsonata` 0.9.11** (jsonata-java, the JSONata reference port, Apache-2.0 verified with `gh api repos/dashjoin/jsonata-java -q .license.spdx_id`, listed in `NOTICE`). It has no runtime dependencies, targets Java 11 and has a built-in guard for evaluation time and recursion depth, which is what the issue asks for. The alternative named in the backlog, IBM JSONata4Java (Apache-2.0), has no such guard and brings ANTLR; Saxon-HE (MPL-2.0, not on the list of licenses this repository took dependencies from when this connector was built; allowed as an unmodified binary since connectors/e-invoice) was not considered for XSLT 2.0/3.0.
- **XSLT 1.0 and XPath 1.0 through the JDK** (`TransformerFactory.newDefaultInstance()`, `XPathFactory.newDefaultInstance()`: the JDK's own implementation, never one that happens to be on the class path), as the issue asks.
- **XPath and JSON Pointer are included** (the backlog row `transform` lists them): together they are about 200 lines on the same plumbing (limits, input handling, expression sources) and answer the common "give me this one value" case without a JSONata expression. **JMESPath** (named in the issue's purpose sentence, not in its list of operations) is not implemented: JSONata covers its queries, and a second query language for JSON would be a second thing to secure and document.
- **One connector id with an `operation` parameter**, like the PDF and Spreadsheet connectors, plus a delegate with the same parameters, and a starter for Spring Boot. The plugin keeps the shape of the Spreadsheet connector (frozen configuration, per-engine lookup by the connector).
- **Expression sources.** The issue's "resource lookup mode (variable or deployment)" is the `expression-sources` property with three sources: `inline` (written in the model), `deployment` and `variable`. `variable` is opt-in and the other two are on by default; the reasoning is in [Behaviour worth knowing](#behaviour-worth-knowing). A resource is found in the deployment that holds the running process definition (a call activity looks in the deployment of the called process); there is no lookup in another deployment by name, because "latest version of resource X" would make a process change behaviour when someone deploys another model.
- **Results fail when nothing is selected**, unless `onNoResult=NULL` (fail loudly over a silent empty value, CLAUDE.md rule 1).
- **Runtime error messages of JSONata carry only the error code and position**, because the library's messages can quote data; a library exception that is not a JSONata error (for instance `$number('abc')` throws a `NumberFormatException` in jsonata-java 0.9.11 where JSONata JS reports `D3030`) fails the call with the class name only.
- **Bounds on bytes, not characters.** Input, output and expression limits count UTF-8 bytes, so one unit fits text, bytes and files.
- **No expression cache.** A call parses its expression and builds its processors every time: nothing is shared between calls, so there is no state to leak between process instances or to invalidate when a deployed resource changes. Parsing an expression is cheap next to evaluating it.
- **Number model.** JSON integers up to `long` are `Integer` or `Long`, other numbers `Double` (a `BigInteger` beyond `long` becomes a `Double`, as in JavaScript); a `BigDecimal` input becomes a `Double`, so JSONata arithmetic runs on doubles (`0.1 + 0.2` is `0.30000000000000004`, as in JSONata everywhere): round with `$round()` or compute amounts in the smallest currency unit.

### Known limitations and their mitigation

- **Time and memory of an evaluation are bounded only partly.** JSONata checks time, nesting depth and the size of every intermediate string or list (against `max-output-size`) in every evaluation step, so doubling a string stops at the output limit, and the library itself caps `$pad` and the range operator at 10 million. A single step is not interrupted, and **the JVM cannot bound the heap one evaluation uses**: many large intermediate values below the limits, a regular expression with catastrophic backtracking, a stylesheet or XPath expression that burns CPU without producing output (XSLT checks time at every write of output, XPath only before and after), or a deeply nested XPath predicate on a large document, can occupy a job thread and exhaust memory or CPU of the engine. `max-input-size`, `max-expression-size` do not bound such work. The mitigation is **who may supply expressions**: inline and deployment expressions are written by whoever can deploy, `variable` is off by default, and the job lock expiry hands a stuck job to another thread. A hard stop would need a watchdog thread, which cannot kill an evaluation on the JVM; this is why it is not offered.
- **No schema validation and no XSLT 2/3.** See [When to use](#when-to-use).
- The JSONata language is the one implemented by jsonata-java 0.9.11; differences from the JavaScript reference are that library's.
