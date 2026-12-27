# Open Banking connector - example

A loan application: the applicant is asked for access to their bank account, then the process reads the accounts, balances and transactions and lets a clerk decide. The bank is played by a WireMock server with responses in the shapes of the GoCardless Bank Account Data API, so no bank account or provider account is needed.

## Process model

![Loan application](src/main/resources/bpmn/loan-application.png)

The start form takes the applicant, the bank (a GoCardless institution id) and the page the bank sends the applicant back to (default `http://localhost:8080/consent/done`, a placeholder for your redirect page). The connection allows only redirects below `http://localhost:8080/consent/` (`allowed-redirect-urls` in `application.yaml`): any other address fails "Create consent link" with an incident before anything is created at the provider, so whoever fills in the form cannot send the applicant to a page of their own. For a real deployment put your own `https` redirect page there. "Create consent link", "Check consent", "List accounts", "Read balances" and "Read transactions" are connector tasks (`open-banking-consent-create`, `-consent-status`, `-accounts-list`, `-balances-read`, `-transactions-read`), all `asyncBefore` so that a retried job finds the consent of the first attempt instead of creating a second one. "Send consent link to applicant" (bean `consentLinkOutbox`) runs in the same transaction as "Create consent link" and sends the link on: the link is a credential for a short time, so the connector task maps it to a *transient* variable (a groovy script output parameter, `groovy-jsr223` is a runtime dependency of the example) and it is never stored as a process variable or in the history. "Grant bank access" is the user task that waits for the applicant. "Read transactions" maps the transaction list (counterparty names, descriptions and references: personal data) to the *transient* variable `transactions`, and "Summarize transactions" (bean `transactionSummary`, same transaction) turns it into `bookedIncoming` and `bookedOutgoing`, the sums of the booked credits and debits; only those figures, the balances and the count are stored. "Review application" shows them for the clerk's decision. A consent that is not granted ends the process as "No bank access"; an expired consent is caught on "List accounts" as the BPMN error `OPEN_BANKING_CONSENT_EXPIRED`.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper. The compose file starts PostgreSQL (`operaton`/`operaton`) and WireMock on `http://localhost:8089` with the mappings of `example/wiremock/mappings`:

```bash
cd connectors/open-banking
docker compose -f example/compose.yaml up -d --wait
./mvnw install -Dmaven.test.skip
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

To use the GoCardless sandbox instead, skip the `gocardless` service and set `GOCARDLESS_SECRET_ID`, `GOCARDLESS_SECRET_KEY` and an empty `GOCARDLESS_BASE_URL`; the bank `SANDBOXFINANCE_SFIN0000` is GoCardless' sandbox institution.

## Walkthrough

1. In Tasklist start "Loan application" with the defaults. After a few seconds the instance waits at "Grant bank access". The link went to `ConsentLinkOutbox`, the stand-in for the mail to the applicant: it keeps the link in memory (the test reads it there once; the class is a stand-in, bounded to 100 links) and logs only that it was sent, with the business key and process instance id (nothing that identifies the applicant). No variable holds the link; Cockpit shows `consentId`.
2. The applicant would open the link now (with the WireMock stand-in it is a placeholder; to see the bank's consent screen with the sandbox, replace `ConsentLinkOutbox` with a sender of your own), then complete "Grant bank access".
3. The instance checks the consent and reads the data. At "Review application" the variables `bookedBalance` (`1305.50`), `availableBalance`, `currency`, `transactionCount` (`3`), `bookedIncoming` (`2500.00`) and `bookedOutgoing` (`45.10`) are set; no variable holds the transactions themselves. Complete the task with or without the approval box: the process ends as "Loan approved" or "Loan declined".
4. **The applicant does not grant access.** Start the process again with the bank `DEMO_NO_CONSENT` (the WireMock mappings `09` and `10` answer its requisition with the status `RJ`, rejected). After "Grant bank access" the consent status is `REJECTED` and the process ends as "No bank access"; no account, balance or transaction is requested. With the real provider the same happens when the applicant declines at the bank or the requisition stays unfinished.
5. **The consent runs out before the data is read.** Start it with the bank `DEMO_CONSENT_EXPIRES`: mappings `11` to `13` are a WireMock scenario that answers the first read of the requisition as granted (`LN`) and every later read as expired (`EX`). "Check consent" sees `LINKED`; "List accounts" has `bpmnErrorOn` = `CONSENT_EXPIRED`, so the connector throws the BPMN error `OPEN_BANKING_CONSENT_EXPIRED` and the boundary event ends the process as "Consent expired", without an incident. The scenario answers expired for good after the first run; reset it with `curl -X POST http://localhost:8089/__admin/scenarios/reset`. A model that renews instead would route that boundary to "Renew consent" (`open-banking-consent-renew`).

## How it works

- `src/main/resources/bpmn/loan-application.bpmn`: connector tasks, the user tasks, the error boundary.
- `src/main/resources/application.yaml`: the connection `bank` under `operaton.extensions.connector.open-banking`, with its `allowed-redirect-urls`; the demo secrets only work against WireMock.
- `wiremock/mappings/`: the stubbed API, one file per endpoint; `09` to `13` are the two error paths (the banks `DEMO_NO_CONSENT` and `DEMO_CONSENT_EXPIRES`).
- `ConsentLinkOutbox`: "Send consent link to applicant", a stand-in that keeps the link in a bounded in-memory map so the test can read it once; replace it with your mail or message sender. A retried job sends the link again (the same consent, found by its reference).
- `TransactionSummary`: "Summarize transactions", which reads the transient transaction list and stores only the two sums (fails on a booked transaction in another currency than the account's).
- `LoanApplication`: the Spring Boot application; the connections, the plugin and the delegates come from the starter, the connectors from `operaton-engine-plugin-connect`.

## Run the tests

```bash
./mvnw verify   # from connectors/open-banking: the extension's tests and LoanApplicationIT, Docker required
```
