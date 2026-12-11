# Redis connector — example

An order intake driven by a Redis Stream: an entry in `orders` starts the process, which rate-limits the customer, looks the customer's tier up in a Redis cache (calling the slow directory only on a miss), reserves credit under a per-customer lock, and appends `confirmed` or `throttled` to the `order-events` stream after the commit.

## What it shows

- an inbound subscription on a stream with a consumer group that starts the process, taking business key and variables from the entry (`application.yaml`);
- `INCREMENT` with `ttlSeconds` as a fixed-window rate limit (more than three orders per customer and minute are throttled);
- `GET` / `SET` with a TTL as a cache in front of a slow system (`customerDirectory` is only called on a miss);
- `LOCK` / `UNLOCK` with a lease around the credit reservation; the lock owner is the process instance, so the retry of a failed job takes the lock it already holds, and `UNLOCK` runs after the commit;
- `operaton:asyncAfter` on `Task_CountRequests` and `Task_Lock`: Redis is not part of the engine transaction, so a counter increment must be committed before the steps that can fail and be retried (the job executor retries a failed step; without the transaction boundary every retry of the same transaction would count the order again);
- `XADD` after commit for the outcome event;
- an entry without an `orderId` going to the dead-letter stream `orders.dlq`.

## Process model

![Order intake](src/main/resources/bpmn/order-intake.png)

`src/main/resources/bpmn/order-intake.bpmn`: Order placed, *Count requests of the customer (rate limit)* and a gateway *Within the limit?* (throttled: *Publish order throttled*, Order throttled), *Look up customer tier in the cache* and a gateway *In the cache?* (miss: *Fetch customer from the directory*, *Cache the tier for 5 minutes*), *Lock the customer (30 s lease)*, *Reserve credit*, *Release the lock*, *Publish order confirmed*, Order confirmed. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/redis                                   # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton), Redis 6379
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Place an order and watch the result:

```bash
docker compose -f example/compose.yaml exec redis redis-cli XADD orders '*' orderId o-1 customer alice amount 250
docker compose -f example/compose.yaml exec redis redis-cli XRANGE order-events - +
docker compose -f example/compose.yaml exec redis redis-cli GET customer:alice      # the cached tier
docker compose -f example/compose.yaml exec redis redis-cli TTL ratelimit:alice     # the rate-limit window
```

The fourth order of one customer within a minute ends in `throttled`; an entry without `orderId` ends in `orders.dlq` (`XRANGE orders.dlq - +`).

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.redis` | the connection and the `orders` subscription |
| `order-intake.bpmn`, `Task_CountRequests`, `Task_LookupCustomer`, `Task_CacheCustomer` | rate limit and cache with the `redis` connector |
| `order-intake.bpmn`, `Task_Lock`, `Task_Unlock` | the per-customer lock around `Task_ReserveCredit`; `Task_Unlock` releases after commit |
| `order-intake.bpmn`, `Task_PublishConfirmed`, `Task_PublishThrottled` | `XADD` after commit |
| `CustomerDirectory`, `CreditService` | the stand-ins for the slow directory and the credit account |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL, Redis) integration test, Docker required
```
