# Telegram connector — example

An order needs an approver's decision. The process asks in a Telegram chat with an Approve and a Reject button, waits for the press, marks the question "approved by @alice" or "rejected by @alice", and ends. Only the configured approver ids can decide; a stale button is answered with an alert.

## What it shows

- the `telegram` connector sending a message with an inline keyboard (`sendMessage`) and editing it afterwards (`editMessageText`),
- an inbound route that turns the button press (`callback_query`) into a message that a waiting process instance catches, correlated by the order id in the button's callback data,
- the sender allow list, the answer to the press and the answer to a button that is no longer valid.

## Process model

![Order approval](src/main/resources/bpmn/order-approval.png)

"Ask approver in Telegram" sends the question and keeps the message id. The catch event "Button pressed" waits for the message `approval-decision`; the route in `application.yaml` delivers it with the variables `decision` and `approver`. The gateway chooses the branch; both branches edit the question.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/telegram
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL and a WireMock stub of the Bot API
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Start an order (the stub answers `sendMessage`; its requests are at http://localhost:8089/__admin/requests):

```bash
curl -u demo:demo -H 'Content-Type: application/json' \
  -d '{"variables":{"orderId":{"value":"ORD-1"},"amount":{"value":250}}}' \
  http://localhost:8080/engine-rest/process-definition/key/order-approval/start
```

The stub never delivers a button press. To try the whole round trip with a real bot, create one with BotFather, write to it once, and start the application with `TELEGRAM_BASE_URL=https://api.telegram.org TELEGRAM_BOT_TOKEN=<token> TELEGRAM_CHAT_ID=<your chat id> TELEGRAM_APPROVER_IDS=<your user id>`. Throwaway credentials of the local services: PostgreSQL `operaton` / `operaton`.

## Test it

```bash
./mvnw verify                 # from connectors/telegram: the extension's tests and the example's Testcontainers integration tests, Docker required
```

`OrderApprovalIT` runs PostgreSQL in a container and a Bot API stub on a real port: approve, reject, an unauthorised press and a stale button, and Telegram refusing the question (the order is not started).

## What to look at

- [`order-approval.bpmn`](src/main/resources/bpmn/order-approval.bpmn): the connector calls and the message catch event.
- [`application.yaml`](src/main/resources/application.yaml): the bot, the route (`data-pattern`, `allowed-user-ids`, `correlation-keys`, `variables`).
- [`OrderApprovalIT`](src/test/java/io/github/kthoms/operaton/connector/telegram/example/OrderApprovalIT.java) and [`StubBotApi`](src/test/java/io/github/kthoms/operaton/connector/telegram/example/StubBotApi.java).
