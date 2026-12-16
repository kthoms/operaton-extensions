# Data Transform Connector — example

A shop receives orders from a webshop vendor as JSON in the vendor's schema: the process maps each order to the internal schema with a JSONata mapping that is a resource of the deployment, validates it, and, once the carrier sends its XML shipment notice, reads the tracking number with XPath and writes the message for the customer with an XSLT stylesheet that is also a resource of the deployment.

## What it shows

- `JSONATA` with `expressionResource` (`mapOrder`): the mapping `mappings/vendor-to-internal.jsonata` is deployed with the process model, so a change of the mapping is a new deployment of the resources, not a change of the model; the result is the process variable `order` (a map);
- `XPATH` with `namespaces` (`readTrackingNumber`): one value out of the carrier's XML, whose elements are in a namespace without a prefix;
- `XSLT` through the `${dataTransform}` delegate with `bindings` (`writeCustomerMessage`): the customer's name from the order becomes the stylesheet's parameter `customerName`;
- the `orderValidator` bean that works on the mapped order as a plain Java map and list;
- limits in `application.yaml` (`operaton.extensions.connector.data-transform`): input and output size and evaluation time;
- the deployment of the mappings next to the model, under names the model looks up (`VendorOrderDeployer`);
- the failure paths: an order that is not JSON fails the task naming line and column but not the content, and a shipment notice with a DOCTYPE (an external entity) is refused while the process keeps waiting.

## Process model

![Vendor order intake process](src/main/resources/bpmn/vendor-order-intake.png)

Three service tasks and a validation task around a message event and a user task. The variables `vendorOrder` (JSON text) and `shipmentNotice` (XML text) come from outside; `order` is a map, `orderProblems` a list of messages, `trackingNumber` and `customerMessage` strings.

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/data-transform                          # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton, throwaway credentials)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Walkthrough

Happy path: start the process with the vendor's order as the variable `vendorOrder` (the REST API of this demo is unauthenticated: use it for local runs only):

```bash
curl -u demo:demo -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/vendor-order-intake/start \
  -d '{"variables":{"vendorOrder":{"type":"String","value":"{\"orderId\":\"V-1001\",\"currency\":\"EUR\",\"customer\":{\"name\":\"Ada Lovelace\",\"country\":\"DE\"},\"lines\":[{\"sku\":\"A-1\",\"qty\":2,\"price\":9.5},{\"sku\":\"B-7\",\"qty\":1,\"price\":24.5}]}"}}}'
```

The instance waits at `Shipment notified`; in Cockpit, the variable `order` holds the mapped order (total `43.5`). Send the carrier's notice with the instance id from the answer:

```bash
curl -u demo:demo -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/message \
  -d '{"messageName":"shipment-notified","processInstanceId":"<id>","processVariables":{"shipmentNotice":{"type":"String","value":"<ShipmentNotice xmlns=\"http://example.org/carrier\" orderRef=\"V-1001\"><Tracking><Number>1Z999AA10123456784</Number><Url>https://track.example.org/1Z999AA10123456784</Url></Tracking><Parcels count=\"2\"/></ShipmentNotice>"}}}'
```

The process ends with `trackingNumber` = `1Z999AA10123456784` and `customerMessage` = "Dear Ada Lovelace, your order V-1001 has shipped in 2 parcel(s). Tracking number: ...".

An invalid order (a line with `qty` 0): `validateOrder` sets `orderProblems`, and the instance waits at the user task `Correct vendor order` for the group `sales`.

Error paths: a `vendorOrder` that is not JSON (`{"orderId": V-1001}`) fails `mapOrder` with `The input is not valid JSON (line 1, column ...)`; the start is rolled back and no instance exists. The message does not contain the content of the order, because messages are stored with the incident. A shipment notice that starts with a `<!DOCTYPE ... [<!ENTITY x SYSTEM "file:///etc/hostname">]>` is refused by `readTrackingNumber` (`The input is not acceptable XML ... DOCTYPE is disallowed`): the correlation fails and the instance keeps waiting.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.data-transform` | the limits |
| `VendorOrderDeployer` | deploys the model, the mapping and the stylesheet in one deployment under the names `bpmn/vendor-order-intake.bpmn`, `mappings/vendor-to-internal.jsonata` and `mappings/shipment-notice.xsl`, so `expressionResource` finds them (Spring Boot's auto-deployment is off) |
| `vendor-order-intake.bpmn`, `mapOrder`, `readTrackingNumber` | the `data-transform` connector |
| `vendor-order-intake.bpmn`, `writeCustomerMessage` | the `${dataTransform}` delegate |
| `mappings/vendor-to-internal.jsonata`, `mappings/shipment-notice.xsl` | the mapping and the stylesheet |
| `OrderValidator` | checks the mapped order and sets `orderValid` and `orderProblems` |

## Test it

```bash
./mvnw verify                 # from the extension's root: extension tests and the example's Testcontainers (PostgreSQL) integration test, Docker required
```
