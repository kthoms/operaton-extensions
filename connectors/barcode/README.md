# Barcode and QR Code

Generate QR codes and 1D/2D barcodes as PNG or SVG images and decode barcodes from scanned images in service tasks, with GS1 element strings (GS1-128, GS1 DataMatrix, GS1 QR Code) parsed into their application identifiers.

## When to use

- A process **prints a label, a ticket or a document with a barcode**: a pallet label with the SSCC, a QR code with a tracking or payment link, an EAN-13 for a product, a PDF417 on a boarding pass. The image becomes a file variable for the printer, a mail or a document template.
- A process **reads a barcode from a photo or a scan** it received as a file variable: the shipping label of an incoming pallet, the QR code on a returned form, the EAN on a product photo. The decoded text, and for a GS1 barcode its elements (`00` SSCC, `01` GTIN, `10` batch, `17` expiry date, `400` order number, ...), become process variables that a gateway can route on.

**Transactions and retries:** neither operation writes to an external system; both are computations on data the process passes in, and their only effect is the process variables the engine writes in its own transaction. A rollback leaves nothing behind, and a retried job (at-least-once) produces the same image or the same decoded text again, so both operations are idempotent and safe to retry (see Idempotency and Failures under [Behaviour worth knowing](#behaviour-worth-knowing)).

Formats: `QR_CODE`, `DATA_MATRIX`, `PDF_417`, `AZTEC` (2D) and `CODE_128`, `CODE_39`, `EAN_13`, `EAN_8`, `UPC_A` (linear). Every one of them is encoded and decoded again in the tests. Images are encoded as PNG (1 bit black and white) or SVG, and decoded from PNG, JPEG, GIF, BMP, TIFF and WBMP.

Not for:

- **Barcodes inside a PDF.** Render the page as an image first; the connector refuses PDF and SVG input.
- **Several barcodes in one image.** The decoder returns the first one it finds. Crop the image or restrict `formats`.
- **Restrict `formats` for linear codes.** With all formats allowed ZXing returns the first format whose pattern fits, which for a linear barcode can be a different format: a test image of a Code 128 label (`T8-3`) was read as EAN-8 `45310171`. A process that knows what it scans names the `formats`.
- **Formats beyond the nine above** (ITF, Codabar, UPC-E, MaxiCode, GS1 DataBar): ZXing reads some of them, but this connector neither generates nor tests them, so it refuses them.
- **Printing.** The connector makes the image; sending it to a printer is the job of the process (a mail, a print service).
- **Validating GS1 data beyond its syntax**: the check digit of an SSCC or GTIN and the dates are not checked (see [GS1](#gs1)).

### Behaviour worth knowing

| Topic | Behaviour |
|---|---|
| Failures | Every failure is an exception: the task fails, the job is retried and finally creates an incident (inside an `asyncBefore`/`asyncAfter` job) or the engine call fails and rolls back. No BPMN error. Wrong parameters, content the format cannot hold, an image too small for the symbol, an input that is no image or a malformed one, a limit that is exceeded and an operation that takes too long each fail the call, with a message that names the parameter or limit at fault. **Error and incident messages never contain the content to encode, the decoded text or image bytes** (they are stored in the database and shown in Cockpit): ZXing's own messages quote the content, so they are replaced, and the stored stack trace keeps the library exception's class name and stack frames, not its message. |
| Not found | An image in which no barcode of the requested formats is found is **not** an error: `found` is `false` and every other output is `null`, so a gateway routes on it (the photo was blurred, the label is missing). A broken image (not an image, malformed, over a limit) is an error. A GS1 symbol whose content is no valid GS1 element string is **found** with `gs1` = `false` and `gs1Error` = `GS1_INVALID`, see [Decode](#decode). |
| Idempotency | Both operations write nothing outside the process: the same input gives the same output, so a retried task is safe. |
| Size | An encoding computes the smallest symbol for the content and scales it by a whole factor into the requested `width` × `height`, centred on white, so every module has the same number of pixels (scanners read that best). An image too small for the symbol with its margin fails with the size it needs; it is never enlarged silently. A linear barcode fills the whole height. |
| Limits | The generated image is bounded by `max-image-width` × `max-image-height`, the content by 10 000 characters; an image to decode by `max-image-size` (bytes) and `max-image-pixels` (width × height as the image's header declares them, **checked before any pixel is decoded**, so a small file that declares a huge image, a decompression bomb, is refused at the cost of reading its header). Every operation runs on a pooled daemon thread under `operation-timeout` (waiting for a slot included), at most `max-concurrent-operations` at once. See [Configuration](#configuration). |
| Security | No file, URL or external program is touched; images are read with the JDK's `javax.imageio` from memory (no image cache files). SVG is generated, never parsed. The content is never logged. |
| Text | 2D formats encode text beyond ISO-8859-1 as UTF-8 with an ECI (a reader that ignores ECIs shows such text wrongly; ISO-8859-1 text needs none). `CODE_128` takes ASCII only and `CODE_39` its plain alphabet only (`0-9`, `A-Z` upper case, space and `- . $ / + %`; anything else, lower case included, is refused with a message that names the position, so that what is encoded is exactly what a reader returns; use `CODE_128` for other characters); `EAN_13`, `EAN_8` and `UPC_A` take their digits with or without the check digit, which is verified when given. |

## Installation

Maven (embedded engine):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.barcode</groupId>
  <artifactId>barcode-connector</artifactId>
  <version>VERSION</version>
</dependency>
```

The connector needs Operaton Connect (`operaton-engine-plugin-connect`) on the engine's class path. For the GS1 element map and decoded texts longer than `string-variable-limit` it needs Spin JSON (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`); without it those values fail with a message that says so, everything else works.

**Plain engine**: register the plugin (the order against the connect plugin does not matter: the plugin wires the connectors once the engine is built), in code or as a bean in `operaton.cfg.xml`:

```java
BarcodePlugin barcode = new BarcodePlugin();
barcode.setMaxImagePixels(20_000_000);
processEngineConfiguration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
processEngineConfiguration.getProcessEnginePlugins().add(barcode);
```

```xml
<bean class="io.github.kthoms.operaton.connector.barcode.BarcodePlugin">
  <property name="maxImagePixels" value="20000000"/>
</bean>
```

The plugin registers the connectors `barcode-encode` and `barcode-decode` and the delegate beans `barcodeEncode` and `barcodeDecode` (for engines that resolve beans from the configuration's bean map). The connectors live in Operaton Connect's JVM-wide registry, so they use the settings of the plugin that started last: use one plugin per JVM. Call `close()` on the plugin after the engine is closed to stop its worker threads (they are daemon threads and end 30 seconds after their last operation in any case). Once the plugin is closed, the connectors **refuse every call** (`The barcode plugin that configured the connector ... was closed`) until a plugin is started again: they never fall back to the default limits, which may be looser than the ones you configured. Without any plugin the connectors run with the default limits.

**Shared engine / distribution**: put `barcode-connector` and `core-3.6.0.jar` (`com.google.zxing:core`) into the server's `lib/` folder next to Operaton Connect, and add the plugin to `bpm-platform.xml`:

```xml
<plugin>
  <class>io.github.kthoms.operaton.connector.barcode.BarcodePlugin</class>
  <properties>
    <property name="maxImagePixels">20000000</property>
  </properties>
</plugin>
```

**Spring Boot**: the starter registers the `BarcodePlugin` from the properties under [Configuration](#configuration), and the beans `barcodeEncode`, `barcodeDecode` and `BarcodeService`; set `operaton.extensions.connector.barcode.enabled=false` to switch it off.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.barcode</groupId>
  <artifactId>barcode-connector-spring-boot-starter</artifactId>
  <version>VERSION</version>
</dependency>
```

## Usage

Two connectors and two delegates with the same parameters:

| Operation | Connector id | Delegate | Does |
|---|---|---|---|
| Encode | `barcode-encode` | `${barcodeEncode}` | content → PNG or SVG image |
| Decode | `barcode-decode` | `${barcodeDecode}` | image → text (and GS1 elements) |

The **connectors** take their parameters from the `operaton:inputParameter`s of the connector and return outputs that `operaton:outputParameter`s map. Because the output mapping of a connector unwraps typed values, a connector stores a file variable (the image), a JSON object value (the GS1 elements) or a long text through a parameter that names the variable: `imageVariable`, `gs1ElementsVariable`, `textVariable`. The **delegates** read the same parameters from the **local variables of the activity**, that is its input parameters, and only the ones the service task declares in its `operaton:inputOutput` when it has one: a process variable that is named like a parameter (`image`, `content`, `format`) but is not mapped in is **not** picked up. A task inside a subprocess, a parallel branch or a multi-instance body therefore maps its inputs in (`<operaton:inputParameter name="image">${execution.getVariableTyped('scan')}</operaton:inputParameter>`); a service task without any `inputOutput` element reads the parameter-named local variables of its execution, which on a task that is no scope of its own are the variables of the enclosing scope. An input parameter named like a credential (`password`, `passwd`, `secret`, `token`, `accessToken`, `bearerToken`, `apiKey`, `api_key`, `authorization`, `username`, `credentials`, compared case-insensitively) fails the task; on a service task without an `inputOutput` element the check looks at **every** local variable of its execution (a process variable `username` in the enclosing scope fails the task too), so declare the inputs with an `inputOutput` element where the process has such variables. Only the variable names are read for the check, never their values. The delegates write every output as a local variable named `barcode` plus the output name (`barcodeImage`, `barcodeText`, ...), the image as a file variable and a long text and the GS1 map as JSON object values. A connector call with a parameter the operation does not know fails with the list of known ones. A delegate reads only the declared parameters of its operation and ignores every other variable (the credential-name check above is the one exception), so a misspelled input parameter of a delegate task is not reported: it is simply not used.

What a process author can reach: nothing outside the engine. Both operations compute on the data the process passes in; no parameter names a host, a file or a URL, and no credentials exist.

### Encode

```xml
<serviceTask id="printLabel" name="Print pallet label">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="format">DATA_MATRIX</operaton:inputParameter>
        <operaton:inputParameter name="gs1">true</operaton:inputParameter>
        <operaton:inputParameter name="content">(00)${sscc}(91)${storageBin}</operaton:inputParameter>
        <operaton:inputParameter name="width">300</operaton:inputParameter>
        <operaton:inputParameter name="height">300</operaton:inputParameter>
        <operaton:inputParameter name="fileName">pallet-${sscc}.png</operaton:inputParameter>
        <operaton:inputParameter name="imageVariable">palletLabel</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>barcode-encode</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Type | Default | Meaning |
|---|---|---|---|
| `format` | string | required | `QR_CODE` (also `QR`), `DATA_MATRIX`, `PDF_417`, `AZTEC`, `CODE_128`, `CODE_39`, `EAN_13`, `EAN_8`, `UPC_A`; case and underscores do not matter. |
| `content` | string | required | The text, at most 10 000 characters (the symbol may hold fewer: a QR code at most 7089 digits or 2953 bytes, a `CODE_128` what fits into `width`). With `gs1=true` a GS1 element string (see [GS1](#gs1)). |
| `imageFormat` | string | `default-image-format` (`PNG`) | `PNG` or `SVG`. |
| `width` | integer | `default-width` (300) | Image width in pixels, 1 to `max-image-width`. |
| `height` | integer | `default-height` (300) | Image height in pixels, 1 to `max-image-height`. |
| `margin` | integer | 4 (QR code), 1 (DataMatrix, Aztec), 2 (PDF417), 10 (linear formats) | Quiet zone in modules around the symbol, 0 to 100. |
| `errorCorrection` | string or integer | `M` (QR code); ZXing's default (PDF417, Aztec) | `QR_CODE`: `L`, `M`, `Q`, `H`. `PDF_417`: 0 to 8. `AZTEC`: 5 to 95 (percent). Refused for other formats. |
| `gs1` | boolean | `false` | `true`: the content is a GS1 element string and the symbol carries the FNC1 that marks it as GS1. `CODE_128` (GS1-128), `DATA_MATRIX` and `QR_CODE` only. |
| `fileName` | string | `barcode.png` / `barcode.svg` | File name of the image. |
| `imageVariable` | string | none | Name of a process variable the image is stored in as a file variable (with `fileName` and the media type). |

The delegate `${barcodeEncode}` takes exactly these parameters too; it has no parameters of its own.

Outputs: `image` (the bytes), `mediaType` (`image/png`, `image/svg+xml`), `fileName`, `format`, `imageFormat`, `width`, `height`.

The PNG is a 1-bit black-and-white image of exactly `width` × `height` pixels. The SVG has the same size (`width`, `height` and `viewBox` in pixels), a white background and one `path` of black rectangles that cover the same pixels as the PNG; it scales without loss.

### Decode

```xml
<serviceTask id="readLabel" name="Read shipping label">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="image">${shippingLabel}</operaton:inputParameter>
        <operaton:inputParameter name="formats">CODE_128, DATA_MATRIX, QR_CODE</operaton:inputParameter>
        <operaton:inputParameter name="gs1ElementsVariable">labelElements</operaton:inputParameter>
        <operaton:outputParameter name="labelFound">${found}</operaton:outputParameter>
        <operaton:outputParameter name="sscc">${found and gs1 ? gs1Elements['00'] : null}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>barcode-decode</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

| Parameter | Type | Default | Meaning |
|---|---|---|---|
| `image` | file variable, byte array or input stream | required | The image (a stream is read up to `max-image-size`). PNG, JPEG, GIF, BMP, TIFF, WBMP. |
| `formats` | string (comma-separated) or list of strings | all nine formats | The formats to look for. Fewer formats are faster and avoid false reads. |
| `tryHarder` | boolean | `true` | Spend more time on rotated, small or noisy barcodes (photos, scans). `false` for clean images generated by a program. |
| `code39Extended` | boolean | `false` | Read a `CODE_39` symbol as Extended Code 39. By default the text is exactly the characters of the symbol. With `true`, the pairs `+A`-`+Z` (lower case), `%A`-`%E`, `$A`-`$Z` and `/A`-`/O` (control and punctuation characters) are interpreted, so a symbol that holds the plain text `A+B` is returned as `Ab`; a symbol that is no valid extended Code 39 is returned as it is. Only for symbols that a printer wrote in extended mode. |
| `textVariable` | string | none | Name of a process variable for the decoded text, a JSON object value when it is longer than `string-variable-limit`. |
| `gs1ElementsVariable` | string | none | Name of a process variable for the GS1 element map, a JSON object value; set to `null` when no GS1 barcode was found. |

The delegate `${barcodeDecode}` takes exactly these parameters too; it has no parameters of its own.

Outputs: `found` (boolean); and when found `text` (the decoded text; for GS1 the element string with the GS character `\u001D` as separator), `format`, `gs1` (`true` when the symbol is marked as GS1 and its element string parsed; `false` with `gs1Error` = `GS1_INVALID` when it is marked but cannot be parsed), `gs1Text` (human-readable, `(00)340123451234567895(400)PO-1`) and `gs1Elements` (a map from AI to data, in the order of the symbol) and `gs1Error` (`GS1_INVALID` when the symbol declares GS1 element strings that cannot be parsed, see below; `null` otherwise). Outputs that do not apply are `null`.

The `barcode-decode` connector **refuses a decoded text longer than `string-variable-limit`** unless the call names a `textVariable` (the output mapping would store a string variable that the database cannot hold, and fail late). For a GS1 barcode it likewise refuses a human-readable `gs1Text` longer than the limit unless the call names a `gs1ElementsVariable` to receive the GS1 data (`textVariable` receives the encoded `text`, not `gs1Text`, and the encoded text is two characters per element shorter than `gs1Text`, so a symbol whose `text` fits can still have a `gs1Text` that does not); do not map such a long `text` or `gs1Text` output to a process variable. `gs1Text` is for display: a `(` inside the data of a decoded GS1 symbol makes it ambiguous, take the data from `gs1Elements`. The `${barcodeDecode}` delegate stores such text as a JSON object value by itself.

A barcode of a GS1 symbology (GS1-128, GS1 DataMatrix, GS1 QR Code) whose element string cannot be parsed strictly (an unknown or unassigned AI, an AI that occurs twice, a character outside 0x21 to 0x7E, or data with the wrong fixed length) does **not fail the call**: the symbol was read, and failing would repeat on every retry of the job and end in an incident for a label that will never parse. The result has `found` = `true`, `gs1` = `false`, `gs1Error` = `GS1_INVALID`, `text` as the symbol holds it, and `gs1Text` and `gs1Elements` are `null`; a gateway routes on `gs1Error` (reject the label, or a user task to key it in). The text of a decoded symbol is always parsed in its encoded form (the GS character `\u001D` as separator), never as the human-readable `(AI)data` form, even when it starts with `(`; no message and no `gs1Error` ever contains content of the barcode. A `%` in the data of a GS1 QR Code is written so that a reader returns it unchanged (the connector doubles it where the QR standard reads a single `%` as the separator). A `(` or `)` inside the data of a human-readable GS1 string you encode is not supported (it is the AI delimiter); use the encoded form with the GS character. A decode that exceeds `operation-timeout` fails, but its worker thread keeps its slot until it ends: an operator that decodes uploads from untrusted users should limit the job retries (`failedJobRetryTimeCycle`, for example `R1/PT1M`), so a hostile image cannot occupy the slots through repeated retries.

Two ZXing behaviours: a `CODE_39` symbol is read in plain mode by default (the text is exactly the symbol's characters; `code39Extended` opts into the extended interpretation, see above). A UPC-A is an EAN-13 with a leading 0: when the call asks for every format (the default) a symbol whose first digit is 0 is reported as `UPC_A` without that digit; ask for `EAN_13` without `UPC_A` in `formats` to get the 13 digits as `EAN_13`.

### GS1

A GS1 element string is given in one of two forms:

- **human-readable** with each AI in parentheses: `(00)340123451234567895(17)270101(10)AB-123`;
- **encoded** as in the symbol: `0034012345123456789517270101` + `10AB-123`, with the GS character (`\u001D`) after an element of variable length that is not the last.

The AI determines its data: the connector knows the length of every AI (2, 3 or 4 digits, from its first two digits as the GS1 General Specifications assign them) and the fixed data length of the predefined AIs (`00` 18 digits, `01`/`02` 14, `11`–`17` 6, `20` 2, `31xx`–`36xx` 6, `41x` 13). A wrong or unassigned AI, a wrong fixed length, an empty value, a character outside printable ASCII or a repeated AI fails an **encoding** with the reason; on a **decoding** it is reported as `gs1Error` instead (see [Decode](#decode)). Data that contains `(` has to be given in the encoded form. Check digits (SSCC, GTIN, GLN) and dates are **not** validated: the GS1 syntax is checked, the meaning is left to the process.

Decoding marks a barcode as GS1 from its symbology identifier (`]C1`, `]d2`, `]d5`, `]Q3`, `]Q4`), not from its text: a plain Code 128 that happens to contain `0109501101530003` stays plain text with `gs1=false`.

### Java

The `BarcodeService` (a Spring bean with the starter, `plugin.getService()` otherwise) offers the same operations to Java code:

```java
BarcodeService.EncodedImage label = barcodeService.encode(new BarcodeService.EncodeRequest(
        BarcodeType.QR_CODE, "https://example.org/track/4711", ImageFormat.SVG, 300, 300, null, "Q", false));
BarcodeService.Decoded read = barcodeService.decode(photoBytes, List.of(BarcodeType.CODE_128), true);
```

## Configuration

Spring Boot properties under `operaton.extensions.connector.barcode`; the plugin has a setter of the same meaning for each (`setDefaultImageFormat`, `setDefaultWidth`, `setDefaultHeight`, `setMaxImageWidth`, `setMaxImageHeight`, `setMaxImageBytes`, `setMaxImagePixels`, `setOperationTimeoutMillis`, `setMaxConcurrentOperations`, `setStringVariableLimit`). The plugin validates its configuration when the engine starts (a value outside its range stops the start, naming the setting) and is frozen from then on: a setter called after that throws an `IllegalStateException`.

| Property | Type | Default | Meaning |
|---|---|---|---|
| `enabled` | boolean | `true` | Whether the starter configures the connector. |
| `default-image-format` | `PNG`/`SVG` | `PNG` | Image format of an encoding that names none. |
| `default-width` | integer | `300` | Width in pixels of an encoding that names none; 1 to `max-image-width`. |
| `default-height` | integer | `300` | Height in pixels of an encoding that names none; 1 to `max-image-height`. |
| `max-image-width` | integer | `4096` | Widest image an encoding generates, 1 to 10 000 pixels. |
| `max-image-height` | integer | `4096` | Highest image an encoding generates, 1 to 10 000 pixels. |
| `max-image-size` | data size | `10MB` | Largest image accepted for decoding; at most 2147483638 bytes (`Integer.MAX_VALUE` minus 9; plugin: `maxImageBytes`). |
| `max-image-pixels` | long | `16777216` | Most pixels (width × height, as the image's header declares them) of an image accepted for decoding; 4096 × 4096 by default, 1 to 100 million. Checked before any pixel is decoded. It is also the **memory budget** of a decoding: the decoded image may take at most 4 bytes per pixel of this limit, and the reader's decoded type is known before decoding (8-bit RGBA takes 4 bytes, 16-bit RGBA 8, a colour JPEG 3, grey 1), so an image with wider pixels counts as more pixels than it has (a 16-bit RGBA image is refused above half the limit) and is refused with the bytes it needs. The luminance copy takes one byte per pixel on top, so a running decoding holds at most about 5 bytes per pixel of the limit: about 80 MB at the default, per running operation. |
| `operation-timeout` | duration | `10s` | The longest an encoding or decoding may take, waiting for a slot included; longer fails the call. Minimum 1 ms (plugin: `operationTimeoutMillis`). Keep it below the lock duration of the job. |
| `max-concurrent-operations` | integer | `4` | Largest number of operations that run at the same time in this engine; a call waits for a slot up to `operation-timeout`. 1 to 1000 (each running operation holds a thread and its image in memory); anything else stops the start. |
| `string-variable-limit` | integer | `2000` | Longest decoded text the delegate (and `textVariable`) stores as a string variable; longer text becomes a JSON object value (needs Spin JSON), and the connector refuses it without a `textVariable`. 1 to 4000: 2000 is the width on Oracle, 4000 on the other databases, where you may raise it. |

The plugin also has `setRegisterDelegateBeans(boolean)` (default `true`): set it to `false` where expressions resolve beans from a container (the starter does).

No credentials, endpoints or secrets are involved, so the connector has no credential settings (the delegates only refuse input parameters that are named like a credential, see above).

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

The tests run against ZXing 3.6 (`zxing.version` of the extension's POM; the manifest declares its major and minor). The starter is built against the Spring Boot version of the parent POM. The connector uses the public connector SPI and these engine-internal APIs (`org.operaton.bpm.engine.impl`), which the tests exercise on every verified minor:

- `Context.getProcessEngineConfiguration()`, in the delegates and the decode operation, to reach the engine configuration for the JSON serializer check;
- `ProcessEngineConfigurationImpl.getVariableSerializers()`, to check for a JSON serializer before a long text or the GS1 map is stored;
- `Context.getBpmnExecutionContext()` and `BpmnExecutionContext.getExecution()` (`BarcodeConnector.currentExecution`), to find the activity a connector runs in when it stores a variable (`imageVariable`, `textVariable`, `gs1ElementsVariable`);
- `ProcessEngineConfigurationImpl.getBeans()` and `setBeans(...)`, in the plugin, to register the delegate beans `barcodeEncode` and `barcodeDecode` for `${...}` expressions; when the engine's bean map is a Spring `SpringBeanFactoryProxyMap` (detected by its simple class name, not by type) the plugin only logs a warning and the beans are declared in the Spring context (the starter does).

## Example

[`example/`](example/): a goods receipt in a warehouse. The photo of a supplier's shipping label is decoded; the SSCC and the purchase order number of its GS1-128 go into the process, a label without a readable GS1 barcode goes to a clerk who types the SSCC, and the warehouse's own GS1 DataMatrix pallet label is generated for the put-away.

## Development

```bash
cd connectors/barcode   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                         # needs Docker for the example
./mvnw -B -pl barcode-connector -am verify -Doperaton.version=2.1.6
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. The artifact's tests need no container: they generate every image themselves (barcodes, a scanned JPEG page with a label on it, a transparent PNG, GIF/BMP/TIFF copies, a 20000 × 20000 PNG of a few kilobytes as a decompression bomb) and decode it again, on an embedded engine (H2) and with the service directly. No binary fixture is committed. The example's integration test runs the process against PostgreSQL (Testcontainers).

Design decisions and best guesses:

- **Fresh implementation on ZXing core 3.6** (Apache-2.0, no dependencies). The only ported code is `internal/LongText.java` (CIB seven, Apache-2.0, via the Tika, PDF and AI connectors of this repository, see `NOTICE`): text over the `string-variable-limit` becomes a JSON object value.
- **ZXing core only, not `zxing-javase`.** `javase` would render PNGs and read images, but it brings `jcommander` and `jai-imageio-core`, whose licence has a nuclear-facility clause. The connector renders PNG (1 bit, `javax.imageio`) and SVG itself and converts images to grey values with the BT.601 weights (alpha composited on white).
- **Whole-factor scaling, and a too-small image fails.** ZXing's writers stretch modules to fill an image, which gives modules of unequal width that scanners misread; the connector scales the minimal symbol by the largest whole factor and fails, naming the size needed, when even factor 1 does not fit. Enlarging silently would print a label of another size than the process asked for.
- **Two connector ids and two delegates**, one per operation (`barcode-encode`, `barcode-decode`), because the two have no parameter in common.
- **Not found is a result, not an error** (`found=false`): a blurred photo is a normal input of a goods receipt, and a gateway is the natural way to route it. An input that is not an image or is malformed is an error.
- **GS1 by symbology identifier.** Only a symbol that carries the GS1 FNC1 is parsed as GS1; the element map keeps the order of the symbol. The AI table covers the lengths of every AI the GS1 General Specifications assign by first two digits and the predefined fixed lengths; an AI prefix they do not assign fails. Check digits and dates are not validated (best guess: syntax belongs to the connector, meaning to the process).
- **Error correction default `M` for QR codes** (ZXing's default `L` recovers only 7 %; printed labels get dirty). PDF417 and Aztec keep ZXing's defaults.
- **PDF417 text beyond the Basic Multilingual Plane** (emoji) is encoded with ZXing's automatic ECI selection, which it needs for such characters; other PDF417 text uses UTF-8 with one ECI like the other 2D formats.
- **`tryHarder` default `true`**: the main input of decoding is photos and scans; programs that decode their own clean output may switch it off.
- **Content limit 10 000 characters**, above what any of the formats holds (a QR code holds at most 7089 digits), so the format's own limit fails first with a clear message; the limit stops a huge text from reaching the encoder.
- **One plugin per JVM.** The connectors are shared by every engine in the JVM: a second plugin with other limits replaces the limits of the first (a WARN names both), and the limits of the plugin that started last apply to all engines. The delegates keep the limits of their own engine. Closing the engine whose plugin started last takes the connectors back, so they refuse calls (with a message that says so) until a plugin is started again, even for an engine that is still running; the delegates of that engine are not affected.
- **Limits and the operation bound** follow the Tika and PDF connectors (#492, #496): one slot per running operation, the slot wait counted in the timeout, a slot returned exactly once on every path, a WARN when an operation is abandoned, `StackOverflowError` and `OutOfMemoryError` reported as failures of the call, any other `Error` rethrown. ZXing cannot be interrupted; an encoding or decoding that ignores the timeout keeps its slot until it ends, so at most `max-concurrent-operations` threads can be stuck.
- **JDK image codecs only.** Images are read and written with the JDK's own ImageIO codecs: a reader that another library on the class path registered with ImageIO is neither asked whether it accepts an image nor created, even for a supported format. The JDK's BMP reader (compression `BI_JPEG`, `BI_PNG`) and TIFF reader (JPEG compression) would hand an embedded image to whichever JPEG or PNG reader ImageIO lists first, outside the pixel limit, so such a BMP or TIFF is refused.
- **A timed-out decoding is aborted.** When a call gives up, the image reader is told to abort (`ImageReader.abort()`; a reader does not react to an interrupt) and the luminance loop checks the flag, so a hostile image stops holding its slot at the next check instead of running to the end. The slot is returned when the operation really ends.
- **Pixel limit from the header.** The image reader's declared width and height are checked against `max-image-pixels` before `read()`; a format whose header lies about its size is bounded by the JDK's decoder and the heap. The PNG of the tests declares 400 million pixels in under 200 KB and is refused.
- Known limitations: one barcode per image (the first found), the nine formats above, no PDF input, no check-digit or date validation of GS1 data, and a 2D symbol with text beyond ISO-8859-1 needs a reader that honours ECIs.

Untested, stated so that nobody relies on them: the Oracle limit of 2000 characters (the tests run on H2, whose column is 4000 wide, and exercise the same code with a limit of 2000); photos from real cameras (the tests use generated JPEG pages with print-like noise); WBMP input; the shared-engine installation; Operaton versions other than the three of the compatibility matrix.
