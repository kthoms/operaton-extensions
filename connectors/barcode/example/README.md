# Barcode and QR Code — example

A goods receipt in a warehouse: when a pallet arrives, the photo of the supplier's shipping label is decoded and the SSCC and purchase order number of its GS1-128 barcode go into the process; a label without a readable GS1 barcode goes to a clerk who types the SSCC. The warehouse then generates its own GS1 DataMatrix pallet label for the put-away.

## What it shows

- `barcode-decode` (`readShippingLabel`) on a file variable (`shippingLabel`), restricted to `CODE_128`, `DATA_MATRIX` and `QR_CODE`, with the GS1 element map stored as the JSON object value `labelElements` (`gs1ElementsVariable`) and the SSCC (`00`) and order number (`400`) mapped into string variables;
- **not found is a result**: a photo without a barcode, with a barcode that is not GS1, or with a GS1 symbol whose element string is invalid (`gs1Error` = `GS1_INVALID`, `gs1` = `false`; the job does not fail) leaves `sscc` empty and the gateway `ssccKnown` sends the instance to the clerk, no error path needed;
- `barcode-encode` (`printPalletLabel`) of a GS1 DataMatrix with the SSCC and the storage bin (`(91)`, a company internal AI), stored as the PNG file variable `palletLabel` (`imageVariable`) named `pallet-<sscc>.png`;
- limits in `application.yaml` (`operaton.extensions.connector.barcode`): photos up to 8 MB and 12 megapixels, refused before their pixels are decoded;
- the failure paths: a PDF instead of a photo, or an image over the pixel limit, fails the start with the reason and leaves no instance.

## Process model

![Goods receipt process](src/main/resources/bpmn/goods-receipt.png)

Two service tasks (`readShippingLabel`, `printPalletLabel`), the gateway `ssccKnown` with its join, the user task `enterSscc` for the group `goods-receipt` (a form with `sscc` and `orderNumber`) and the user task `putAway` for the group `warehouse`. The start variables are `shippingLabel` (a file variable) and `storageBin` (the bin the warehouse management system assigned).

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/barcode
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL 5432 (operaton/operaton/operaton)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`): Cockpit uses the demo user and the REST API (`/engine-rest`, from `operaton-bpm-spring-boot-starter-rest`) is unauthenticated. Set `SERVER_ADDRESS` only on a machine nobody else can reach: the demo user and the REST API are then open to that network.

## Walkthrough

Happy path: start the process with the sample label `example/samples/shipping-label.png` (a GS1-128 with the SSCC `340123451234567895` and the order `PO-2026-0815`). The REST call takes the file base64-encoded:

```bash
curl -H 'Content-Type: application/json' \
  http://localhost:8080/engine-rest/process-definition/key/goods-receipt/start \
  -d "{\"variables\":{\"storageBin\":{\"value\":\"A-12-03\"},\"shippingLabel\":{\"type\":\"File\",\"value\":\"$(base64 < example/samples/shipping-label.png | tr -d '\n')\",\"valueInfo\":{\"filename\":\"shipping-label.png\",\"mimeType\":\"image/png\"}}}}"
```

The instance waits at `Put pallet away`, a task for the group `warehouse`. In Cockpit the variables are `labelFound` (`true`), `labelText` (`(00)340123451234567895(400)PO-2026-0815`), `sscc`, `orderNumber`, `labelElements` (a JSON object value with the keys `00` and `400`) and `palletLabel`, the file `pallet-340123451234567895.png`: download it and scan it with a phone, it reads `(00)340123451234567895(91)A-12-03`. Completing the task ends the process at `Pallet stored`. `labelText` is mapped to a string variable because a shipping label is short; for text of unknown length name a `textVariable` or `gs1ElementsVariable` instead (see the connector README on long texts).

Manual path: start it with a photo that has no barcode, or with a plain QR code (a carrier's tracking link). `sscc` stays empty and the instance waits at `Enter SSCC from label` for the group `goods-receipt`; complete it in Tasklist with an 18-digit SSCC, and the pallet label is generated as above.

Error paths: start it with a PDF instead of an image: the start fails with `Connector 'barcode-decode' failed: 'image' is not an image in a supported format (PNG, JPEG, GIF, BMP, TIFF, WBMP)` and no instance is created. An image of more than 12 megapixels fails the same way with `... more than the limit of 12000000 (max-image-pixels)`, before its pixels are decoded.

## How it works

| Where | What |
|---|---|
| `application.yaml`, `operaton.extensions.connector.barcode` | the image size and pixel limits and the default label size |
| `goods-receipt.bpmn`, `readShippingLabel` | the `barcode-decode` connector and the mapping of the GS1 elements |
| `goods-receipt.bpmn`, `ssccKnown`, `enterSscc` | the routing on the decoded SSCC and the manual entry |
| `goods-receipt.bpmn`, `printPalletLabel` | the `barcode-encode` connector with `gs1` and `imageVariable` |
| `GoodsReceiptIT` | the process end to end: GS1 label on a JPEG photo, no barcode, a non-GS1 QR code, a PDF and an image over the pixel limit |

## Test it

```bash
./mvnw verify                 # from connectors/barcode: the extension's tests and the example's Testcontainers (PostgreSQL) integration test, Docker required
```
