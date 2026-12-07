# Extension backlog

The built extensions are listed in the [catalog in the README](../README.md#extension-catalog).
This page holds the ideas that are not built yet.

Ideas waiting for an owner. Each line says where the idea comes from and whether code can be
reused (see [licensing-and-attribution.md](conventions/licensing-and-attribution.md)). An agent or
contributor picks one, opens an issue, and removes it here with the PR that adds it to the catalog.

### Next candidates

Ordered by priority, highest first.

| Kind | Extension | What and why | Source / reuse | Test approach |
|---|---|---|---|---|
| connector | azure-service-bus | Send to Azure Service Bus queues and topics after the engine transaction commits; start processes and correlate messages from queues and subscriptions (settle only after the engine call succeeded). Completes the cloud messaging set next to SQS/SNS and Pub/Sub. | Fresh (Azure SDK for Java, MIT) | Testcontainers Service Bus emulator |
| connector | aws-lambda | Invoke AWS Lambda functions synchronously or asynchronously from service tasks, with function errors mapped to BPMN errors and the payload size checked before the call. | Fresh (AWS SDK for Java v2, Apache-2.0) | Testcontainers LocalStack |
| client | dotnet | External task client for .NET (C#) with long polling, typed variables, retries, BPMN errors and graceful shutdown; .NET is the most requested worker language missing from the client set. | Fresh; idea from camunda-worker-dotnet (MIT, attribution if code is ported) | Testcontainers for .NET with an Operaton engine container |
| connector | odata | Read, create, update and delete entities and call actions on OData v4 services (SAP S/4HANA, Dynamics 365, SharePoint lists) with $filter/$select/$expand built from bound values and server-driven paging. | Fresh (Apache Olingo, Apache-2.0) | Olingo in-process OData service or WireMock |
| plugin | audit-export | Exports the user operation log and authorization changes to a SIEM after commit (syslog RFC 5424, CEF, JSON over HTTP), with a durable cursor so nothing is lost or sent twice. | Fresh | Embedded engine with a syslog/HTTP receiver container |
| plugin | process-migration | Fluent DSL to plan, validate and run process instance migrations between versions, with variable conversion and a dry-run report. | Port of camunda-community-hub/camunda-7-migration (Apache-2.0, attribution) | Embedded engine, two deployed versions, migrated instances asserted |
| connector | servicenow | Create, update and query ServiceNow records (incidents, requests, change requests) through the Table API with OAuth 2.0 or basic auth; ITSM steps in operational processes. | Fresh (ServiceNow REST Table API) | WireMock with documented response shapes |
| connector | spreadsheet | Read and write CSV and XLSX files into process variables (rows to lists of maps, typed columns, header mapping); the n8n spreadsheet-file use case. | Fresh (Apache POI, Commons CSV, Apache-2.0) | Unit tests on fixture files plus embedded engine |
| connector | transform | Transform data in service tasks with XSLT, XPath, JSONata and JSON Pointer, without a script task. | Fresh (Saxon-HE MPL-2.0, JSONata4Java Apache-2.0) | Embedded engine with fixture documents |
| connector | dynamodb | Get, put, update (with condition expressions), delete, query and transact items in Amazon DynamoDB from service tasks; conditional writes give idempotent steps. | Fresh (AWS SDK for Java v2, Apache-2.0) | Testcontainers LocalStack or DynamoDB Local |
| plugin | template-engines | JSR 223 template engines Mustache, Velocity and Thymeleaf for script tasks, input/output mappings and connectors (core ships only FreeMarker). | Port of camunda-community-hub/camunda-7-template-engines-jsr223 (Apache-2.0, attribution) | Embedded engine, one script task per engine |
| client | java-rest | Typed Java client for the Operaton REST API (start, correlate, query, complete tasks) for applications that run beside a remote engine. Guess: lives in the Maven reactor under clients/java-rest, to be confirmed in the scaffold PR. | Port of camunda-community-hub/camunda-platform-7-rest-client-java (Apache-2.0, attribution) | Testcontainers Operaton engine per supported minor |
| connector | kubernetes-job | Run a Kubernetes Job from a service task and continue the process when it finishes (asynchronous completion with success/failure mapping, logs into a variable). | Fresh (fabric8 kubernetes-client, Apache-2.0) | Testcontainers k3s |
| connector | ssh | Run commands on remote hosts over SSH with key or password auth, host-key verification, timeout, exit code and output into variables. | Fresh (Apache MINA SSHD, Apache-2.0) | Testcontainers OpenSSH server |
| connector | tika | Detect type, extract text and metadata from Office, HTML, e-mail and other documents (the PDF connector covers PDF only). | Fresh (Apache Tika, Apache-2.0) | Fixture documents, embedded engine |
| connector | esign | Send documents for e-signature with DocuSign (envelopes, recipients, templates) and correlate the signed/declined/voided events back into the process. | Fresh (DocuSign eSignature REST API) | WireMock and signed Connect event fixtures |
| connector | salesforce | Create, update, upsert, query (SOQL) and delete Salesforce records with OAuth 2.0 client credentials or JWT bearer. | Fresh (Salesforce REST API); idea from n8n (no code reuse) | WireMock with recorded API responses |
| connector | sms | Send SMS through Twilio, Vonage or a generic HTTP gateway after the engine transaction commits, with delivery-status callbacks correlated back. | Fresh; idea from n8n (no code reuse) | WireMock per provider |
| connector | push-notifications | Send mobile push notifications through Firebase Cloud Messaging (HTTP v1, service-account OAuth) and Apple Push Notification service (token auth), with invalid-token results returned to the process. | Fresh (FCM HTTP v1 and APNs REST APIs) | WireMock per provider |
| plugin | task-events | Streams user task events (created, assigned, completed, deleted) after commit to task lists over Server-Sent Events, filtered by engine authorization. | Fresh | Embedded engine with an HTTP SSE client in the test |
| connector | stripe | Create payment intents, checkout sessions, refunds, customers and subscriptions from service tasks with idempotency keys derived from the execution; start processes and correlate messages from signed Stripe events (payment succeeded, dispute opened). | Fresh (stripe-java, MIT) | stripe-mock container (Testcontainers) and signed event fixtures |
| connector | payments | Same payment operations for Adyen, Mollie and PayPal behind one provider-neutral model (amount, currency, reference, status), with signed notification webhooks correlated back. | Fresh (Adyen Java library MIT, mollie-api-java BSD-2-Clause, PayPal REST API) | WireMock per provider, sandbox-recorded responses |
| connector | iso20022 | Generate SEPA credit transfer and direct debit files (pain.001, pain.008) and parse bank statements and notifications (camt.053, camt.054) into process variables, for reconciliation processes. | Fresh (prowide-iso20022, Apache-2.0) | Schema-validated fixture messages, embedded engine |
| connector | ebics | Upload payment files and download statements over EBICS 3.0 (the German/French/Swiss corporate banking channel), with key management and order types mapped to service tasks. | Fresh, depends on ebics-java-client (LGPL-2.1, used unmodified as a library; license-reviewer to confirm) | EBICS test server container or recorded exchanges |
| connector | fints | Retrieve balances and transactions and submit SEPA transfers over FinTS/HBCI for German banks, with a user-task step for TAN approval. | Fresh, depends on hbci4java (LGPL-2.1, used unmodified as a library; license-reviewer to confirm) | FinTS test server or recorded dialogs |
| connector | open-banking | Read accounts, balances and transactions through PSD2 aggregators (GoCardless Bank Account Data, Tink) with the consent flow as a user task and renewal before expiry. | Fresh (aggregator REST APIs) | WireMock with sandbox-recorded responses |

Not planned: Keycloak identity (exists as operaton/operaton-keycloak), REST/SOAP connectors
(in Operaton core), anything whose source license forbids reuse is only reimplemented from the
idea (n8n nodes, Camunda 8 connectors).
