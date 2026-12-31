# Google Workspace connector

Reads and writes Google Sheets, manages Google Drive files and sends Gmail from BPMN service tasks, through the Connect SPI connector `google-workspace` or a `JavaDelegate`. It authenticates as a Google service account and talks to the Google REST APIs with the JDK HTTP client: the extension has no third-party runtime dependency.

## When to use

Use it when a process has to work with the documents a team already keeps in Google Workspace: append a row to a roster or request sheet, read a lookup range, store a generated document in a Drive folder, fetch an uploaded file, share a folder with a new colleague, send a notification mail.

Operations (the `operation` parameter):

| Operation | What it does | Google API |
|---|---|---|
| `sheets.read` | Reads a range; optionally treats row 1 as header and returns maps | `spreadsheets.values.get` |
| `sheets.append` | Appends rows after the table of a range | `spreadsheets.values.append` |
| `sheets.update` | Overwrites a range | `spreadsheets.values.update` |
| `drive.upload` | Uploads a file variable, bytes or text as a new file | `files.create` (multipart upload) |
| `drive.download` | Downloads a file, or exports a Google-native document | `files.get?alt=media`, `files.export` |
| `drive.list` | Lists the files of a folder | `files.list` |
| `drive.create-folder` | Creates a folder, or reuses one of that name | `files.create` |
| `drive.share` | Grants a user, group, domain or anyone a role on a file or folder | `permissions.create` |
| `gmail.send` | Sends a plain-text or HTML mail as the delegated user | `users.messages.send` |

Not for: reading mail, calendars, Docs/Slides content editing, spreadsheet structure changes (formatting, new tabs: the Sheets `batchUpdate` is not covered), watching for changes (push notifications), end-user OAuth consent flows (only service accounts). Microsoft 365 is a different extension.

## Installation

Plain engine:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.google-workspace</groupId>
  <artifactId>google-workspace-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

Register the Connect plugin and the Google Workspace plugin (`operaton-engine-plugin-connect` must be on the classpath):

```xml
<property name="processEnginePlugins">
  <list>
    <bean class="org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin"/>
    <bean class="io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspacePlugin">
      <property name="accounts">
        <map>
          <entry key="hr"><bean class="io.github.kthoms.operaton.connector.googleworkspace.GoogleAccountConfig">
            <property name="serviceAccountKeyPath" value="/etc/operaton/google-sa.json"/>
          </bean></entry>
        </map>
      </property>
    </bean>
  </list>
</property>
```

Spring Boot: add the starter instead; it registers the plugin and the delegate bean `googleWorkspaceDelegate` from the properties below.

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.google-workspace</groupId>
  <artifactId>google-workspace-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
```

Shared engine / distribution: put the jar into the engine's `lib/`. The plugin's `accounts` is a map of beans, which the `processEnginePlugins` property mechanism of `bpm-platform.xml` cannot set (it converts only int, long, float and boolean properties); register the plugin in a Spring-based engine configuration or from a small subclass that builds its accounts in code.

```java
public class EnvGoogleWorkspacePlugin extends GoogleWorkspacePlugin {
    public EnvGoogleWorkspacePlugin() {
        this(System::getenv);
    }

