# DMN from Excel

Converts Excel sheets into DMN 1.3 decision tables: an engine plugin turns `*.dmn.xlsx` resources into DMN when they are deployed, and the same converter runs standalone as a Java API and a command line tool.

Business users keep a decision table (inputs, outputs, hit policy, FEEL entries) in a spreadsheet; the engine deploys and evaluates it like a `.dmn` file, with versions, `DecisionService`, business rule tasks and Cockpit.

## When to use

- Rules are owned by people who work in Excel and change them often, and a deployment of the workbook should be enough to roll out a new version.
- You want to start from a spreadsheet and get a `.dmn` file to open in a modeler (standalone converter).

Not for: tables that need a DRD with several decisions, literal expressions, or decision services (the converter produces one decision table per workbook sheet; model those in a DMN editor). The result is only as good as the workbook: there is no editor-side validation of FEEL, a wrong entry fails when the decision is evaluated.

### How a sheet becomes a decision

The first sheet (or the one named by `sheet`) becomes one decision. Its id is the sheet name with every character outside letters, digits, `_`, `.` and `-` replaced by `_` (override with `decisionId`), its name is the sheet name. Empty rows are skipped.

Layouts (`layout` in the plugin or in the sidecar file):

| Layout | Header | Inputs and outputs |
|---|---|---|
| `simple` (default) | row 1 | every column but the last is an input, the header text is the input expression; the last column is the output, the header text is its name |
| `static` | row 1 | the columns named in `inputs` and `outputs` (letters, e.g. `A`), in sheet order; other columns are ignored |
| `advanced` | rows 1 to 5 | row 1 marks a column `Input` or `Output`, row 2 is the label, row 3 the expression language, row 4 the input expression or output name, row 5 the type reference; cell `A5` is the hit policy (`UNIQUE`, `FIRST`, `PRIORITY`, `ANY`, `COLLECT`, `COLLECT SUM`, `COLLECT MIN`, `COLLECT MAX`, `COLLECT COUNT`, `RULE ORDER`, `OUTPUT ORDER`); rules start in row 6; the first column right of the last input or output holds the rule annotation |

Cell values:

| Cell | Input entry (unary test) | Output entry (expression) |
|---|---|---|
| empty | `-` (matches anything) | no value |
| number | the number (`15`, `0.25`) | the number |
| true/false | `true` / `false` | `true` / `false` |
| date | `date and time("2026-03-01T08:30:00")` | the same |
| text starting with `>` or `<` | the text as FEEL (`>=1000`) | a string |
| text like `[1..5]`, `(1..5]`, `[date and time("...")..date and time("...")]` | the range as FEEL | a string |
| text `-` | `-` | the string `-` |
| text starting with `=` | the FEEL after `=` (`="EU","UK"`, `=not("x")`) | the FEEL expression after `=` (`=amount * 0.1`) |
| any other text | a string literal (`gold` becomes `"gold"`) | a string literal |
| formula | the cached result Excel stored with the file; a formula without a stored result fails the conversion (save the workbook in Excel, or enter the value) | the same |

A formula that evaluates to an error or has no stored result, a time-only cell (formatted `hh:mm`; enter a date and time or the text `=time("08:30:00")`), an unreadable workbook, a missing sheet, an unknown hit policy and similar problems fail the conversion with the sheet and cell in the message. An empty `A5` in the advanced layout means `UNIQUE` (the DMN default). Cells that would not take part in the table also fail the conversion instead of being dropped: in `simple`, a rule cell in a column without a header; in `advanced`, a row 1 cell in a column right of A that is not `Input` or `Output`, a rule cell outside the marked columns and the annotation column, and column A itself marked `Input` or `Output` (column A holds the hit policy and the rule numbers). The `static` layout ignores all other columns.

## Installation

Maven (embedded engine or Spring Boot):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.dmn-xlsx</groupId>
  <artifactId>dmn-xlsx-plugin</artifactId>
  <version>0.1.0</version>
</dependency>
```

**Plain engine**: register the plugin.

```java
XlsxDmnPlugin plugin = new XlsxDmnPlugin();           // resourceSuffix, historyTimeToLive, layout are optional
configuration.getProcessEnginePlugins().add(plugin);
```

or in `bpm-platform.xml` / `processEnginePlugins`: `<class-name>io.github.kthoms.operaton.plugin.dmnxlsx.XlsxDmnPlugin</class-name>`.

**Spring Boot**: use the starter, which registers the plugin and binds the properties below.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.dmn-xlsx</groupId>
  <artifactId>dmn-xlsx-plugin-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

The Operaton Spring Boot starter auto-deploys only the resource patterns it knows; add the workbooks:

```yaml
operaton.bpm.deployment-resource-pattern:
  - classpath*:**/*.bpmn
  - classpath*:**/*.dmn
  - classpath*:**/*.dmn.xlsx
  - classpath*:**/*.dmn.xlsx.yaml
