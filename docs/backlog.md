# Extension backlog

The built extensions are listed in the [catalog in the README](../README.md#extension-catalog).
This page holds the ideas that are not built yet.

Ideas waiting for an owner. Each line says where the idea comes from and whether code can be
reused (see [licensing-and-attribution.md](conventions/licensing-and-attribution.md)). An agent or
contributor picks one, opens an issue, and moves it to the tables above with the PR.

### Next candidates

| Kind | Extension | Source / reuse |
|---|---|---|
| connector | `a2a` (Agent2Agent protocol) | idea from operaton/operaton#3480: fresh |
| connector | `camel` | camunda-platform-7-camel (Apache-2.0): port |
| plugin | `graphql-api` | camunda-platform-7-graphql (Apache-2.0): port |
| plugin | `dmn-xlsx` (DMN from spreadsheets) | camunda-dmn-xlsx (Apache-2.0): port |
| plugin | `scenario-testing` | camunda-platform-scenario (Apache-2.0): port |
| plugin | `mockito-helpers` | holunda-io c7-mockito (Apache-2.0): port |
| plugin | `correlation-inbox` (message inbox/outbox) | idea from holunda camunda-bpm-correlate |
| plugin | `history-archive-s3` | fresh |
| connector | `redis`, `mongodb`, `jms`, `aws-lambda` | fresh |
| connector | `msgraph` (Outlook, SharePoint, Teams), `google-workspace` (Sheets, Drive) | fresh |
| connector | `pdf` (templated documents), `cloudevents` | fresh |
| connector | `vector-store` (knowledge ingestion) | cibseven `KnowledgeIngestor` (Apache-2.0) |
| plugin | `grpc-external-tasks` | camunda-platform-7-grpc-external-task (Apache-2.0): port |

Not planned: Keycloak identity (exists as operaton/operaton-keycloak), REST/SOAP connectors
(in Operaton core), anything whose source license forbids reuse is only reimplemented from the
idea (n8n nodes, Camunda 8 connectors).
