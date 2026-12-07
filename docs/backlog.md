# Extension backlog

The built extensions are listed in the [catalog in the README](../README.md#extension-catalog).
This page holds the ideas that are not built yet.

Ideas waiting for an owner. Each line says where the idea comes from and whether code can be
reused (see [licensing-and-attribution.md](conventions/licensing-and-attribution.md)). An agent or
contributor picks one, opens an issue, and removes it here with the PR that adds it to the catalog.

### Next candidates

| # | Kind | Extension | What and why | Source / reuse | Test approach |
|---|---|---|---|---|---|
| 1 | connector | azure-service-bus | Send to Azure Service Bus queues and topics after the engine transaction commits; start processes and correlate messages from queues and subscriptions (settle only after the engine call succeeded). Completes the cloud messaging set next to SQS/SNS and Pub/Sub. | Fresh (Azure SDK for Java, MIT) | Testcontainers Service Bus emulator |
| 2 | connector | azure-blob | Store, fetch, list, delete and SAS-sign blobs on Azure Blob Storage; the Azure counterpart of the S3 connector. | Fresh (Azure SDK for Java, MIT) | Testcontainers Azurite |
| 3 | client | dotnet | External task client for .NET (C#) with long polling, typed variables, retries, BPMN errors and graceful shutdown; .NET is the most requested worker language missing from the client set. | Fresh; idea from camunda-worker-dotnet (MIT, attribution if code is ported) | Testcontainers for .NET with an Operaton engine container |
| 4 | connector | ldap | Search, read, add, modify and delete directory entries from service tasks (onboarding, account provisioning). Operaton core's identity-ldap only resolves users for the engine; it does not write. | Fresh (UnboundID LDAP SDK, Apache-2.0 option) | UnboundID in-memory directory server |
| 5 | plugin | business-calendar | Holiday- and working-hours-aware business calendar for timer events and due dates ('3 business days'), with country/region holidays and custom calendars. | Fresh (jollyday, Apache-2.0) | Embedded engine, ClockUtil, timer due dates across holidays and DST |
| 6 | plugin | process-migration | Fluent DSL to plan, validate and run process instance migrations between versions, with variable conversion and a dry-run report. | Port of camunda-community-hub/camunda-7-migration (Apache-2.0, attribution) | Embedded engine, two deployed versions, migrated instances asserted |
| 7 | connector | pulsar | Produce to Apache Pulsar topics after commit; start processes and correlate messages from subscriptions with acknowledgement after the engine call. | Fresh (Pulsar Java client, Apache-2.0) | Testcontainers PulsarContainer |
| 8 | connector | spreadsheet | Read and write CSV and XLSX files into process variables (rows to lists of maps, typed columns, header mapping); the n8n spreadsheet-file use case. | Fresh (Apache POI, Commons CSV, Apache-2.0) | Unit tests on fixture files plus embedded engine |
| 9 | connector | transform | Transform data in service tasks with XSLT, XPath, JSONata and JSON Pointer, without a script task. | Fresh (Saxon-HE MPL-2.0, JSONata4Java Apache-2.0) | Embedded engine with fixture documents |
| 10 | connector | opensearch | Index, update, get, search and delete documents in OpenSearch or Elasticsearch from service tasks (the history-opensearch plugin only writes engine history). | Fresh (opensearch-java, Apache-2.0) | Testcontainers OpenSearch |
| 11 | plugin | template-engines | JSR 223 template engines Mustache, Velocity and Thymeleaf for script tasks, input/output mappings and connectors (core ships only FreeMarker). | Port of camunda-community-hub/camunda-7-template-engines-jsr223 (Apache-2.0, attribution) | Embedded engine, one script task per engine |
| 12 | client | java-rest | Typed Java client for the Operaton REST API (start, correlate, query, complete tasks) for applications that run beside a remote engine. Guess: lives in the Maven reactor under clients/java-rest, to be confirmed in the scaffold PR. | Port of camunda-community-hub/camunda-platform-7-rest-client-java (Apache-2.0, attribution) | Testcontainers Operaton engine per supported minor |
| 13 | connector | kubernetes-job | Run a Kubernetes Job from a service task and continue the process when it finishes (asynchronous completion with success/failure mapping, logs into a variable). | Fresh (fabric8 kubernetes-client, Apache-2.0) | Testcontainers k3s |
| 14 | connector | ssh | Run commands on remote hosts over SSH with key or password auth, host-key verification, timeout, exit code and output into variables. | Fresh (Apache MINA SSHD, Apache-2.0) | Testcontainers OpenSSH server |
| 15 | connector | tika | Detect type, extract text and metadata from Office, HTML, e-mail and other documents (the PDF connector covers PDF only). | Fresh (Apache Tika, Apache-2.0) | Fixture documents, embedded engine |
| 16 | connector | jira | Create, update, comment and transition Jira issues and search with JQL from service tasks; inbound through the webhook connector. | Fresh (Jira Cloud REST API v3) | WireMock with recorded API responses |
| 17 | connector | salesforce | Create, update, upsert, query (SOQL) and delete Salesforce records with OAuth 2.0 client credentials or JWT bearer. | Fresh (Salesforce REST API); idea from n8n (no code reuse) | WireMock with recorded API responses |
| 18 | connector | sms | Send SMS through Twilio, Vonage or a generic HTTP gateway after the engine transaction commits, with delivery-status callbacks correlated back. | Fresh; idea from n8n (no code reuse) | WireMock per provider |
| 19 | plugin | deployment-validation | Validates BPMN and DMN at deployment against configurable rules (missing history TTL, untyped scripts, async boundaries, unbounded timer cycles) and rejects or warns. | Fresh | Embedded engine, one fixture deployment per rule |
| 20 | plugin | task-events | Streams user task events (created, assigned, completed, deleted) after commit to task lists over Server-Sent Events, filtered by engine authorization. | Fresh | Embedded engine with an HTTP SSE client in the test |
| 21 | connector | stripe | Create payment intents, checkout sessions, refunds, customers and subscriptions from service tasks with idempotency keys derived from the execution; start processes and correlate messages from signed Stripe events (payment succeeded, dispute opened). | Fresh (stripe-java, MIT) | stripe-mock container (Testcontainers) and signed event fixtures |
| 22 | connector | payments | Same payment operations for Adyen, Mollie and PayPal behind one provider-neutral model (amount, currency, reference, status), with signed notification webhooks correlated back. | Fresh (Adyen Java library MIT, mollie-api-java BSD-2-Clause, PayPal REST API) | WireMock per provider, sandbox-recorded responses |
| 23 | connector | iso20022 | Generate SEPA credit transfer and direct debit files (pain.001, pain.008) and parse bank statements and notifications (camt.053, camt.054) into process variables, for reconciliation processes. | Fresh (prowide-iso20022, Apache-2.0) | Schema-validated fixture messages, embedded engine |
| 24 | connector | ebics | Upload payment files and download statements over EBICS 3.0 (the German/French/Swiss corporate banking channel), with key management and order types mapped to service tasks. | Fresh, depends on ebics-java-client (LGPL-2.1, used unmodified as a library; license-reviewer to confirm) | EBICS test server container or recorded exchanges |
| 25 | connector | fints | Retrieve balances and transactions and submit SEPA transfers over FinTS/HBCI for German banks, with a user-task step for TAN approval. | Fresh, depends on hbci4java (LGPL-2.1, used unmodified as a library; license-reviewer to confirm) | FinTS test server or recorded dialogs |
| 26 | connector | open-banking | Read accounts, balances and transactions through PSD2 aggregators (GoCardless Bank Account Data, Tink) with the consent flow as a user task and renewal before expiry. | Fresh (aggregator REST APIs) | WireMock with sandbox-recorded responses |

Not planned: Keycloak identity (exists as operaton/operaton-keycloak), REST/SOAP connectors
(in Operaton core), anything whose source license forbids reuse is only reimplemented from the
idea (n8n nodes, Camunda 8 connectors).
