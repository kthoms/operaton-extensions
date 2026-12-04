# Design decisions

Newest first.

## One connector id with an `operation` parameter

Nine operations behind one id (`google-workspace`) share the account, retry and error handling; the alternative, one connector id per operation, would repeat the same wiring in every model. The cost is that the parameter set depends on the operation: the connector validates it strictly per operation and names the known parameters in the error.

## Plain REST with the JDK HTTP client, no Google client libraries

Context: the Google API Java clients (Apache-2.0) bring Guava, the HTTP/JSON client stack and a generated model per API, tens of megabytes inside someone else's production engine, with transitive versions that can clash with the host's. The nine operations use six endpoints with simple JSON bodies.

Decision: JDK `HttpClient` and a small JSON reader/writer, no runtime dependency. The service account flow (a JWT signed with RS256, exchanged for an access token, see https://developers.google.com/identity/protocols/oauth2/service-account#httprest) is about 100 lines on `java.security`, so `google-auth-library` (BSD-3) is not needed either.

Consequences: the extension owns the request shapes (verified against WireMock stubs written from the API references, not against Google itself); new Google features need code here; there is no automatic follow of API changes.

## Failure messages carry no Google text and no process data

Exception messages become incident messages in the engine database. Google's error text quotes ranges, ids and sometimes cell contents, and parameter values are process data. Messages therefore contain the call (method and path up to `/values`; the path holds the spreadsheet, file or folder id of that call, an identifier and never a range, sheet name or file name), the HTTP status and Google's `reason` / `status` token only (accepted only if it is a short machine token), and the name of the configured account. Names of parameters are reported (they come from the model), values never: not a range or sheet name, not an id in a validation or limit message, not the `account` value of a call that names an unknown account. A class-level test feeds a marker through every site.

## BPMN errors are opt-in and limited to 404 and permission 403

A BPMN error without a catching boundary event ends the execution silently, which would turn a configuration problem into a silent success. `bpmnErrors=true` maps HTTP 404 to `GOOGLE_NOT_FOUND` and a non-rate-limit 403 to `GOOGLE_PERMISSION_DENIED`: the two answers that are a business situation ("the sheet is not there", "access was withdrawn"). A 400 is a modelling bug and stays an incident, and so does the 403 `fileNotDownloadable` (a Google-native document downloaded without `exportMimeType`).

## Retry policy

429 and the documented rate-limit 403 reasons mean the request was refused: always safe to retry. 5xx may have been applied: retried only for idempotent operations, opt-in (`retry-unsafe-operations`) for the others. Backoff is exponential with jitter, bounded by `max-retry-wait`; `Retry-After` is honoured and an excessive one fails at once instead of blocking a job thread.

## Guesses

- Sheets values are written with `RAW` by default (decided by the user): process text such as `=HYPERLINK(...)` stays text, so process data cannot inject formulas. `USER_ENTERED` (dates parsed, formulas evaluated) is an explicit opt-in per task; the README explains the risk. The example keeps its explicit `RAW`.
- `drive.list` wraps `query` in parentheses and rejects an unbalanced or unterminated one; `drive.share` with `type=anyone` accepts only read-only roles unless the account sets `allow-public-edit-share`.
- The effective token URI (key or override) is validated at startup (https, http only for loopback); a token answer without a positive `expires_in` fails the call; a Gmail scope without `subject` fails at startup (a service account sends mail only as an impersonated user).
- A `null` cell is written as an empty string (Sheets would skip a JSON `null` and keep the old value on update).
- Uploads use the multipart endpoint (the documented path for small files) and are capped by `max-upload-size` (25 MiB); resumable uploads for larger files are not implemented, so larger content fails loudly.
- `drive.download` makes two calls (metadata for the name, MIME type and the size check, then the content).
- Default scopes are Sheets and Drive (full scopes: the service account only sees what is shared with it); `gmail.send` is added by configuration because an unauthorised scope makes the token request fail for the whole account.
- Mail has no attachments and no display names in addresses.
- The delegate stores no lists or maps (no Java serialization by default); `...Json` strings are provided.

## Known limitations

- No Sheets `batchUpdate` (formatting, tabs), no Docs or Calendar.
- `drive.upload` creates a new file each time; an engine retry of the task creates a duplicate.
- Mail sending needs domain-wide delegation; a service account has no mailbox of its own.