```

**Shared engine / distribution**: put `dmn-xlsx-plugin.jar` and its dependencies (`poi-ooxml` and its transitive jars, `snakeyaml`) into the engine's `lib/` and add the plugin class to `bpm-platform.xml`.

The plugin brings Apache POI, which logs through the Log4j 2 API; without a Log4j binding (Spring Boot has one) POI prints a one-line status message at start.

## Usage

Deploy the workbook like any other resource: `discount.dmn.xlsx` is converted into `discount.dmn`, stored in the same deployment, and deployed as the decision with the sheet's id.

```java
repositoryService.createDeployment()
    .addInputStream("discount.dmn.xlsx", workbookStream)
    .deploy();

DmnDecisionResult result = decisionService.evaluateDecisionByKey("discount")   // sheet name
    .variables(Variables.putValue("tier", "gold").putValue("amount", 1500))
    .evaluate();
```

A business rule task uses it as usual:

```xml
<bpmn:businessRuleTask id="determineDiscount" name="Determine discount"
    operaton:decisionRef="discount" operaton:resultVariable="discount"
    operaton:mapDecisionResult="singleEntry"/>
```

Settings per workbook go into a YAML file next to it in the same deployment, named after the workbook with `.yaml` appended (`discount.dmn.xlsx.yaml`):

```yaml
layout: advanced          # simple | static | advanced
inputs: ['A', 'C']        # with outputs: layout static
outputs: ['D']
historyTimeToLive: P30D   # ISO-8601 duration, a number of days, or empty for none
sheet: Rules              # worksheet name, default the first one
decisionId: discount      # default: derived from the sheet name
```

Unknown keys, a bad layout or invalid column letters fail the deployment. A workbook that cannot be converted fails the whole deployment (nothing is deployed), the exception names the resource and the cell. On a restart the engine reads the stored `.dmn` from the database; the workbook is converted once, when the deployment is created. A `.dmn` resource of the same name in the same deployment fails the deployment, unless its content equals the conversion of the workbook: that is the case when an earlier deployment is redeployed (Cockpit "Redeploy", `POST /deployment/{id}/redeploy`, `addDeploymentResources(id)`), which copies the stored generated `.dmn` and is accepted as a new version. A `<workbook>.yaml` file without its workbook in the same deployment (for example with `deployChangedOnly`) fails the deployment.

The sidecar values `sheet`, `decisionId` and `layout` must be text; YAML turns `No` into a boolean and `2026-01-01` into a date, so quote such values (`sheet: 'No'`). An empty `historyTimeToLive:` means none.

Trust assumption: whoever can create deployments can make the engine parse a workbook, and an `.xlsx` is a compressed XML archive that expands to a much larger in-memory model inside the engine's JVM. The plugin therefore rejects a workbook larger than `maxWorkbookBytes` (default 10 MiB) before parsing it, with an error that names the resource and both sizes. POI's own zip-bomb guard stays at its defaults (it is JVM-wide and not changed by the plugin).

Standalone, without an engine (needs `operaton-dmn-model` on the classpath):

```java
DmnModelInstance dmn = new XlsxConverter(ConversionOptions.defaults().withLayout(Layout.ADVANCED))
    .convert(inputStream);
Dmn.writeModelToStream(outputStream, dmn);
```

or the command line (`mvn dependency:build-classpath` gives the classpath):

```bash
java -cp <classpath> io.github.kthoms.operaton.plugin.dmnxlsx.cli.XlsxToDmnCli \
  [--layout simple|advanced] [--inputs A,B --outputs C] [--sheet NAME] [--decision-id ID] \
  [--history-time-to-live P180D] discount.xlsx discount.dmn