    EnvGoogleWorkspacePlugin(UnaryOperator<String> env) {
        GoogleAccountConfig config = new GoogleAccountConfig();
        config.setServiceAccountKeyJson(env.apply("GOOGLE_SERVICE_ACCOUNT_KEY"));
        config.setSubject(env.apply("GOOGLE_SUBJECT"));
        setAccounts(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvGoogleWorkspacePlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

### Google side

1. Create a service account in a Google Cloud project, create a JSON key and enable the Sheets, Drive and (for mail) Gmail APIs in the project.
2. Share the spreadsheets and Drive folders with the service account's e-mail address (the `client_email` of the key), like with a user. A service account has its own, initially empty Drive.
3. For `gmail.send`, or to act on behalf of a user, grant the service account domain-wide delegation in the Admin console with the scopes in use, and set `subject` (the user to impersonate). Add the scope `https://www.googleapis.com/auth/gmail.send` to `scopes`: it is not requested by default.

## Usage

Connector (one connector id, the operation is a parameter):

```xml
<bpmn:serviceTask id="appendRoster" name="Add employee to roster">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="operation">sheets.append</operaton:inputParameter>
        <operaton:inputParameter name="spreadsheetId">${rosterSheetId}</operaton:inputParameter>
        <operaton:inputParameter name="range">Roster!A1</operaton:inputParameter>
        <operaton:inputParameter name="values">
          <operaton:list><operaton:list>
            <operaton:value>${employeeName}</operaton:value>
            <operaton:value>${email}</operaton:value>
          </operaton:list></operaton:list>
        </operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrors">true</operaton:inputParameter>
        <operaton:outputParameter name="rosterRange">${updatedRange}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>google-workspace</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Delegate (same parameters from the task's input parameters or local variables; results become variables `<resultPrefix><Name>`, default prefix `google`):

```xml
<bpmn:serviceTask id="readLookup" operaton:delegateExpression="${googleWorkspaceDelegate}">
  <bpmn:extensionElements>
    <operaton:inputOutput>
      <operaton:inputParameter name="operation">sheets.read</operaton:inputParameter>
      <operaton:inputParameter name="spreadsheetId">${lookupSheetId}</operaton:inputParameter>
      <operaton:inputParameter name="range">Prices!A1:D100</operaton:inputParameter>
      <operaton:inputParameter name="header">true</operaton:inputParameter>
    </operaton:inputOutput>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

Plain class name works too (`operaton:class="io.github.kthoms.operaton.connector.googleworkspace.delegate.GoogleWorkspaceDelegate"`): the delegate then finds the accounts through the engine that runs it.

Differences: the connector is strict, a parameter the operation does not know fails the task. The delegate reads all local variables, so it ignores variables that are not parameters of the operation (and it never reads credentials from variables either).

### Parameters

Common: `operation` (required), `account` (name of the configured account; default account when absent), `bpmnErrors` (boolean, default `false`, see Errors).

Ids (`spreadsheetId`, `fileId`, `folderId`, `parentId`) accept letters, digits, `-` and `_` only.

| Operation | Parameters |
|---|---|
| `sheets.read` | `spreadsheetId`, `range` (A1 notation, for example `Sheet1!A1:D100`); `header` (default `false`; `true` treats row 1 as the header and returns `rows` as maps); `valueRenderOption` (`FORMATTED_VALUE`, `UNFORMATTED_VALUE`, `FORMULA`) |
| `sheets.append` | `spreadsheetId`, `range`, `values`; for maps: `columns` or `header`; `valueInputOption` (`RAW` default, `USER_ENTERED`; see the note below); `insertDataOption` (`INSERT_ROWS` default, `OVERWRITE`) |
| `sheets.update` | `spreadsheetId`, `range`, `values`, `columns`/`header`, `valueInputOption` |
| `drive.upload` | `name`, `content` (a file variable, `byte[]`, `ByteBuffer`, `InputStream` or text, UTF-8), `parentId` (folder; default the service account's own Drive root), `mimeType` (default `application/octet-stream` for bytes, files and streams, `text/plain` for text; a text default is sent with `charset=UTF-8` on the content part, the Drive file gets the bare type), `description` |
| `drive.download` | `fileId`; `exportMimeType` to export a Google Doc, Sheet or Slide (for example `application/pdf`) |
| `drive.list` | `folderId`; `query` (extra Drive search clause, ANDed; its parentheses must balance and its single-quoted strings must terminate and it must not contain a double quote, otherwise the call fails, so that it cannot reach beyond the folder), `orderBy`, `pageSize` (1-1000, default 100), `maxResults` (1-10000, default 1000) |
| `drive.create-folder` | `name`, `parentId`; `reuseExisting` (default `false`: return an existing non-trashed folder of that name in that parent instead of creating a second one) |
| `drive.share` | `fileId`; `type` (`user` default, `group`, `domain`, `anyone`), `role` (`reader` default, `commenter`, `writer`, `fileOrganizer`, `organizer`; `type=anyone` accepts only `reader` and `commenter` unless the account sets `allow-public-edit-share`), `emailAddress` (user, group), `domain` (domain), `sendNotification` (user, group; default `false`), `message` (with `sendNotification`). Ownership transfer is not supported |
| `gmail.send` | `to` (required), `cc`, `bcc` (list, JSON array text or comma-separated; plain addresses, no display names), `subject` (required), `body` (required), `html` (default `false`); at most 500 recipients per list and 5,000,000 characters of body |

`values` for `sheets.append` and `sheets.update` is a list of rows (each a list of cells), a list of maps, a single map, or a JSON text of one of those (a process variable holding JSON text works). Cells are text, numbers, booleans or dates (ISO-8601 text); `null` becomes an empty cell. For maps the column order comes from `columns` (list or comma-separated) or, with `header=true`, from row 1 of the sheet named in `range` (read before writing); a key that is not a column fails the call, a missing key is an empty cell. One call writes at most 500,000 cells; more fails the call.

**Formulas and `valueInputOption`:** the default is `RAW`: Sheets stores the text as given, so a process value such as `=HYPERLINK(...)` stays text, and numbers and booleans keep their type. `USER_ENTERED` is an explicit opt-in per task: Sheets then interprets what it is given as if typed, so dates are parsed and a text starting with `=` (also `+`, `-`, `@` in some locales) becomes a formula, for example `=IMPORTDATA(...)`, which can send other cells to a third party. Set `USER_ENTERED` only for values you build yourself, never for text from users or external systems.

### Results

All operations return `ok` (`true`), `operation` and `status` (the HTTP status of the last call). Every key below is always present; `null` when Google omitted it.

| Operation | Result keys |
|---|---|
| `sheets.read` | `range`, `rowCount` (data rows), `values` (list of lists), `valuesJson`, `rows` (list of maps, only with `header`), `rowsJson`. Sheets omits trailing empty cells: a missing cell is `null` in a map |
| `sheets.append` | `updatedRange`, `updatedRows`, `updatedColumns`, `updatedCells`, `tableRange` |
| `sheets.update` | `updatedRange`, `updatedRows`, `updatedColumns`, `updatedCells` |
| `drive.upload` | `fileId`, `name`, `mimeType`, `size`, `webViewLink` |
| `drive.download` | `fileId`, `name`, `mimeType`, `size`, `content` (`byte[]`), `file` (a file variable value with name and MIME type) |
| `drive.list` | `files` (list of maps: `id`, `name`, `mimeType`, `size`, `webViewLink`, `parents`, `modifiedTime`), `filesJson`, `fileCount`, `truncated` (more files existed than `maxResults`) |
| `drive.create-folder` | `folderId`, `name`, `webViewLink`, `created` |
| `drive.share` | `permissionId`, `type`, `role`, `emailAddress`, `domain` |
| `gmail.send` | `messageId`, `threadId` |

Process variables cannot hold lists and maps unless a serialization format such as Spin JSON is set up (Java serialization is disabled in the engine by default). Map the `...Json` strings (`valuesJson`, `rowsJson`, `filesJson`) to variables, or consume the lists inside the same output mapping. The delegate therefore stores scalars and the `...Json` strings only, plus `file` as the file variable `<prefix>File` (not additionally `content`). In the connector's output mapping a file value turns into plain bytes (the name and MIME type are lost): map `content`, `name` and `mimeType` separately, or use the delegate for a file variable.

Long texts: the engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`, which is `NVARCHAR2(2000)` on Oracle and 4000 characters wide on PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 (the engine's create scripts `org/operaton/bpm/engine/db/create/activiti.<database>.create.engine.sql` in `operaton-engine`). The delegate stores a text result longer than `string-variable-limit` (default 2000, safe on every database; on a database other than Oracle you may raise it up to 4000) (in practice `valuesJson`, `rowsJson` or `filesJson` of a large range or folder) as an object value in the JSON data format, which reads back as the same string in expressions and delegates (`${googleValuesJson}`); texts up to the limit stay string variables. That needs a JSON serializer in the engine, Spin JSON (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`; the Operaton Spring Boot starter registers the plugin when both are on the class path). Without one the task fails with "Cannot store the variable '...' of N characters ..." instead of storing the result. The connector's response parameters are plain values: an output mapping of a text longer than the column (`${valuesJson}`; 2000 characters on Oracle, 4000 elsewhere) fails with a database error when the variable is stored, the transaction rolls back and the job retries the call. For results that can grow past that, use the delegate, or narrow the call (a smaller `range`, a lower `maxResults`) and map the parts you need.

Writes without Spin: the delegate refuses a changing operation (`sheets.append`, `sheets.update`, `drive.upload`, `drive.create-folder`, `drive.share`, `gmail.send`) before the call when its result may hold a text over the limit and the engine has no JSON serializer, because a failure to store the result after Google applied the change would make the job retry repeat it (a second mail, a second row). That is the case for a `string-variable-limit` below 256 (the ids and links Google generates), for a `name`, `mimeType`, `emailAddress` or `domain` longer than the limit that the result echoes, for a `range` that names a sheet and counts at twice its length plus 34 (Google quotes the sheet title and appends cells; at the default limit that is a `range` of about 980 characters), and for a Sheets write whose `range` names no sheet (`A1:D5` instead of `Sheet1!A1:D5`): Google then answers with a sheet title of its own choosing, whose length is not known before the call. The refusal names the remedy: add Spin JSON, or, when the result is at most 4000 characters, raise `string-variable-limit` to that length (at most 4000; on Oracle the column is only 2000 wide). Short writes at the default limit need no Spin; reads are not refused.

### Errors

Every failure reaches the engine as an exception, so the task fails, retries with the engine's retry settings and then shows an incident. Messages name the call, the HTTP status and Google's machine-readable reason and status (for example `failed with HTTP 404 (NOT_FOUND)`); they never contain Google's error text or any parameter value (ranges, sheet names, cell values, file names, ids, addresses, account names, keys or tokens), because incident messages are stored in the engine database. What can appear: the operation id, parameter names, limits and counts, the method and path of the failed Google call (the path holds the spreadsheet, file or folder id of that call, never a range, a sheet name or a name) and the name of the configured account the call ran on. The `GoogleApiException` carries status, reason and Google status for code that catches it.

With `bpmnErrors=true` two documented answers become BPMN errors, modelled with a boundary error event:

| Error code | When |
|---|---|
| `GOOGLE_NOT_FOUND` | HTTP 404: the spreadsheet, file or folder does not exist, or is not shared with the service account |
| `GOOGLE_PERMISSION_DENIED` | HTTP 403 that is not a rate limit: the account may not do this |

It is opt-in because a BPMN error without a catching boundary event ends the execution silently. Everything else (400, 401, 5xx, transport and parameter errors) is always an exception, as is a download that Google refuses with `fileNotDownloadable` (a Google-native document needs `exportMimeType`: a modelling error).

### Retries

HTTP 429 and HTTP 403 with the reasons `rateLimitExceeded`, `userRateLimitExceeded` or `sharingRateLimitExceeded` (the request was refused) are retried for every operation. HTTP 500, 502, 503 and 504 are retried for the idempotent operations only (`sheets.read`, `sheets.update`, `drive.download`, `drive.list`): Google may have applied an append, upload, folder creation, share or send before it failed, so a retry could duplicate it. Set `retry-unsafe-operations: true` to retry those too and accept duplicates.

The wait is `retry-delay` doubled per retry, plus up to 25 % jitter, never more than `max-retry-wait`; a `Retry-After` header is honoured exactly, and a request to wait longer than `max-retry-wait` fails the call at once. After `max-retries` retries the last error is thrown; no retry starts when it could not finish inside `max-call-duration`. Note that the engine's own job retries repeat a failed service task: `drive.upload`, `sheets.append`, `drive.share` and `gmail.send` repeated by the engine duplicate their effect unless the process guards against it (`drive.create-folder` has `reuseExisting`).

## Configuration

Spring Boot properties under `operaton.extensions.connector.google-workspace.` (the setters of `GoogleAccountConfig` and `GoogleWorkspacePlugin` for a plain engine; Java names are camel case). The key and the TLS passwords are secrets: they are read from configuration only, never from process variables, never logged, and not part of `toString()`.

| Property | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Switches the starter off |
| `default-account` | | Account used when a call names none; optional with exactly one account |
| `string-variable-limit` | `2000` | Longest text result the delegate stores as a string variable, 1 to 4000; longer text is stored as a JSON object value (see "Long texts" under [Results](#results)). 2000 is the text column on Oracle; on the other databases you may raise it to 4000. A value outside 1 to 4000 stops the application at startup, since no supported database stores more. Plain engine: `GoogleWorkspacePlugin.setStringVariableLimit`, or the `GoogleWorkspaceRegistry` constructor when you pass a registry. Upgrading from 0.1.x: the default was 4000; set 4000 on a database other than Oracle to keep the old behaviour. |
| `accounts.<name>.service-account-key-path` | | Path of the service account JSON key; exactly one of path and json |
| `accounts.<name>.service-account-key-json` | | The key's JSON content (secret) |
| `accounts.<name>.subject` | | User to impersonate (domain-wide delegation); required (checked at startup) when `scopes` contains a Gmail scope |
| `accounts.<name>.scopes` | Sheets, Drive | OAuth scopes requested; add `https://www.googleapis.com/auth/gmail.send` for mail |
| `accounts.<name>.sheets-base-url` | `https://sheets.googleapis.com` | Sheets API endpoint |
| `accounts.<name>.drive-base-url` | `https://www.googleapis.com` | Drive API endpoint (uploads included) |
| `accounts.<name>.gmail-base-url` | `https://gmail.googleapis.com` | Gmail API endpoint |
| `accounts.<name>.token-uri` | key's `token_uri` | Overrides the OAuth token endpoint. The effective token URI (this or the key's) must be an absolute `https` URI, `http` only for `localhost`, `127.0.0.1` and `[::1]`; checked at startup |
| `accounts.<name>.allow-public-edit-share` | `false` | Allows `drive.share` with `type=anyone` and a role that can change the file |
| `accounts.<name>.connect-timeout` | `10s` | Connect timeout |
| `accounts.<name>.request-timeout` | `60s` | Timeout per request, covering the whole exchange: the response headers and the complete body (a stalled body fails the call when it expires) |
| `accounts.<name>.max-retries` | `4` | Retries of a retryable answer, 0 to 10 |
| `accounts.<name>.retry-delay` | `500ms` | First backoff, doubles per retry |
| `accounts.<name>.max-retry-wait` | `30s` | Longest single wait; longer `Retry-After` fails at once |
| `accounts.<name>.max-call-duration` | `30m` | The longest one connector call may take in all: the access token request, the API request and its repeat after a rejected token, with the waits between all attempts. No retry or request starts when it could not finish inside it (the wait plus one `request-timeout` must still fit). At least `request-timeout`, otherwise the engine refuses to start; at most `1h`. The default is above the worst case of the default retry settings (a token request and an API request of 7 minutes each, and both again after a 401), so it does not shorten a call that ran before this setting existed. |
| `accounts.<name>.retry-unsafe-operations` | `false` | Also retry 5xx for append, upload, create-folder, share, send |
| `accounts.<name>.max-upload-size` | `26214400` | Largest upload in bytes (25 MiB); larger content fails the call |
| `accounts.<name>.max-download-size` | `26214400` | Largest download in bytes; larger files fail the call |
| `accounts.<name>.trust-store`, `trust-store-password`, `trust-store-type` (`PKCS12`) | JVM trust store | Trust store for TLS, for example a corporate proxy's CA |
| `accounts.<name>.ca-certificate` | | PEM file with CA certificates, alternative to a trust store |
| `accounts.<name>.key-store`, `key-store-password`, `key-store-type` (`PKCS12`) | none | Client certificate for mutual TLS (rarely needed) |

Everything is validated at startup, including reading and parsing the keys and the TLS stores: an invalid configuration stops the engine. No network call is made before the first operation. The access token is cached per account and refreshed shortly before it expires or after an HTTP 401. Concurrent calls of one account share one token request; a call that waits for the token request of another call waits no longer than the rest of its own `max-call-duration` and then fails, so the job goes to the engine's retry cycle instead of running past its deadline.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.0 | 2.0.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.2 | 2.2.x (latest patch) |

## Example

[`example/`](example/): an employee onboarding process appends the new hire to a roster sheet, creates a Drive folder, uploads a generated welcome letter into it and shares the folder with the employee, tested end to end against WireMock standing in for Google.

## Development

```bash
cd connectors/google-workspace   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
```

Tests: unit tests of the key, the HTTP layer (token cache, retries, error mapping) and every operation against WireMock, with payloads from the official API references (the documentation URLs are in the test comments); engine tests with an embedded engine (H2) that run the connector and the delegate from BPMN, among them a class-level test that every text result over the string-variable limit (default 2000, raised 4000) is stored as a JSON object value (`LongTextEngineTest`); a TLS test with a private CA; a class-level test that feeds a marker through every message-building site (messages must carry no process data); the starter's auto-configuration test; and the example's end-to-end IT with PostgreSQL via Testcontainers.

Design decisions, guesses and known limitations: [docs/design-decisions.md](docs/design-decisions.md). The n8n Google nodes were an idea source only. One file is ported: `internal/LongText.java` (texts over the string-variable limit stored as JSON object values), copied from the AI LLM connector, which ported it from CIB seven `connect/ai-agent` (`AgentResponseImpl`, Apache-2.0); see [NOTICE](NOTICE).
