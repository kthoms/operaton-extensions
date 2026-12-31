# RSS and Atom Feeds — example

A compliance team must review every notice a financial regulator publishes. The regulatory watch polls the regulator's RSS feed every five minutes with the `rss-fetch` connector, reads only the notices published since the last poll and starts a review for each of them.

## Process model

![Regulatory feed polling](src/main/resources/bpmn/feed-polling.png)

`feed-polling` starts from a timer (`regwatch.poll-cycle`, default every five minutes). *Load the marker of the last poll* reads `sinceId`, `etag` and `lastModified` from the history of the last finished poll (all `null` on the first poll). *Read the new notices of the feed* is the `rss-fetch` connector: it sends the validators as `If-None-Match`/`If-Modified-Since`, gets `304 Not Modified` while the feed is unchanged, and otherwise returns the notices above `sinceId`, oldest first, with the new marker. *Start a review per new notice*, a sequential multi-instance, starts one `regulation-review` per notice, with the notice id as business key (a notice that already has a review is skipped, so a poll that starts over without a marker reviews nothing twice).

![Regulation review](src/main/resources/bpmn/regulation-review.png)

`regulation-review` is a user task for the group `compliance` with the notice's title, link and publication date as variables.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/rss
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL and "feeds", a WireMock serving the regulator's feed on localhost:8089
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
RSS_ALLOW_INSECURE_HTTP=true ./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The stand-in feed server speaks plain HTTP, which the connector refuses unless `RSS_ALLOW_INSECURE_HTTP=true`. Within five minutes (set `REGWATCH_POLL_CYCLE=R/PT30S` for a faster cycle) the first poll starts three reviews; Tasklist shows them as *Review the regulatory notice*. Every later poll is answered with `304 Not Modified` and starts nothing, until the feed changes. For a real feed, set `REGWATCH_FEED_URL` (an `https` address) and `RSS_ALLOWED_HOSTS` to its host, and leave `RSS_ALLOW_INSECURE_HTTP` unset.

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and the REST API is unauthenticated. Setting `SERVER_ADDRESS` (for example `0.0.0.0`) opens the demo user and the REST API to that network; do it only on a machine nobody else can reach.

## Test it

```bash
./mvnw verify                 # from connectors/rss: the extension's tests and the example's Testcontainers integration test, Docker required
```

`RegulatoryWatchIT` runs the application against PostgreSQL (Testcontainers) and a WireMock server with the same mappings as `compose.yaml`, with the job executor off so that the test fires each poll itself: the first poll starts three reviews, the second is a `304` and starts none, a new notice in the feed starts exactly one more review, a feed server that answers `503` fails the poll's job (retries left, no review) and the retry after it recovers reads every notice, and a poll without a marker does not review a notice twice.

## What to look at

- [`feed-polling.bpmn`](src/main/resources/bpmn/feed-polling.bpmn): the timer start event and the `rss-fetch` connector with its input and output mapping (`sinceId`, `etag`, `lastModified` in, `entries` and the next marker out).
- [`RegulatoryWatch.java`](src/main/java/io/github/kthoms/operaton/connector/rss/example/RegulatoryWatch.java): how the marker is kept between polls in the history of the last poll, and the idempotent start of a review.
- [`application.yaml`](src/main/resources/application.yaml): `allowed-hosts`, `allow-insecure-http`, `max-feed-size` and `max-entries` of the connector, and the feed address.
- [`wiremock/`](wiremock/): the stand-in feed (`notices-v1.xml`) with its `ETag` and the `304` mapping; `notices-v2.xml` is the next edition of the feed, which the integration test publishes.
