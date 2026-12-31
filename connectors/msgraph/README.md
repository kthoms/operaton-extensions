# Microsoft Graph connector

Sends Outlook mail, transfers SharePoint and OneDrive files, posts Teams messages and creates Planner and To Do tasks through Microsoft Graph from BPMN processes.

## When to use

Use it when a process has to work with Microsoft 365: mail the customer a PDF from a shared mailbox, file a signed contract in a SharePoint library, fetch a template from OneDrive, tell a Teams channel that a step is done, open a Planner or To Do task for a person. It authenticates as an Entra ID app registration (client secret or certificate) and calls the Graph REST API directly.

Not for everything in Graph: there are no reads of mail, calendar, users or groups, no change notifications and no delta queries. Not for large files: uploads and downloads go through memory and, for downloads, the engine database (defaults 10 MiB), and there is no upload session. Mail attachments are limited to 3 MiB each by default (`max-attachment-bytes`); larger ones would need an upload session on a draft message, which is not implemented. If you only need to post to Teams and can use a Workflows webhook, a plain webhook connector is simpler than registering an app.

**Two operations cannot run as the application.** Graph offers no application permission for sending a channel message (`Teamwork.Migrate.All` exists for migrations only) and none for To Do tasks ([chatMessage: send](https://learn.microsoft.com/en-us/graph/api/chatmessage-post?view=graph-rest-1.0), [create todoTask](https://learn.microsoft.com/en-us/graph/api/todotasklist-post-tasks?view=graph-rest-1.0)). `msgraph-teams-post-message` and `msgraph-todo-create-task` therefore need an account that signs in as a user: give the account a `refresh-token` of a service user (see Configuration). Mail, files and Planner work with application permissions.

## Installation

The connectors are registered through the Operaton Connect SPI (`META-INF/services/org.operaton.connect.spi.ConnectorProvider`). The host needs the Connect plugin (`operaton-engine-plugin-connect`, which brings `operaton-connect-core`); it is `provided` here, so add it yourself if your application does not have it. The artifact has no other runtime dependencies: tokens and Graph calls use the JDK HTTP client.

**Spring Boot**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.msgraph</groupId>
  <artifactId>msgraph-connector-spring-boot-starter</artifactId>
  <version>0.2.0</version>
</dependency>
<dependency>
  <groupId>org.operaton.bpm</groupId>
  <artifactId>operaton-engine-plugin-connect</artifactId>
</dependency>
```

Configure at least one account (see Configuration); the application refuses to start without one.

**Plain engine**:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.msgraph</groupId>
  <artifactId>msgraph-connector</artifactId>
  <version>0.2.0</version>
</dependency>
```

```java
GraphAccountConfig m365 = new GraphAccountConfig();
m365.setTenantId("contoso.onmicrosoft.com");
m365.setClientId(System.getenv("GRAPH_CLIENT_ID"));
m365.setClientSecret(System.getenv("GRAPH_CLIENT_SECRET"));
m365.setDefaultUser("contracts@contoso.com");
GraphConnectorPlugin graph = new GraphConnectorPlugin();
graph.setAccounts(Map.of("m365", m365));
configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
configuration.getProcessEnginePlugins().add(graph);
```

**Shared engine / distribution**: put `msgraph-connector-0.2.0.jar` into the engine's `lib/`. The plugin's `accounts` are objects, which the engine's `bpm-platform.xml` property mapping (text, int, long, float, boolean only) cannot set, so a shared engine needs a small subclass of `GraphConnectorPlugin` that builds its accounts in the constructor from environment variables, registered in `bpm-platform.xml` by its class name.

```java
public class EnvGraphConnectorPlugin extends GraphConnectorPlugin {
    public EnvGraphConnectorPlugin() {
        this(System::getenv);
    }

    EnvGraphConnectorPlugin(UnaryOperator<String> env) {
        GraphAccountConfig config = new GraphAccountConfig();
        config.setTenantId(env.apply("MSGRAPH_TENANT_ID"));
        config.setClientId(env.apply("MSGRAPH_CLIENT_ID"));
        config.setClientSecret(env.apply("MSGRAPH_CLIENT_SECRET"));
        setAccounts(Map.of("default", config));
    }
}
```

```xml
<plugin>
  <class>com.example.EnvGraphConnectorPlugin</class>
</plugin>
```

Registered like this, with no `<properties>`, the plugin serves the connectors of every deployment of the engine (the test `SharedEnginePluginTest` registers exactly this class).

**Azure side**: register an app in Entra ID, add a client secret (or upload a certificate), and grant admin consent for the application permissions you use: `Mail.Send`, `Files.ReadWrite.All` (or `Sites.ReadWrite.All`; `Files.Read.All` suffices for download and list), `Tasks.ReadWrite.All` (Planner). Limit mail to chosen mailboxes with an [application access policy](https://learn.microsoft.com/en-us/graph/auth-limit-mailbox-access), and prefer `Sites.Selected` (granted per site) over `Files.ReadWrite.All` / `Sites.ReadWrite.All`: with application permissions the `user`, `driveId` and `siteId` parameters, which come from process data, can address any mailbox or drive the app is allowed to reach. For the delegated account add the delegated permissions `ChannelMessage.Send` and `Tasks.ReadWrite` plus `offline_access`.

## Usage

All operations take the optional parameters `account` (name of a configured account; the default account when absent) and `bpmnErrorOn` (see Errors). Parameters marked \* are required.

| Connector id | Parameters | Response parameters |
|---|---|---|
| `msgraph-mail-send` | `to`\*, `subject`\*, `body`\*, `cc`, `bcc`, `replyTo` (each a list or a text separated by `,` or `;`), `user` (mailbox, default: the account's `default-user`), `contentType` (`text` default, `html`), `importance` (`low`, `normal`, `high`), `saveToSentItems` (default `true`), `attachment` (+ `attachmentName`, `attachmentContentType`), `attachments` (list, see below) | `user`, `accepted`, `recipientCount`, `attachmentCount`, `requestId` |
| `msgraph-drive-upload` | `path`\*, `content`\*, `contentType`, `conflictBehavior` (`replace` default, `rename`, `fail`), drive location (below) | `itemId`, `name`, `size`, `webUrl`, `eTag`, `driveId` |
| `msgraph-drive-download` | `path` or `itemId`\*, `maxSize` (bytes), drive location | `download`, `contentType`, `itemId`, `name`, `size`, `webUrl`, `eTag`, `driveId` |
| `msgraph-drive-list` | `path` or `itemId` (default: the drive root), `maxItems` (1-5000, default 200), drive location | `items`, `itemsJson`, `count`, `truncated` |
| `msgraph-teams-post-message` | `teamId`\*, `channelId`\*, `content`\*, `contentType` (`text` default, `html`), `subject`, `importance` (`normal`, `high`, `urgent`), `replyToId` (post a reply to that message) | `messageId`, `webUrl`, `createdDateTime` |
| `msgraph-planner-create-task` | `planId`\*, `title`\*, `bucketId`, `assignees` (user ids, list or text), `dueDateTime`, `startDateTime` (ISO-8601 with offset, for example `2026-12-31T17:00:00Z`) | `taskId`, `planId`, `bucketId`, `title`, `etag` |
| `msgraph-todo-create-task` | `listId`\*, `title`\*, `user` (default: `default-user`), `body` (+ `contentType`), `importance` (`low`, `normal`, `high`), `dueDateTime` (date `2026-12-31` or local date-time `2026-12-31T17:00:00`, no offset) with `timeZone` (default `UTC`) | `taskId`, `title`, `status`, `importance` |

The requests follow the Graph REST reference: [sendMail](https://learn.microsoft.com/en-us/graph/api/user-sendmail?view=graph-rest-1.0), [upload](https://learn.microsoft.com/en-us/graph/api/driveitem-put-content?view=graph-rest-1.0), [download](https://learn.microsoft.com/en-us/graph/api/driveitem-get-content?view=graph-rest-1.0), [list children](https://learn.microsoft.com/en-us/graph/api/driveitem-list-children?view=graph-rest-1.0), [channel message](https://learn.microsoft.com/en-us/graph/api/chatmessage-post?view=graph-rest-1.0), [Planner task](https://learn.microsoft.com/en-us/graph/api/planner-post-tasks?view=graph-rest-1.0), [To Do task](https://learn.microsoft.com/en-us/graph/api/todotasklist-post-tasks?view=graph-rest-1.0).

**Drive location.** Upload, download and list work in one drive, chosen by the first of `driveId` (a drive), `siteId` (the default document library of a SharePoint site), `user` (a user's OneDrive), else the account's `default-drive-id`, `default-site-id`, `default-user` in that order. Without any of them the call fails and says what to set. `path` is relative to the drive root (`Contracts/2026/signed.pdf`); empty segments are dropped, `.` and `..` are refused, every segment is percent-encoded. An upload path ending in `/` names a folder and takes the file name from a file variable. Upload is a single `PUT`: Graph replaces the content of an existing file (`conflictBehavior=replace`), renames the new one, or answers 409 (`fail`).

```xml
<bpmn:serviceTask id="file" name="File signed contract">
  <bpmn:extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="path">Contracts/${contractId}/${contractName}</operaton:inputParameter>
        <operaton:inputParameter name="content">${contract}</operaton:inputParameter>
        <operaton:inputParameter name="contentType">application/pdf</operaton:inputParameter>
        <operaton:inputParameter name="conflictBehavior">fail</operaton:inputParameter>
        <operaton:inputParameter name="bpmnErrorOn">CONFLICT</operaton:inputParameter>
        <operaton:outputParameter name="filedUrl">${webUrl}</operaton:outputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>msgraph-drive-upload</operaton:connectorId>
    </operaton:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

A file variable reaches a connector as a stream, so its file name and content type are not passed: set `contentType` (upload) and `attachmentName` explicitly, or use a delegate.

**Attachments.** `attachments` is a list of entries, each a map with `name` (required unless the content is a file variable), `contentType` and `content` (`byte[]`, text, stream or file variable):

```xml
<operaton:inputParameter name="attachments">
  <operaton:list>
    <operaton:map>
      <operaton:entry key="name">contract.pdf</operaton:entry>
      <operaton:entry key="contentType">application/pdf</operaton:entry>
      <operaton:entry key="content">${contractBytes}</operaton:entry>
    </operaton:map>
  </operaton:list>
</operaton:inputParameter>
```

At most 100 attachments and 500 recipients (to, cc, bcc together) per call; each attachment up to `max-attachment-bytes`.

**Download into a file variable.** A connector output mapping cannot store a typed value directly, so `msgraph-drive-download` returns a `download` object; pick the form you need:

```xml
<operaton:outputParameter name="contract">${download.fileValue}</operaton:outputParameter>  <!-- file variable: name and MIME type from SharePoint -->
<operaton:outputParameter name="body">${download.text}</operaton:outputParameter>          <!-- UTF-8 string -->
<operaton:outputParameter name="raw">${download.bytes}</operaton:outputParameter>          <!-- byte[] -->
```

Download first reads the item (`$select=id,name,size,webUrl,eTag,file,parentReference`), refuses a folder and a size above the limit before fetching, where the limit is the account's `max-download-bytes` and a call's `maxSize` can only **lower** it (a larger `maxSize` has no effect), then follows Graph's `302` to the pre-authenticated download URL **without** the access token, and fails if the body is larger than the limit.

**Lists.** Lists and maps are not storable as variables unless Java serialization is enabled, so `msgraph-drive-list` also returns `itemsJson` as JSON text (use Spin, `${S(itemsJson)}`, to iterate); `items` is available to expressions. Each entry has `id`, `name`, `size`, `folder` (boolean), `mimeType`, `webUrl`, `lastModified`, `eTag`. Paging follows `@odata.nextLink` until `maxItems`; `truncated` is `true` when `maxItems` entries were collected and Graph announced a further page (`@odata.nextLink`); that page is **not** fetched, so it can turn out to be empty. `false` means Graph announced no further page.

**Long texts.** The engine stores a string variable in the column `ACT_RU_VARIABLE.TEXT_`, which is `NVARCHAR2(2000)` on Oracle and 4000 characters wide on PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 (the engine's create scripts `org/operaton/bpm/engine/db/create/activiti.<database>.create.engine.sql` in `operaton-engine`). A delegate stores a text result longer than `string-variable-limit` (default 2000, safe on every database; on a database other than Oracle you may raise it up to 4000) (in practice `itemsJson` of a folder with a few dozen entries) as an object value in the JSON data format, which reads back as the same string in expressions and delegates (`${msgraphItemsJson}`); texts up to the limit stay string variables. That needs a JSON serializer in the engine, Spin JSON (`operaton-engine-plugin-spin` and `operaton-spin-dataformat-json-jackson`; the Operaton Spring Boot starter registers the plugin when both are on the class path). Without one the task fails with "Cannot store the variable '...' of N characters ..." instead of storing the result. A delegate that **writes** (mail-send, drive-upload, teams-post-message, planner and todo create-task) must not fail after Graph applied the write, because the job retry would repeat it (a second mail, a second task). It therefore checks before the call whether its result may exceed `string-variable-limit`: it assumes 1024 characters for the ids, URLs and eTags that Graph generates, plus the longest value it echoes from your parameters (the `user` of mail-send, or the account's default user when none is given; the `path` of drive-upload counted percent-encoded because `webUrl` holds it, with the content's file name added when the path is a folder ending in `/`; the `title`, `planId` and `bucketId` of planner, the `title` of to-do). Over the limit and without Spin JSON the call is refused with "Refused the Microsoft Graph action '...' before the call" and no request, not even the token request, is made; that is the case for a limit below 1024 or a very long path or title. The refusal names the remedy: add Spin JSON, or raise `string-variable-limit` to at least the length it names (at most 4000). Drive download and list only read and are not refused. The connectors' response parameters are plain values: an output mapping of a text longer than the column (`${itemsJson}`; 2000 characters on Oracle, 4000 elsewhere) fails with a database error when the variable is stored, the transaction rolls back and the job retries the call. For `msgraph-drive-list` on folders that can hold more than a few dozen entries, use `DriveListDelegate`, or lower `maxItems` and map `count` or what you need from `items` in the same output mapping.

**Delegates.** `MailSendDelegate`, `DriveUploadDelegate`, `DriveDownloadDelegate`, `DriveListDelegate`, `TeamsPostMessageDelegate`, `PlannerCreateTaskDelegate` and `TodoCreateTaskDelegate` (package `io.github.kthoms.operaton.connector.msgraph.delegate`) take the same parameters from the service task's input parameters and write the responses as process variables `<resultPrefix><Name>` (default prefix `msgraph`: `msgraphItemId`, `msgraphWebUrl`, ...; only text, number and boolean results). Extra parameters: `resultPrefix`; `contentVariable` (upload: name of the variable to upload; a file variable keeps its file name and content type); `attachmentVariables` (mail: names of file variables to attach, separated by `,` or `;`); `targetVariable` (download: file variable that receives the file, default `<resultPrefix>Content`). Use `operaton:class="io.github.kthoms.operaton.connector.msgraph.delegate.DriveUploadDelegate"` or, with the starter, `operaton:delegateExpression="${driveUploadDelegate}"` (`mailSendDelegate`, `driveDownloadDelegate`, ...). A delegate reads **all variables local to the execution** as parameters and ignores the ones it does not know, so declare the parameters as input parameters (`operaton:inputOutput`); without it every variable of the scope is a candidate parameter (the same convention as the s3, sftp and chat delegates). **Warning:** a process variable that happens to carry one of the names below is picked up silently, for example a business variable `bcc`, `account`, `user`, `driveId` or `path` on a task without input parameters redirects mail, files or the credentials used. Always declare the input parameters of a delegate task, and avoid these names for business variables when the scope is the whole process. The names each delegate reads (all also read `account`, `bpmnErrorOn` and `resultPrefix`):

| Delegate | Local variable names read |
|---|---|
| `MailSendDelegate` | `user`, `to`, `cc`, `bcc`, `replyTo`, `subject`, `body`, `contentType`, `importance`, `attachment`, `attachmentName`, `attachmentContentType`, `attachments`, `attachmentVariables`, `saveToSentItems` |
| `DriveUploadDelegate` | `content`, `contentVariable`, `path`, `contentType`, `conflictBehavior`, `driveId`, `siteId`, `user` |
| `DriveDownloadDelegate` | `path`, `itemId`, `maxSize`, `targetVariable`, `driveId`, `siteId`, `user` |
| `DriveListDelegate` | `path`, `itemId`, `maxItems`, `driveId`, `siteId`, `user` |
| `TeamsPostMessageDelegate` | `teamId`, `channelId`, `replyToId`, `content`, `contentType`, `subject`, `importance` |
| `PlannerCreateTaskDelegate` | `planId`, `bucketId`, `title`, `startDateTime`, `dueDateTime`, `assignees` |
| `TodoCreateTaskDelegate` | `user`, `listId`, `title`, `body`, `contentType`, `importance`, `dueDateTime`, `timeZone` |

### Errors, retries and idempotency

- **Incidents by default.** A failed call is an exception that reaches the engine (job retries and incident, or the caller of a synchronous start): `GraphApiException` for an answer from Graph (with `getHttpStatus()`, `getGraphCode()`, `getRequestId()`), `GraphException` for configuration, parameters, token, transport. Nothing becomes an empty result: a create or upload answer without a body or without an `id`, and a download or listing answer without a body, is a `GraphException` naming the operation.
- **BPMN errors are opt-in.** `bpmnErrorOn` (a list or a text such as `NOT_FOUND,CONFLICT`) selects failures that are thrown as a BPMN error instead; catch them with an error boundary event:

  | `bpmnErrorOn` | HTTP | BPMN error code |
  |---|---|---|
  | `BAD_REQUEST` | 400 | `MSGRAPH_BAD_REQUEST` |
  | `FORBIDDEN` | 403 | `MSGRAPH_FORBIDDEN` |
  | `NOT_FOUND` | 404 | `MSGRAPH_NOT_FOUND` |
  | `CONFLICT` | 409 | `MSGRAPH_CONFLICT` |

  The error message is `<METHOD> <resource> failed with HTTP <status> <graph error code> (request-id <id>)`; use `operaton:errorMessageVariable` on the boundary event to read it. A status not in the table (401, 429, 5xx) never becomes a BPMN error. An unlisted failure stays an incident, so an unhandled business case is never silently dropped.
- **Error messages carry no data.** Incident messages are stored in the engine database and shown in Cockpit. (This covers the messages of the connector's exceptions. The engine also stores the stack trace of a failed job, which includes the causes of an exception, for example the JDK's own exception for a network failure; their messages are not controlled by the connector.) The messages name the operation, parameter, account, HTTP status, Graph's error code and the request-id, and never Graph's free-text error message, the token endpoint's description, paths, file names, addresses or parameter values; a Graph code or id that is not a short identifier (`[A-Za-z0-9_.-]`, at most 64 characters) is omitted. Look the request-id up in Microsoft's logs for the details.
- **Throttling and transient failures.** HTTP 429 is retried for every operation: Graph documents it as a throttled request that failed. 502, 503, 504 and I/O failures are retried only for requests that can be repeated safely: reads, the token request and uploads with `conflictBehavior=replace` (the default). They are **not** retried for `POST` operations (mail, Teams message, Planner and To Do task) nor for uploads with `fail` or `rename`, because nothing documents that such a request was not executed: a repeat would send a second mail, answer 409 for a file that was stored, or create a second file. The wait is Graph's `Retry-After` (seconds or HTTP date; invalid values are ignored), else `retry-delay` doubled per retry; a wait above `max-retry-wait`, or `max-retries` exhausted, ends the retries with the last answer as the failure. A `401` renews the token once and repeats the call.
- **At least once.** Operations that create something (mail, Teams message, Planner and To Do task) are not idempotent: a job that fails after Graph accepted the request and is retried by the engine creates a second mail or task. Uploads with `conflictBehavior=replace` are idempotent; with `rename` a retry by the engine creates a second file and with `fail` it answers 409 for a file that was stored.
- **Never logged.** Tokens, client secrets, refresh tokens, assertions and keystore passwords are not part of any log line, exception message or `toString()`.

## Configuration

Accounts are configured by name; a call selects one with `account`. Properties of the starter are under `operaton.extensions.connector.msgraph.` and map one to one onto `GraphConnectorPlugin` / `GraphAccountConfig` setters. Configuration is validated at startup (application and engine refuse to start); no network access happens before the first call.

| Property | Default | Meaning |
|---|---|---|
| `enabled` (starter) | `true` | Switches the auto-configuration off |
| `default-account` | the only account | Account used when a call names none |
| `string-variable-limit` | `2000` | Longest text result a delegate stores as a string variable, 1 to 4000; longer text is stored as a JSON object value (see **Long texts** under [Usage](#usage)). 2000 is the text column on Oracle; on the other databases you may raise it to 4000. A value outside 1 to 4000 stops the application at startup, since no supported database stores more. Plain engine: `GraphConnectorPlugin.setStringVariableLimit`, or the `GraphAccountRegistry` constructor when you pass a registry. Upgrading from 0.1.x: the default was 4000; set 4000 on a database other than Oracle to keep the old behaviour. |
| `accounts.<name>.tenant-id` | required | Entra tenant id or verified domain |
| `accounts.<name>.client-id` | required | Application (client) id of the app registration |
| `accounts.<name>.client-secret` | none | Client secret (client credentials grant) |
| `accounts.<name>.certificate-keystore` | none | Path of a PKCS12 keystore with the RSA key and the certificate registered for the app; the token request then carries a signed JWT assertion (RS256, 10 minutes) instead of a secret. Not together with `client-secret` |
| `accounts.<name>.certificate-keystore-password` | none | Keystore and key password (required with a keystore) |
| `accounts.<name>.certificate-keystore-type` | `PKCS12` | Keystore type |
| `accounts.<name>.certificate-alias` | the only key entry | Key entry to use |
| `accounts.<name>.refresh-token` | none | Refresh token of a signed-in user: the account then uses the refresh token grant and calls run **as that user** (delegated); needed for Teams and To Do. Combined with the client secret or certificate of a confidential app, or alone for a public client. Entra ID rotates the refresh token on use; the rotated one goes to the `RefreshTokenStore` (default: memory only, see *Refresh token lifetime* below) |
| `accounts.<name>.authority` | `https://login.microsoftonline.com` | Entra ID authority; sovereign clouds use their own. Must be https; http is accepted only for `localhost`, `127.0.0.1` and `[::1]` (local stubs) |
| `accounts.<name>.base-url` | `https://graph.microsoft.com/v1.0` | Graph endpoint including the version; https only, like `authority` |
| `accounts.<name>.scope` | `https://graph.microsoft.com/.default` | Scope requested from Entra ID |
| `accounts.<name>.default-user` | none | User id or principal name for mail, OneDrive and To Do calls without `user` |
| `accounts.<name>.default-drive-id` | none | Drive for calls without a drive location |
| `accounts.<name>.default-site-id` | none | SharePoint site (its default library) for calls without a drive location |
| `accounts.<name>.connect-timeout` | `PT10S` | HTTP connect timeout |
| `accounts.<name>.request-timeout` | `PT30S` | Timeout of one HTTP request, covering the whole exchange: the response headers and the complete body (a stalled body fails the attempt when it expires) |
| `accounts.<name>.max-retries` | `2` | Retries of throttled and transient failures (0-10) |
| `accounts.<name>.retry-delay` | `PT1S` | First retry wait when the service names none; doubles |
| `accounts.<name>.max-retry-wait` | `PT20S` | A longer wait (for example a larger `Retry-After`) fails instead of waiting |
| `accounts.<name>.max-call-duration` | `PT4M` | The longest one connector call may take in all: waiting for the access token, the token request, the Graph request, its repeat after a rejected token and the download of a redirect, with the waits between all attempts. No retry or request starts when it could not finish inside it (the wait plus one `request-timeout` must still fit). At least `request-timeout`, otherwise the engine refuses to start; at most `PT1H`. The default is above the worst case of the default retry settings (230 s), so it does not shorten a call that ran before this setting existed. |
| `accounts.<name>.max-download-bytes` | `10485760` | Largest accepted download; a call's `maxSize` can only lower it. At most 2147483638 |
| `accounts.<name>.max-upload-bytes` | `10485760` | Largest accepted upload. At most 2147483638 |
| `accounts.<name>.max-attachment-bytes` | `3145728` | Largest accepted mail attachment. At most 2147483638 |
| `accounts.<name>.trust-store` | JVM default | Path of a keystore with the CA certificates to trust for the token endpoint and Graph (TLS-inspecting proxy, private cloud) |
| `accounts.<name>.trust-store-password` | none | Trust store password |
| `accounts.<name>.trust-store-type` | `PKCS12` | Trust store type |

Durations are ISO-8601 (`PT10S`). All size limits must be between 1 and 2147483638 bytes (`Integer.MAX_VALUE - 9`, the largest array the connector can hold; a larger value stops the startup), `max-retries` 0 to 10, durations positive; a text parameter is limited to 1 MiB characters, a `path` to 1024 characters. Tokens are cached per account and renewed five minutes before they expire; concurrent jobs share one token request (a job waits at most `request-timeout` for another job's token request, then fails; the token request itself is retried at most once, for at most 10 seconds). A token valid for 10 minutes or less is renewed at half its lifetime instead of five minutes before the end. Use environment variables or a secret store for `client-secret`, `refresh-token` and passwords, never a committed file.

### Refresh token lifetime and rotation

A delegated account (`refresh-token`, needed for Teams and To Do) depends on an Entra refresh token that has a bounded life: by default it expires after 90 days of inactivity and is renewed on every use ([Entra refresh token lifetime](https://learn.microsoft.com/en-us/entra/identity-platform/refresh-tokens)); it is also revoked by a password reset or an administrator. When Entra ID answers `invalid_grant`, every call of the account fails with a `GraphException` that names the account, says the refresh token was rejected and asks the operator to obtain a new one (the message never contains a token).

Entra ID rotates the token on use. The connector saves each rotated token through a `RefreshTokenStore` (`load(account)` / `save(account, token)`) and reads the stored one when it first needs a token. The default `InMemoryRefreshTokenStore` forgets on restart, so after a restart the configured `refresh-token` is used again, which stays valid as long as it has not itself expired. To persist the rotation (and share it between cluster nodes), provide your own store:

- Spring Boot starter: define a `RefreshTokenStore` bean; it replaces the default.
- Plain engine configuration: `plugin.setRefreshTokenStore(store)` before the engine starts.

The store entry carries a SHA-256 fingerprint of the configured `refresh-token` the chain started from (never the token). When you **change** the configured `refresh-token` (for example to another service user), its fingerprint no longer matches, the configured token wins and overwrites the store entry; the log (INFO, no token text) says whether the stored or the configured token was used. A stored token that Entra rejects is replaced once by the configured `refresh-token` (with a WARN), so renewing the configured token also recovers an account whose stored token died. `invalid_grant` also covers Conditional Access or MFA policies that require an interactive sign-in: a service user for this account must be exempt. A store that fails on `save` fails the call that rotated the token. Protect the stored token like a password.

### Call duration and the job lock time

One call can take: the wait for another job's token request (`request-timeout`, and never longer than what is left of the call's own `max-call-duration`: a job that cannot get the token in time fails and goes to the engine's retry cycle), the token request (two attempts of `request-timeout`, at most 10 s of waiting) and the Graph request with `max-retries` retries, each waiting up to `max-retry-wait`. Worst case = min(`max-call-duration`, `request-timeout` + (2 × `request-timeout` + 10 s) + ((`max-retries` + 1) × `request-timeout` + `max-retries` × `max-retry-wait`)). With the defaults (30 s, 2 retries, 20 s, 4 minutes) that is 30 + 70 + 130 = 230 s, below the job executor's default lock time of 5 minutes. Raising the values (for example 60 s, 3 retries, 60 s and a `max-call-duration` of 11 minutes gives 610 s) can exceed it: a job that holds its lock for longer can be picked up again by **another node** while the first one is still waiting for Graph, which sends a second mail or creates a second task. At startup the plugin logs a WARN per account whose worst case exceeds the engine's `lockTimeInMillis` (when the job executor is configured); lower `request-timeout`, `max-retries`, `max-retry-wait` or `max-call-duration`, or raise `lockTimeInMillis`. Typical calls take far less; the figure is the worst case. A `Retry-After` above `max-retry-wait` still fails the call immediately, loudly.

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified |
|---|---|
| 2.2 | yes |
| 2.1 | yes |
| 2.0 | yes |

## Example

[`example/`](example/): a contract approval process. Legal approves a signed contract, the process files the PDF in a SharePoint library (a name conflict leaves through a BPMN error to a "Resolve filing conflict" task) and announces it in a Teams channel; a rejection mails the author. `compose.yaml` starts PostgreSQL and a WireMock stub of the token endpoint and Graph, so the example runs without a Microsoft 365 tenant; environment variables point it at a real one. `./mvnw verify` runs the process end to end with Testcontainers (PostgreSQL) and WireMock.

## Development

```bash
cd connectors/msgraph   # the extension's root, with its own Maven Wrapper
./mvnw -B verify                                      # whole extension incl. the example (Docker needed)
./mvnw -B -pl msgraph-connector -am verify -Doperaton.version=2.1.6   # another Operaton version
```

On Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`. Tests: unit tests, engine tests with `ProcessEngineExtension` (H2), a class-level engine test that every delegate text result over the string-variable limit (default 2000, raised 4000) is stored as a JSON object value (`LongTextEngineTest`, with and without Spin JSON) and the whole client against WireMock servers that stand in for the token endpoint and Graph (a TLS server for the trust store). Request and response payloads in the tests are the examples of the Graph REST reference and the Entra ID protocol pages, cited in the test comments. There is no test against the real service: that needs a tenant and real credentials.

Design notes and best-guess decisions:

- Fresh implementation; one file is ported: `internal/LongText.java` (texts over the string-variable limit stored as JSON object values), copied from the AI LLM connector, which ported it from CIB seven `connect/ai-agent` (`AgentResponseImpl`, Apache-2.0); see [NOTICE](NOTICE). The Microsoft Graph SDK for Java (MIT) and Azure Identity / MSAL (MIT) are not used: together they pull in dozens of jars (Kiota, OkHttp, Jackson and more) for the seven requests made here, and every extra dependency is a version conflict in somebody else's engine. The token endpoint and the REST calls are plain HTTP over the JDK `HttpClient`, JSON is read and written by a small reader inside the connector (copied from the sibling `chat` connector of this repository). The price: no MSAL features such as managed identity, interactive or device-code flows, workload identity federation or a persistent token cache.
- Client credentials grant with a secret or a signed assertion, plus the refresh token grant for the two operations that Graph does not offer to applications. Writing the assertion needs only the JDK (`SHA256withRSA`); the keystore must hold an RSA key.
- The Connect SPI instantiates connectors through `ServiceLoader` without configuration, so a connector finds its accounts through the engine that runs the command (`Context.getProcessEngineConfiguration()`, then the registered `GraphConnectorPlugin`, also inside Spring Boot's composite plugin). There is no static state; two engines in one JVM have independent accounts and tokens.
- BPMN errors are opt-in per task (`bpmnErrorOn`), because an unhandled BPMN error would end the execution silently; the default is the incident.
- `msgraph-todo-create-task`, `msgraph-planner-create-task` and `msgraph-drive-list` are additions to the requested operations (To Do and Planner were listed as optional).
- Simple upload only (one `PUT`, in memory, `max-upload-bytes`); Graph itself accepts up to 250 MB this way, larger files need an upload session, which is not implemented. Mail attachments use the inline `fileAttachment` form.
- Planner task creation sets plan, bucket, title, assignees and dates; a description or checklist needs a second call on the task details, which is not implemented.
- Known limits: no mail reads, no calendar, no group or user management, no change notifications, no persistent token cache, no per-call credentials, no HTTP proxy settings beyond the JVM's, no client certificate (mutual TLS) for the HTTP connections.
- Never tested against a real tenant: the application and delegated permissions listed above come from the Graph reference pages cited in Usage.
