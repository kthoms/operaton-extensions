# Push notifications connector — example

A web shop tells its customers on their phones that an order has shipped and forgets the devices that Firebase Cloud Messaging reports as unregistered.

## What it shows

- Sending a notification to all devices of a customer from a service task with the delegate bean `pushSendDelegate`, run by the job executor after the engine transaction committed (`asyncBefore`).
- Branching on `pushInvalidCount` and removing the tokens in `pushInvalidTokens` from the shop's device register.
- A rate-limited provider failing the job, which the task's retry cycle (`R3/PT1M`) retries a minute later instead of at once, leaving the device register untouched.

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
FCM_TEST_BASE_URL=http://localhost:8091 ./mvnw -pl example spring-boot:run   # the offline demo: WireMock plays FCM
# Cockpit / Tasklist: http://localhost:8080 (demo / demo); /demo and /engine-rest on the same port, see the walkthrough
```

The example listens on loopback only (`server.address: ${SERVER_ADDRESS:127.0.0.1}`): `/engine-rest` and `/demo` have no authentication, so set `SERVER_ADDRESS` only on a network you trust.

The throwaway credentials are `operaton/operaton` (PostgreSQL). `test-base-url` is empty by default, so the example talks to the real FCM and needs `FCM_SERVICE_ACCOUNT_JSON`, the content of your Firebase service account key file; without it the startup fails. The offline demo sets `FCM_TEST_BASE_URL=http://localhost:8091` as shown above (`compose.yaml` only starts WireMock, it does not set the variable): with that and no `FCM_SERVICE_ACCOUNT_JSON` the example generates a throwaway service account key at startup (`DemoCredentials`) that only the WireMock stand-in accepts. Never set `FCM_TEST_BASE_URL` together with a real key: the test endpoint replaces Google's hosts, the OAuth2 endpoint included.

## Walkthrough

The shop's device register and the order system are plain beans, so `DemoController` (`/demo`, unauthenticated, local runs only; it refuses a customer id outside `[A-Za-z0-9._-]{1,64}`, a token over 4096 characters or with whitespace, more than 10 devices per customer and more than 1000 customers, with 400 or 409; a real shop authenticates these endpoints) exposes them; the register is in memory and empty after every start, so register devices first. The engine REST API (`/engine-rest`, from `operaton-bpm-spring-boot-starter-rest`) and Cockpit run on the same port (`http://localhost:8080`).

Happy path: register two devices for carla (`stale-tablet-carla` is answered with `UNREGISTERED` by the WireMock mapping), then ship her order.

```bash
curl -s -X POST localhost:8080/demo/devices -H 'Content-Type: application/json' -d '{"customer":"carla","token":"phone-carla"}'          # 201, carla's devices so far
curl -s -X POST localhost:8080/demo/devices -H 'Content-Type: application/json' -d '{"customer":"carla","token":"stale-tablet-carla"}'   # 201, both devices listed
curl -s -X POST 'localhost:8080/demo/orders/A-1001/shipped?customer=carla'   # 202 with the processInstanceId
curl -s localhost:8080/demo/devices/carla                                    # a few seconds later: ["phone-carla"], the stale tablet is forgotten
curl -s localhost:8091/__admin/requests                                      # one FCM send per device, plus the OAuth2 token request
```

The job executor sends one request per device, the stale tablet is reported as `INVALID_TOKEN`, `Remove invalid device tokens` forgets it, and the process ends at `Customer notified` (see it in Cockpit under Processes, history).

Error path: register a device named `rate-limited-erik` and ship order A-1003 for erik; the WireMock mapping `fcm-send-rate-limited.json` answers every `rate-*` device with 429 and `Retry-After: 120`.

```bash
curl -s -X POST localhost:8080/demo/devices -H 'Content-Type: application/json' -d '{"customer":"erik","token":"rate-limited-erik"}'
curl -s -X POST 'localhost:8080/demo/orders/A-1003/shipped?customer=erik'
curl -s 'localhost:8080/engine-rest/job?withException=true'   # the failed send job, exceptionMessage shows HTTP 429
curl -s localhost:8080/demo/devices/erik                      # still ["rate-limited-erik"]
```

When the provider answers 429 with a `Retry-After` longer than `max-retry-wait` (30 s), the send job fails and shows `HTTP 429` and the limit. The task's retry cycle (`R3/PT1M`) runs it again a minute later, three attempts in total (without an explicit cycle the engine would retry at once, inside the provider's limit); when the retries are used up a `failedJob` incident appears. The devices stay registered; retry the job in Cockpit once the limit is over.

Shipping for a customer without a registered device (for example after a restart) fails with `IllegalStateException`, HTTP 500, and starts no process.

## How it works

- [`order-shipped.bpmn`](src/main/resources/bpmn/order-shipped.bpmn): `Send shipment notification` uses `${pushSendDelegate}` with the input parameters `title`, `body`, `data` and `tokens`; the results `pushInvalidCount` and `pushInvalidTokens` drive the rest.
- [`application.yaml`](src/main/resources/application.yaml): the provider configuration `fcm` under `operaton.extensions.connector.push-notifications.providers`.
- [`OrderShipments`](src/main/java/io/github/kthoms/operaton/connector/pushnotifications/example/OrderShipments.java) starts the process, [`DeviceTokens`](src/main/java/io/github/kthoms/operaton/connector/pushnotifications/example/DeviceTokens.java) is the shop's device register, [`DeviceTokenCleanup`](src/main/java/io/github/kthoms/operaton/connector/pushnotifications/example/DeviceTokenCleanup.java) removes the invalid tokens, [`DemoController`](src/main/java/io/github/kthoms/operaton/connector/pushnotifications/example/DemoController.java) is the curl entry point, [`DemoCredentials`](src/main/java/io/github/kthoms/operaton/connector/pushnotifications/example/DemoCredentials.java) makes the example run offline.

## Run the tests

```bash
./mvnw verify          # from the extension's root: extension tests and the example's Testcontainers PostgreSQL tests; Docker required
```

[`OrderShippedIT`](src/test/java/io/github/kthoms/operaton/connector/pushnotifications/example/OrderShippedIT.java) runs the unregistered-device path, the all-valid path and the rate-limited path (the failed job waits a minute for its next attempt) end to end; WireMock plays FCM and Google's OAuth2 endpoint because no emulator exists, with the same mappings (`example/wiremock/mappings`) that `compose.yaml` mounts for the offline demo.
