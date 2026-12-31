# RSS and Atom Feeds — example

A compliance team must review every notice a financial regulator publishes. The regulatory watch polls the regulator's RSS feed every five minutes with the `rss-fetch` connector, reads only the notices published since the last poll and starts a review for each of them.

## What it shows

- Polling a feed from a **timer start event** with the `rss-fetch` connector, and keeping the **marker between polls** (`sinceId`, `etag`, `lastModified`) without a table of its own: in the history of the last finished poll.
- **Conditional GET**: while the feed is unchanged the server answers `304 Not Modified` and the poll starts nothing.
- One review process per new notice, started **idempotently** (the notice id is the business key), so a poll that has lost its marker reviews nothing twice, as long as the `regulation-review` history (180 days) still holds the earlier reviews.
- The **error path**: a feed server that is down fails the poll's job, which the job executor retries; no review is started from a failed poll.
- The connector's configuration: `allowed-hosts`, `allow-insecure-http`, `max-feed-size`, `max-entries`.

## Process model

![Regulatory feed polling](src/main/resources/bpmn/feed-polling.png)

`feed-polling`: the timer start event *Poll due* (`regwatch.poll-cycle`, default every five minutes), *Load the marker of the last poll*, *Read the new notices of the feed* (the `rss-fetch` connector), *Start a review per new notice* (a sequential multi-instance over the new notices) and *Feed polled*.

![Regulation review](src/main/resources/bpmn/regulation-review.png)

`regulation-review`: the user task *Review the regulatory notice* for the group `compliance`, with the notice's id, title, link and publication date as variables.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/rss
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL and "feeds", a WireMock serving the regulator's feed on localhost:8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
RSS_ALLOW_INSECURE_HTTP=true REGWATCH_POLL_CYCLE=R/PT30S ./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

PostgreSQL uses the throwaway credentials `operaton` / `operaton` (database `operaton`), and Cockpit the demo user `demo` / `demo`; both exist only on your machine.

The stand-in feed server speaks plain HTTP, which the connector refuses unless `RSS_ALLOW_INSECURE_HTTP=true`. `REGWATCH_POLL_CYCLE=R/PT30S` polls every 30 seconds instead of every five minutes. For a real feed, set `REGWATCH_FEED_URL` (an `https` address) and `RSS_ALLOWED_HOSTS` to its host, and leave `RSS_ALLOW_INSECURE_HTTP` unset.

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and the REST API is unauthenticated. Setting `SERVER_ADDRESS` (for example `0.0.0.0`) opens the demo user and the REST API to that network; do it only on a machine nobody else can reach.

## Walkthrough

The feed server of `compose.yaml` has three states (the WireMock scenario `regulator` of [`wiremock/mappings/feed.json`](wiremock/mappings/feed.json)); switch them with its admin API.

1. **First poll.** The feed has three notices (`notices-v1.xml`, ETag `"notices-v1"`). The first poll has no marker, reads all three and starts three reviews: three *Review the regulatory notice* tasks for the group `compliance` (the `demo` user is in no group: find them in Cockpit, or claim them through an *All tasks* filter in Tasklist).
2. **Unchanged feed.** Every later poll sends `If-None-Match: "notices-v1"`, gets `304 Not Modified` and starts nothing; Cockpit's history of `feed-polling` shows the finished polls with `feedUnchanged = true`.
3. **A new notice.** Publish the second edition (`notices-v2.xml`, one notice more):

   ```bash
   curl -X PUT http://localhost:8089/__admin/scenarios/regulator/state -H 'Content-Type: application/json' -d '{"state":"second-edition"}'
   ```

   The next poll reads only the new notice (`notice-2026-032`) and starts exactly one review.
4. **The feed server is down.** Switch to the outage, which answers `503`:

   ```bash
   curl -X PUT http://localhost:8089/__admin/scenarios/regulator/state -H 'Content-Type: application/json' -d '{"state":"outage"}'
   ```

   The poll's job fails with `Connector 'rss-fetch' failed: The server localhost answered the feed download with the HTTP status 503`; the job executor retries it, and after the last retry Cockpit shows an incident on the polling process's timer job. No review is started. Switch back (`{"state":"second-edition"}`) and increment the job's retries in Cockpit: the poll runs again, gets a `304` and finds nothing new.

## How it works

| Model element | Code and configuration |
|---|---|
| *Poll due* (timer start event) | `timeCycle` `${regulatoryWatch.pollCycle}` = `regwatch.poll-cycle` in [`application.yaml`](src/main/resources/application.yaml) |
| *Load the marker of the last poll* | `${regulatoryWatch.loadMarker(execution)}` in [`RegulatoryWatch.java`](src/main/java/io/github/kthoms/operaton/connector/rss/example/RegulatoryWatch.java): sets `sinceId`, `etag`, `lastModified` from the historic variables of the last finished `feed-polling`, or `null` on the first poll |
| *Read the new notices of the feed* | the `rss-fetch` connector in [`feed-polling.bpmn`](src/main/resources/bpmn/feed-polling.bpmn): `url` = `${regulatoryWatch.url}` (`regwatch.feed-url`) and the marker in; `entries` as `notices`, `entryCount` as `noticeCount`, `notModified` as `feedUnchanged` and the next marker out. The connector's limits and allow-list come from `operaton.extensions.connector.rss.*` in `application.yaml` |
| *Start a review per new notice* | `${regulatoryWatch.startReview(notice)}`: starts `regulation-review` with the notice id as business key (its SHA-256 when longer than 255 characters), unless a review of that notice exists |
| *Review the regulatory notice* | [`regulation-review.bpmn`](src/main/resources/bpmn/regulation-review.bpmn), a user task for the group `compliance` |

## Run the tests

```bash
./mvnw verify   # from the extension's root: the extension's tests and the example's integration test, Docker required
# RegulatoryWatchIT: PostgreSQL via Testcontainers, WireMock with the shipped wiremock/ mappings as the regulator's web server
```

`RegulatoryWatchIT` runs with the job executor off and fires each poll itself, switching the scenario state of the shipped mappings as the walkthrough does: the first poll starts three reviews, the second is a `304` and starts none, the second edition starts exactly one more, the outage fails the poll's job (retries left, no review) and the retry after it recovers reads every notice, and a poll without a marker does not review a notice twice.
