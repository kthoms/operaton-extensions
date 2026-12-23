# Push notifications connector — example

A web shop tells its customers on their phones that an order has shipped and forgets the devices that Firebase Cloud Messaging reports as unregistered.

## What it shows

- Sending a notification to all devices of a customer from a service task with the delegate bean `pushSendDelegate`, run by the job executor after the engine transaction committed (`asyncBefore`).
- Branching on `pushInvalidCount` and removing the tokens in `pushInvalidTokens` from the shop's device register.
- A rate-limited provider failing the job into a `failedJob` incident that leaves the device register untouched.

## Process model

![Order shipped](src/main/resources/bpmn/order-shipped.png)

`Send shipment notification` sends the title, body and order id to the devices in the process variable `deviceTokens`. The gateway `Invalid tokens?` goes to `Remove invalid device tokens` when FCM reported any, and both paths end at `Customer notified`.

## Prerequisites

JDK 21 and Docker.

## Run it

```bash
cd connectors/push-notifications                      # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, WireMock playing FCM on 8091
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The throwaway credentials are `operaton/operaton` (PostgreSQL). Without `FCM_SERVICE_ACCOUNT_JSON` the example generates a throwaway service account key at startup (`DemoCredentials`) that only the WireMock stand-in accepts. For real notifications set `FCM_SERVICE_ACCOUNT_JSON` to the content of your Firebase service account key file and remove `test-base-url` from `application.yaml` (or set `FCM_TEST_BASE_URL` to an empty value).

## Walkthrough

Happy path: register devices for a customer (`DeviceTokens.register("carla", "phone-carla")`, and one named `stale-tablet-carla`, which the WireMock mapping answers with `UNREGISTERED`) and call `OrderShipments.shipped("A-1001", "carla")`. The job executor sends one request per device (see `http://localhost:8091/__admin/requests`), the stale tablet is reported as `INVALID_TOKEN`, `Remove invalid device tokens` forgets it, and the process ends at `Customer notified`.

Error path: when the provider answers 429 with a `Retry-After` longer than `max-retry-wait` (30 s), the send job fails; the task's retry cycle (`R1/PT1S`) is used up at once and a `failedJob` incident shows `HTTP 429` and the limit. The devices stay registered; retry the job in Cockpit once the limit is over.

## How it works

- [`order-shipped.bpmn`](src/main/resources/bpmn/order-shipped.bpmn): `Send shipment notification` uses `${pushSendDelegate}` with the input parameters `title`, `body`, `data` and `tokens`; the results `pushInvalidCount` and `pushInvalidTokens` drive the rest.
- [`application.yaml`](src/main/resources/application.yaml): the provider configuration `fcm` under `operaton.extensions.connector.push-notifications.providers`.
- [`OrderShipments`](src/main/java/io/github/kthoms/operaton/connector/pushnotifications/example/OrderShipments.java) starts the process, [`DeviceTokens`](src/main/java/io/github/kthoms/operaton/connector/pushnotifications/example/DeviceTokens.java) is the shop's device register, [`DeviceTokenCleanup`](src/main/java/io/github/kthoms/operaton/connector/pushnotifications/example/DeviceTokenCleanup.java) removes the invalid tokens, [`DemoCredentials`](src/main/java/io/github/kthoms/operaton/connector/pushnotifications/example/DemoCredentials.java) makes the example run offline.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and the example's Testcontainers PostgreSQL tests; Docker required
```

[`OrderShippedIT`](src/test/java/io/github/kthoms/operaton/connector/pushnotifications/example/OrderShippedIT.java) runs the unregistered-device path, the all-valid path and the rate-limited path end to end; WireMock plays FCM and Google's OAuth2 endpoint because no emulator exists.