```

## Configuration

Plugin properties (bean properties of `XlsxDmnPlugin`) and, with the starter, `operaton.extensions.plugin.dmn-xlsx.*`:

| Property | Default | Meaning |
|---|---|---|
| `enabled` (starter only) | `true` | Register the plugin. |
| `resource-suffix` / `resourceSuffix` | `.dmn.xlsx` | Resources whose name ends with this (ignoring case; must end with `.xlsx`) are converted. Use `.xlsx` to convert every workbook. |
| `history-time-to-live` / `historyTimeToLive` | `P180D` | History time to live written to the generated decisions; empty for none. |
| `layout` | `simple` | Default layout: `simple` or `advanced` (`static` is selected per workbook with `inputs`/`outputs`). |
| `max-workbook-bytes` / `maxWorkbookBytes` | `10485760` (10 MiB) | Largest workbook in bytes that is converted; a larger one fails the deployment. Must be positive. |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

### Internal API

Internal types used by the production code (`src/main`), per [internal-api.md](../../docs/conventions/internal-api.md).

| Type | Used for | Public alternative considered | Whitelisted |
|---|---|---|---|
| `org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin` | base class of `XlsxDmnPlugin` | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` | parameter of the `preInit` hook, where `XlsxDeployer` is added to `customPreDeployers` ahead of the engine's own deployers | no alternative, mandated by `CODE-6` | yes |
| `org.operaton.bpm.engine.impl.persistence.deploy.Deployer` | `XlsxDeployer` implements it: converts each workbook of a new deployment to DMN before the engine stores the deployment | none: the public `DeploymentHandler` only decides which resources are deployed and detects duplicate deployments, so it cannot add a converted resource | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.DeploymentEntity` | the deployment passed to `deploy`; its workbooks and sidecar settings are read from it | none: the deployer hook receives this entity; the public `Deployment` is not what the hook is given | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ResourceEntity` | the workbook resources (bytes), and the generated DMN resource that is added to the deployment | none found for an in-flight deployment: the public `Resource` interface exists, but the hook works on the entities; conversion in the client before the public `DeploymentBuilder` is the public route, and it moves the conversion out of the engine | no (grandfathered) |
| `org.operaton.bpm.engine.impl.context.Context` | `Context.getCommandContext().getResourceManager().insert(dmn)`, which stores the generated DMN resource in the running deployment command | none: no public API inserts a resource into a deployment that is being processed | no (grandfathered) |
| `org.operaton.bpm.engine.impl.persistence.entity.ResourceManager` | reached via `Context.getCommandContext().getResourceManager()` (no import, caught by eye, not the `CODE-13` grep): inserts the generated DMN resource into the running deployment | none: no public API inserts a resource into a deployment that is being processed | no (grandfathered) |

## Example

[`example/`](example/): an order pricing process whose discount table is an Excel workbook maintained by the sales team.

## Development

```bash
cd plugins/dmn-xlsx   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl dmn-xlsx-plugin -am verify -Doperaton.version=2.0.0   # another Operaton version
```

Design notes and decisions (best guesses):

- **Hook**: a `Deployer` in `ProcessEngineConfigurationImpl#customPreDeployers` (`ProcessEngineConfigurationImpl.java:2105-2121` in 2.1.6, `Deployer.deploy(DeploymentEntity)`). The deployment cache runs it ahead of the default deployers (`DeploymentCache.java:71`), it adds a generated `ResourceEntity` (flagged `generated`, which duplicate filtering ignores, `DeployCmd.java:245`) to the deployment, and the engine's DMN deployer picks the `.dmn` up. It acts only on new deployments (`DeployCmd.java:261` sets `isNew`); later cache reloads read the stored `.dmn`. Line numbers are from the 2.1.6 sources; the `Deployer` interface, `customPreDeployers` accessors and `ResourceEntity#setGenerated` exist unchanged in 2.0.0, 2.1.6 and 2.2.2 (checked with `javap` and by the test matrix).
- **Default suffix** `.dmn.xlsx` rather than every `.xlsx`: other workbooks in a deployment are left alone. The original project converted every `.xlsx`; set `resource-suffix: .xlsx` for that.
- **Port vs. reimplementation**: the original reads workbooks with docx4j; this converter uses Apache POI (`poi-ooxml` 5.5.1) and keeps the three detection strategies, the cell handlers and the sidecar file. Deviations from the original: string cells are escaped, `-` is a wildcard in inputs, `=` marks raw FEEL, date, boolean and formula cells are supported, `>`/`<`/ranges pass through only in input entries (as strings in outputs), empty output cells leave the output unset, the rule annotation in the advanced layout is the column right of the last input/output (the original took the last cell of the row, which in the simple layout was the output), the advanced layout reads `COLLECT <aggregator>` and `RULE ORDER`, the sidecar sets `historyTimeToLive` even without columns, and the decision id comes from the sheet name made safe as an id.
- **Not supported**: `.xls` workbooks, several sheets in one DMN, FEEL validation at conversion time, number formats other than the plain value (a cell shown as `15%` is `0.15`).
- **Sources**: ported from [camunda-community-hub/camunda-dmn-xlsx](https://github.com/camunda-community-hub/camunda-dmn-xlsx) (Apache-2.0); see [NOTICE](NOTICE).
