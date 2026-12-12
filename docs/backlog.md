# Extension backlog

The built extensions are listed in the [catalog in the README](../README.md#extension-catalog).
This page holds the ideas that are not built yet.

Ideas waiting for an owner. Each line says where the idea comes from and whether code can be
reused (see [licensing-and-attribution.md](conventions/licensing-and-attribution.md)). An agent or
contributor picks one, makes sure it has an issue (below), and removes it here with the PR that adds it to the catalog.

**Every backlog item is an issue.** The issue is created with the form
[`new-extension.yml`](../.github/ISSUE_TEMPLATE/new-extension.yml) ("Extension request"), which asks
for kind, name, purpose, target system, BPMN scenario, operations, configuration, prior art and
license, and the Operaton minors, and carries the acceptance criteria of the
[extension guidelines](conventions/extension-guidelines.md#definition-of-done). The table below is
the ranked shortlist; a row that becomes work gets an issue first, the PR links it (`Closes #<n>`)
and removes the row. The extension is built to
[extension-guidelines.md](conventions/extension-guidelines.md) and reviewed with
[`/review-extension`](../.claude/skills/review-extension/SKILL.md).

### Next candidates

Ordered by priority, highest first.

| Kind | Extension | What and why | Source / reuse | Test approach |
|---|---|---|---|---|
| connector | transform | Transform data in service tasks with XSLT, XPath, JSONata and JSON Pointer, without a script task. | Fresh (Saxon-HE MPL-2.0, JSONata4Java Apache-2.0) | Embedded engine with fixture documents |
| connector | dynamodb | Get, put, update (with condition expressions), delete, query and transact items in Amazon DynamoDB from service tasks; conditional writes give idempotent steps. | Fresh (AWS SDK for Java v2, Apache-2.0) | Testcontainers LocalStack or DynamoDB Local |
| plugin | template-engines | JSR 223 template engines Mustache, Velocity and Thymeleaf for script tasks, input/output mappings and connectors (core ships only FreeMarker). | Port of camunda-community-hub/camunda-7-template-engines-jsr223 (Apache-2.0, attribution) | Embedded engine, one script task per engine |
| client | java-rest | Typed Java client for the Operaton REST API (start, correlate, query, complete tasks) for applications that run beside a remote engine. Guess: lives in the Maven reactor under clients/java-rest, to be confirmed in the scaffold PR. | Port of camunda-community-hub/camunda-platform-7-rest-client-java (Apache-2.0, attribution) | Testcontainers Operaton engine per supported minor |
| connector | kubernetes-job | Run a Kubernetes Job from a service task and continue the process when it finishes (asynchronous completion with success/failure mapping, logs into a variable). | Fresh (fabric8 kubernetes-client, Apache-2.0) | Testcontainers k3s |
| connector | tika | Detect type, extract text and metadata from Office, HTML, e-mail and other documents (the PDF connector covers PDF only). | Fresh (Apache Tika, Apache-2.0) | Fixture documents, embedded engine |
| connector | esign | Send documents for e-signature with DocuSign (envelopes, recipients, templates) and correlate the signed/declined/voided events back into the process. | Fresh (DocuSign eSignature REST API) | WireMock and signed Connect event fixtures |
| connector | push-notifications | Send mobile push notifications through Firebase Cloud Messaging (HTTP v1, service-account OAuth) and Apple Push Notification service (token auth), with invalid-token results returned to the process. | Fresh (FCM HTTP v1 and APNs REST APIs) | WireMock per provider |
| plugin | task-events | Streams user task events (created, assigned, completed, deleted) after commit to task lists over Server-Sent Events, filtered by engine authorization. | Fresh | Embedded engine with an HTTP SSE client in the test |
| connector | payments | Same payment operations for Adyen, Mollie and PayPal behind one provider-neutral model (amount, currency, reference, status), with signed notification webhooks correlated back. | Fresh (Adyen Java library MIT, mollie-api-java BSD-2-Clause, PayPal REST API) | WireMock per provider, sandbox-recorded responses |
| connector | iso20022 | Generate SEPA credit transfer and direct debit files (pain.001, pain.008) and parse bank statements and notifications (camt.053, camt.054) into process variables, for reconciliation processes. | Fresh (prowide-iso20022, Apache-2.0) | Schema-validated fixture messages, embedded engine |
| connector | ebics | Upload payment files and download statements over EBICS 3.0 (the German/French/Swiss corporate banking channel), with key management and order types mapped to service tasks. | Fresh, depends on ebics-java-client (LGPL-2.1, used unmodified as a library; license-reviewer to confirm) | EBICS test server container or recorded exchanges |
| connector | fints | Retrieve balances and transactions and submit SEPA transfers over FinTS/HBCI for German banks, with a user-task step for TAN approval. | Fresh, depends on hbci4java (LGPL-2.1, used unmodified as a library; license-reviewer to confirm) | FinTS test server or recorded dialogs |
| connector | stripe-billing | Extend the Stripe connector with what it leaves out by decision: subscriptions (create, update, cancel), capture and cancel of payment intents, and payouts, with the same job-derived idempotency keys. | Extension of connectors/stripe (fresh, Stripe REST API) | stripe-mock container (Testcontainers) and WireMock |
| connector | open-banking | Read accounts, balances and transactions through PSD2 aggregators (GoCardless Bank Account Data, Tink) with the consent flow as a user task and renewal before expiry. | Fresh (aggregator REST APIs) | WireMock with sandbox-recorded responses |

Not planned: Keycloak identity (exists as operaton/operaton-keycloak), REST/SOAP connectors
(in Operaton core), anything whose source license forbids reuse is only reimplemented from the
idea (n8n nodes, Camunda 8 connectors).
