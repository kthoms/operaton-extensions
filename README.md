<div align="center">

# Operaton Extensions

**Plugins, connectors and clients for the [Operaton](https://operaton.org) BPMN engine.**

Connect your processes to Kafka, S3, LLMs, mail and databases, see them in OpenTelemetry and
Micrometer, encrypt their variables, and work on external tasks from TypeScript, Python, Go or
Rust: tested against every supported Operaton version, documented, and released one by one.

[![Build](https://github.com/kthoms/operaton-extensions/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/kthoms/operaton-extensions/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
[![Operaton](https://img.shields.io/badge/Operaton-2.0%20%7C%202.1%20%7C%202.2-orange.svg)](docs/conventions/compatibility.md)
[![Java](https://img.shields.io/badge/Java-17%2B-blue.svg)](docs/conventions/module-structure.md)

[Catalog](#extension-catalog) · [Quick start](#quick-start) · [Why this repository](#why-this-repository) · [Contributing](#contributing)

</div>

---

> **Is there an extension for …?** Look below. If the answer is no, it might be on the
> [backlog](docs/backlog.md), or [open an issue](https://github.com/kthoms/operaton-extensions/issues/new)
> and propose it.

## Extension catalog

<!-- catalog:summary:begin -->
**30 plugins · 87 connectors · 13 clients** for Operaton 2.0, 2.1, 2.2 (REST API clients from 1.0), each tested against every Operaton minor it supports.
<!-- catalog:summary:end -->

- **Plugins** extend the engine itself: history, metrics, tracing, identity, security, testing.
- **Connectors** integrate external systems for use from BPMN: service tasks, delegates, and
  inbound triggers that start processes or correlate messages.
- **Clients** are external task clients for languages other than Java, and clients of the whole REST API.

Every entry links to its README: when to use it, how to install it, how to use it, and a runnable
example. The Status column shows the latest released version, with " - Incubating" while it is
below 1.0 (and " - Deprecated" for a deprecated extension); an extension that has not been released
yet shows its status, "Incubating".

> **Incubating extensions are waiting for feedback from adopters.** Tried one? Tell us how it went
> in the [discussions](https://github.com/kthoms/operaton-extensions/discussions),
> [file an issue](https://github.com/kthoms/operaton-extensions/issues/new) or provide a pull
> request. Once an extension is proven, it will be released.

### 🔌 Connectors

<!-- catalog:connectors:begin -->
| Extension | What it does | Operaton | Status |
|---|---|---|---|
| [Agent2Agent (A2A)](connectors/a2a/README.md) | Calls remote agents over the Agent2Agent (A2A) protocol from BPMN service tasks and exposes selected processes as A2A agents. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [AI LLM connector](connectors/ai-llm/README.md) | Calls large language models from BPMN processes - prompts, schema-validated structured extraction and a bounded tool-calling agent, built on LangChain4j. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Airtable connector](connectors/airtable/README.md) | Creates, reads, updates, upserts, deletes and lists Airtable records from BPMN service tasks, with a personal access token and rate-limit aware retries. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Amazon EventBridge connector](connectors/aws-eventbridge/README.md) | Puts events on Amazon EventBridge buses from BPMN after the engine transaction commits and schedules one-off EventBridge Scheduler invocations. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Amazon Kinesis connector](connectors/aws-kinesis/README.md) | Puts records to Amazon Kinesis Data Streams from BPMN after the engine transaction commits and starts processes or correlates messages from stream records. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [AMQP connector](connectors/amqp/README.md) | Publish to and consume from RabbitMQ (AMQP 0-9-1) in Operaton processes: publish with confirms after the engine transaction commits, start processes and correlate messages from queues with acknowledgement only after the engine call succeeded. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Apache Camel connector](connectors/camel/README.md) | Connect Apache Camel to Operaton processes: send process variables to any Camel endpoint from a service task, and start processes, correlate messages, signal and work external tasks from Camel routes with the operaton-bpm component. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Apache Cassandra connector](connectors/cassandra/README.md) | Run parameterised CQL statements, lightweight transactions and batches against Apache Cassandra from BPMN processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Apache CouchDB connector](connectors/couchdb/README.md) | Create, read, update, delete and query (Mango and views) documents in Apache CouchDB from BPMN service tasks, with revision conflicts mapped to BPMN errors. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Apache Pulsar connector](connectors/pulsar/README.md) | Produce to Apache Pulsar topics from BPMN after the engine transaction commits, and start processes or correlate messages from Pulsar subscriptions, acknowledging a message only after the engine call succeeded. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Apache Solr](connectors/solr/README.md) | Index, atomically update, delete and query documents in Apache Solr collections from BPMN service tasks, with query results and facets mapped to process variables. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Apache Tika connector](connectors/tika/README.md) | Detect the media type of documents and extract their text, metadata and language with Apache Tika in service tasks. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Archive (ZIP, TAR, GZIP)](connectors/archive/README.md) | Create, extract and list ZIP, TAR and GZIP archives of file variables in service tasks, with limits against path traversal and decompression bombs. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [AWS DynamoDB Connector](connectors/aws-dynamodb/README.md) | Read, write, update, query and delete Amazon DynamoDB items from BPMN processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [AWS Lambda connector](connectors/aws-lambda/README.md) | Invokes AWS Lambda functions synchronously or asynchronously from BPMN, maps function errors to BPMN errors and checks the payload size before the call. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [AWS SQS and SNS connector](connectors/aws-sqs-sns/README.md) | Send to Amazon SQS and publish to SNS from BPMN after the engine transaction commits, and start processes or correlate messages from SQS queues. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Azure Blob Storage connector](connectors/azure-blob/README.md) | Upload, download, list, copy, delete and create SAS URLs for blobs on Azure Blob Storage from BPMN processes. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Azure Event Hubs connector](connectors/azure-eventhubs/README.md) | Send events to Azure Event Hubs from BPMN after the engine transaction commits, and start processes or correlate messages from event hubs with checkpoints taken only after the engine committed. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Azure Queue Storage connector](connectors/azure-storage-queue/README.md) | Sends messages to Azure Queue Storage after the engine transaction commits and starts processes or correlates messages from queue messages. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Azure Service Bus connector](connectors/azure-service-bus/README.md) | Send to Azure Service Bus queues and topics from BPMN after the engine transaction commits, and start processes or correlate messages from queues and topic subscriptions. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Barcode and QR Code](connectors/barcode/README.md) | Generate QR codes and 1D/2D barcodes as PNG or SVG images and decode barcodes from scanned images in service tasks. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [BigQuery Connector](connectors/bigquery/README.md) | Runs parameterised BigQuery queries, streams rows into tables and starts load jobs from Cloud Storage from BPMN processes, with row, byte and cost caps. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Chat Connector](connectors/chat/README.md) | Sends messages from BPMN processes to Slack, Microsoft Teams, Mattermost and generic JSON webhooks. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [CloudEvents connector](connectors/cloudevents/README.md) | Emits CloudEvents 1.0 over HTTP (binary or structured mode) from BPMN after the engine transaction commits, and starts processes or correlates messages from CloudEvents received over HTTP, matched by event type and subject, with idempotency on the event id. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Confluence connector](connectors/confluence/README.md) | Creates, reads, updates and searches Confluence pages, adds comments and attachments from BPMN processes (Confluence Cloud and Data Center). | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Data Transform Connector](connectors/data-transform/README.md) | Evaluate JSONata, XSLT, XPath and JSON Pointer expressions on JSON and XML process data in service tasks, with secure XML processing and limits on time, depth and size. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [DocuSign connector](connectors/docusign/README.md) | Sends documents for e-signature through DocuSign from BPMN processes: creates envelopes from templates, reads their status, downloads the signed PDF, voids envelopes and correlates DocuSign Connect callbacks (completed, declined, voided) back to the waiting process. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [E-Invoice connector](connectors/e-invoice/README.md) | Read, create and validate ZUGFeRD, Factur-X and XRechnung electronic invoices (EN 16931) from BPMN processes: parse a PDF or XML invoice into a map, create XRechnung XML or a ZUGFeRD PDF/A-3 from data, and check an invoice against the EN 16931 and XRechnung rules. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [EDI connector](connectors/edi/README.md) | Parse and write UN/EDIFACT and ANSI X12 interchanges to and from maps in BPMN service tasks, validate them against their envelope and an optional schema, and generate CONTRL and 997 acknowledgements. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Elasticsearch connector](connectors/elasticsearch/README.md) | Index, get, update, delete, search and bulk-index documents in Elasticsearch from BPMN service tasks, with query results mapped to process variables. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [FTP Connector](connectors/ftp/README.md) | Transfers, lists, renames and deletes files on FTP and FTPS servers from BPMN processes and starts or correlates processes from files that arrive on a server. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Git Connector](connectors/git/README.md) | Clones, pulls, reads, writes, commits, tags and pushes Git repositories from BPMN processes, with named repositories, bounded workspaces and mandatory SSH host key verification. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [GitHub connector](connectors/github/README.md) | Creates and updates GitHub issues, comments, labels and pull requests, reads pull request and commit status, dispatches workflows and creates releases from BPMN processes. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [GitLab connector](connectors/gitlab/README.md) | Creates and updates GitLab issues, adds comments, creates merge requests and runs pipelines, optionally waiting for the result, from BPMN processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Google Cloud Pub/Sub connector](connectors/gcp-pubsub/README.md) | Publish to Google Cloud Pub/Sub topics from BPMN after the engine transaction commits, and start processes or correlate messages from pull subscriptions. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Google Cloud Storage Connector](connectors/gcs/README.md) | Uploads, downloads, lists, copies and deletes objects and creates signed URLs on Google Cloud Storage from BPMN processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Google Workspace connector](connectors/google-workspace/README.md) | Reads and writes Google Sheets, manages Google Drive files and sends Gmail from BPMN service tasks, with a service account. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [GraphQL connector](connectors/graphql/README.md) | Sends GraphQL queries and mutations with variables to GraphQL endpoints from BPMN service tasks, maps the data to process variables with JSON pointers and turns GraphQL errors, partial data included, into BPMN errors. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [HashiCorp Vault](connectors/vault/README.md) | Encrypts, decrypts and signs data with HashiCorp Vault Transit and reads and writes KV v2 secrets from BPMN, with no plaintext in history. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [HubSpot connector](connectors/hubspot/README.md) | Creates, updates, upserts, reads and searches HubSpot CRM objects (contacts, companies, deals) and associates them from BPMN service tasks, with a private-app access token and rate-limit aware retries. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [iCalendar connector](connectors/ical/README.md) | Create and parse iCalendar (RFC 5545) events and invitations, expand recurrences, compute free and busy times and fetch calendars from URLs or CalDAV servers in BPMN processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [InfluxDB connector](connectors/influxdb/README.md) | Write points, run Flux queries and delete data in InfluxDB 2.x from BPMN processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [ISO 20022 connector](connectors/iso20022/README.md) | Generate SEPA credit transfer and direct debit files (pain.001, pain.008) and parse bank statements and notifications (camt.053, camt.054) into process variables, for payment-run and reconciliation processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [JDBC connector](connectors/jdbc/README.md) | Run parameterised SQL queries and updates against relational databases from BPMN processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Jira connector](connectors/jira/README.md) | Creates, reads, updates, searches, transitions, comments on and assigns Jira issues (Jira Cloud and Data Center) from BPMN processes. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [JMS connector](connectors/jms/README.md) | Jakarta Messaging (JMS 3.x) for Operaton processes, independent of the broker: send to queues and topics after the engine transaction committed, request/reply over a temporary queue, and listeners that start processes or correlate messages and commit the JMS session only after the engine call succeeded. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [JSON Web Token connector](connectors/jwt/README.md) | Signs, verifies, encrypts and decrypts JSON Web Tokens (JWS and JWE) in BPMN service tasks with named keys from configuration or a JWKS endpoint, and decodes tokens without verification, flagged as unverified. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Kafka connector](connectors/kafka/README.md) | Produce to and consume from Apache Kafka in Operaton processes: send records after the engine transaction commits, start processes and correlate messages from records. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Keycloak Admin connector](connectors/keycloak-admin/README.md) | Creates, updates, disables, deletes and finds Keycloak users, manages their group memberships and realm and client roles, sends required-action emails and logs out their sessions through the Keycloak Admin REST API from BPMN service tasks. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Kubernetes Job](connectors/kubernetes-job/README.md) | Runs a Kubernetes Job from a BPMN service task and continues the process when it finishes, with success and failure mapping, a bounded log tail and cleanup. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [LDAP connector](connectors/ldap/README.md) | Search, read, add, modify, delete and authenticate entries in an LDAP directory from BPMN service tasks. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Mail connector](connectors/mail/README.md) | Sends, polls and deletes mail over SMTP/IMAP from BPMN, and starts or correlates processes from incoming mail. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Microsoft Graph connector](connectors/msgraph/README.md) | Sends Outlook mail, transfers SharePoint and OneDrive files, posts Teams messages and creates Planner and To Do tasks through Microsoft Graph from BPMN processes. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Model Context Protocol (MCP)](connectors/mcp/README.md) | Calls tools, resources and prompts of remote MCP servers from BPMN service tasks and exposes selected processes as MCP tools. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [MongoDB connector](connectors/mongodb/README.md) | Run find, insert, update, delete, aggregate and count operations against MongoDB from BPMN processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [MQTT connector](connectors/mqtt/README.md) | Publishes MQTT messages (3.1.1 and 5, QoS 0, 1 and 2) from processes after the engine transaction committed, and starts processes or correlates messages from subscribed topics, acknowledging a message only after the engine call succeeded. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [n8n connector](connectors/n8n/README.md) | Triggers n8n workflows from BPMN through their webhooks, reads execution status and data from the n8n public API, and receives signed callbacks that start a process or correlate a message. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [NATS connector](connectors/nats/README.md) | Publishes to NATS subjects and JetStream streams after the engine transaction committed (JetStream publish with acknowledgement), requests and awaits replies, and starts processes or correlates messages from JetStream durable consumers, acknowledging only after the engine call succeeded. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Neo4j connector](connectors/neo4j/README.md) | Run parameterised Cypher reads, writes and single-value queries against Neo4j from BPMN service tasks. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Notion connector](connectors/notion/README.md) | Creates and updates Notion pages, queries databases and appends blocks from BPMN processes through the Notion API, with an integration token, rate-limit handling and a pinned API version. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [OData connector](connectors/odata/README.md) | Reads, creates, updates and deletes entities and calls actions and functions of OData v4 services (SAP S/4HANA, Dynamics 365, SharePoint lists) from BPMN service tasks, with filter values bound as literals and server-driven paging. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Open Banking connector](connectors/open-banking/README.md) | Reads bank accounts, balances and transactions through the PSD2 aggregators GoCardless Bank Account Data and Tink from BPMN processes, with the end user consent flow as a user task. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [OpenSearch connector](connectors/opensearch/README.md) | Index, get, update, delete, search and bulk-index documents in OpenSearch from BPMN service tasks, with query results mapped to process variables. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [PagerDuty connector](connectors/pagerduty/README.md) | Triggers, acknowledges and resolves PagerDuty incidents and sends change events from BPMN processes through the PagerDuty Events API v2. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Payments connector](connectors/payments/README.md) | Creates, reads, captures, cancels and refunds payments at Adyen, Mollie and PayPal from BPMN processes behind one provider-neutral model, and correlates their signed payment notifications back to the process. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [PDF connector](connectors/pdf/README.md) | Generate PDF documents from templates and process variables, extract text from PDFs and merge PDFs in service tasks. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Push notifications connector](connectors/push-notifications/README.md) | Sends mobile push notifications through Firebase Cloud Messaging and the Apple Push Notification service from BPMN and returns the tokens a provider reports as invalid to the process. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Redis connector](connectors/redis/README.md) | Use Redis from Operaton processes: key/value, hash, list, pub/sub, stream and distributed lock operations in service tasks, and start processes or correlate messages from Redis Streams. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [RSS and Atom Feeds](connectors/rss/README.md) | Fetch RSS and Atom feeds in BPMN processes and return the entries newer than a marker, with conditional GET, size and entry caps, an allow-list of hosts and XXE-safe parsing. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [S3 Connector](connectors/s3/README.md) | Store, fetch, list, copy, delete and presign objects on S3-compatible storage from BPMN processes. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Salesforce connector](connectors/salesforce/README.md) | Creates, updates, upserts, reads, queries and deletes Salesforce records from BPMN service tasks, authenticating with OAuth 2.0 client credentials or the JWT bearer flow. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [ServiceNow connector](connectors/servicenow/README.md) | Creates, reads, updates, deletes and queries ServiceNow records (incidents, requests, change requests) through the Table API from BPMN processes, with basic authentication or OAuth 2.0. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [SFTP Connector](connectors/sftp/README.md) | Transfer, list, move and delete files on SFTP servers from BPMN processes and start processes from files that arrive on a server. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Shopify connector](connectors/shopify/README.md) | Reads and updates Shopify orders, products, customers and inventory through the Admin GraphQL API from BPMN service tasks, creates fulfillments and verifies webhook HMAC signatures. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [SMB Connector](connectors/smb/README.md) | Read, write, list, move and delete files on SMB network shares from BPMN processes and start processes from files that arrive on a share. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [SMS connector](connectors/sms/README.md) | Sends SMS from BPMN through Twilio, Vonage or a generic HTTP gateway after the engine transaction commits and correlates delivery-status callbacks back into the process. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Spreadsheet connector](connectors/spreadsheet/README.md) | Read CSV and XLSX files into lists of maps and write them back in service tasks, with typed columns, header mapping and limits against hostile files. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [SSH Connector](connectors/ssh/README.md) | Run commands on remote hosts over SSH from BPMN processes, with verified host keys, timeouts, and the exit code, stdout and stderr as process variables. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Stripe Billing connector](connectors/stripe-billing/README.md) | Calls the Stripe API from BPMN processes: subscriptions (create, update, cancel), payment intent capture and cancel, and payouts, with idempotency keys derived from the job, so a job retry repeats a write with the same key. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Stripe connector](connectors/stripe/README.md) | Calls the Stripe API from BPMN processes: customers, payment intents, refunds, charges, invoices and checkout sessions, with idempotency keys derived from the process so a job retry never charges twice. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Telegram connector](connectors/telegram/README.md) | Sends Telegram messages, files and inline keyboards from BPMN and starts processes or correlates messages from bot updates (long polling or webhook). | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Twilio connector](connectors/twilio/README.md) | Sends SMS, MMS and WhatsApp messages, runs Verify one-time-code checks and fetches message status through the Twilio REST API from BPMN service tasks. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Vector Store connector](connectors/vector-store/README.md) | Ingests documents into a vector store and retrieves the most similar chunks from BPMN service tasks - chunking, embedding, similarity search with metadata filter and delete by document - on pgvector or in memory, built on LangChain4j. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [WebDAV Connector](connectors/webdav/README.md) | Uploads, downloads, lists, moves, copies and deletes files on WebDAV servers from BPMN processes and starts processes from files that arrive in a folder. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Webhook connector](connectors/webhook/README.md) | Starts Operaton processes and correlates messages from signed inbound HTTP webhooks (GitHub, Stripe and any other sender), with HMAC and token verification and idempotent delivery. | 2.0, 2.1, 2.2 | 0.1.1 - Incubating |
| [WhatsApp Business connector](connectors/whatsapp-business/README.md) | Sends WhatsApp Business template and text messages from BPMN and correlates customer replies and delivery status updates from the Meta webhook to waiting process instances. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Zendesk connector](connectors/zendesk/README.md) | Creates, reads, updates and searches Zendesk tickets and adds public or internal comments from BPMN processes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
<!-- catalog:connectors:end -->

### 🧩 Plugins

<!-- catalog:plugins:begin -->
| Extension | What it does | Operaton | Status |
|---|---|---|---|
| [Audit Export Plugin](plugins/audit-export/README.md) | Exports the user operation log, authorization changes included, to a SIEM as syslog RFC 5424, CEF or JSON over HTTP; at least once with a dedupe key, acknowledged end to end only over HTTP. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [BPMN Lint Plugin](plugins/bpmn-lint/README.md) | Validates BPMN models at deployment time against configurable lint rules and rejects or warns with a precise report, also usable standalone. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Bridge for Camunda 7 extensions](plugins/camunda-bridge/README.md) | Verified with the listed Camunda 7 Community Hub extensions (keycloak, mail, mockito, process-test-coverage, custom-batch-core, bpmn-driven-testing, bpm-data; except camunda-bpm-mail-core-jakarta, camunda-platform-7-keycloak-jwt and camunda-platform-7-custom-batch-spring): runs them unchanged on Operaton 2.0, 2.1 and 2.2. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Bridge for CIB seven extensions](plugins/cibseven-bridge/README.md) | Compatible with all Java extensions of the CIB seven Community Hub (except the engine API artifacts cibseven-bpm-engine-api and cibseven-dmn-engine-api): runs them unchanged on Operaton 2.0, 2.1 and 2.2. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Bridge for Fluxnova extensions](plugins/fluxnova-bridge/README.md) | Verified with the listed FINOS Fluxnova extensions (AI plugins, the testing family; except fluxnova-backward-compatibility-plugin, fluxnova-dmn-junit5, fluxnova-engine-plugin-connect, fluxnova-engine-plugin-spin and the superseded fluxnova-bpm-testing:1.0.1): runs them unchanged on Operaton 2.0, 2.1 and 2.2. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Business Calendar Plugin](plugins/business-calendar/README.md) | Makes ISO 8601 durations of Operaton timers and task due dates count working time, with holidays, split shifts and time zones. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Correlation Inbox](plugins/correlation-inbox/README.md) | Persistent correlation inbox for Operaton: messages that arrive before the process waits for them are stored in the engine database and delivered by the job executor with retry, backoff, expiry and idempotency. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Custom Batch Plugin](plugins/custom-batch/README.md) | Framework for custom batch operations on the Operaton engine: typed batch job handlers, a builder, progress tracking, failure handling and cleanup. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [DMN from Excel](plugins/dmn-xlsx/README.md) | Converts Excel sheets into DMN decision tables, at deployment time in the engine or standalone. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Feature flags plugin](plugins/feature-flags/README.md) | Adds a flag() expression function backed by OpenFeature so process models can branch on feature flags. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [GraphQL API](plugins/graphql-api/README.md) | Exposes the Operaton engine as a GraphQL API with queries, mutations and engine authorization. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [gRPC External Tasks Plugin](plugins/grpc-external-tasks/README.md) | Serves Operaton external tasks over gRPC, with long polling, typed variables, TLS and engine authorization. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Health Probes](plugins/health-probes/README.md) | Reports job executor, database, deployment and failed-job health for liveness and readiness probes. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [History Archive S3 Plugin](plugins/history-archive-s3/README.md) | Archives the history of finished process instances as JSON documents on S3-compatible storage, so the engine database can be cleaned while the history stays retrievable. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [History Kafka Plugin](plugins/history-kafka/README.md) | Publishes Operaton history events to Apache Kafka after the engine transaction commits. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [History OpenSearch Plugin](plugins/history-opensearch/README.md) | Indexes Operaton history as current-state documents into OpenSearch after the engine transaction commits. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Idempotent Start](plugins/idempotent-start/README.md) | Rejects a second start of a process with the same business key, or returns the instance that already runs, atomically under concurrent starts. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Identity SCIM Plugin](plugins/identity-scim/README.md) | Resolves Operaton users, groups and group membership from a SCIM 2.0 server (Microsoft Entra ID, Okta, Keycloak and others) as a read-only identity provider. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Incident Notifier Plugin](plugins/incident-notifier/README.md) | Notifies operators about Operaton incidents by mail, webhook, Slack and Microsoft Teams with throttling. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
| [Micrometer Metrics Plugin](plugins/micrometer-metrics/README.md) | Exposes Operaton engine metrics, job backlog, incidents and process instance counters through Micrometer. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Mockito Helpers](plugins/mockito-helpers/README.md) | Registers Mockito mocks of delegates, listeners, call activities and fluent query results in the Operaton test expression resolver, so BPMN process tests run without the real services. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [OpenTelemetry Tracing](plugins/opentelemetry-tracing/README.md) | Creates OpenTelemetry spans for process instances, activities, jobs and external tasks and propagates the trace context through the process instance. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Process Migration Plugin](plugins/process-migration/README.md) | Plans, validates and runs process instance migrations between process definition versions, with variable conversion and a dry-run report. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Process Test Coverage](plugins/process-test-coverage/README.md) | Measures which BPMN flow nodes and sequence flows your process tests execute, asserts a minimum coverage and writes an HTML and JSON report. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Scenario Testing](plugins/scenario-testing/README.md) | Runs a process from start to end against scenarios that define how each wait state behaves, then asserts the path taken, including deferred actions and time jumps. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Secrets Provider](plugins/secrets-provider/README.md) | Resolves secrets in engine expressions with a secret() function backed by environment variables, a mounted secrets directory or HashiCorp Vault, and keeps their values out of variables and history. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [SLA Deadlines](plugins/sla-deadlines/README.md) | Declares SLAs on processes and user tasks as extension properties and reports breaches as log events, listener callbacks and Micrometer counters. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Template Engines](plugins/template-engines/README.md) | Adds the JSR 223 template engines Mustache, Velocity and Thymeleaf to the Operaton engine for script tasks, input/output mappings and connector inputs. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Typed Variables](plugins/typed-variables/README.md) | Declares process variable names and types once and gives delegates, listeners, external task workers and tests type-safe access to them. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Variable Encryption Plugin](plugins/variable-encryption/README.md) | Encrypts selected process variables at rest with AES-256-GCM, transparently to the engine API, including their history. | 2.0, 2.1, 2.2 | 0.2.0 - Incubating |
<!-- catalog:plugins:end -->

### 🌐 Clients

<!-- catalog:clients:begin -->
| Language | Package | What it does | Operaton | Status |
|---|---|---|---|---|
| [TypeScript / JavaScript](clients/js/README.md) | `@kthoms/operaton-external-task-client` (npm) | External task client for Operaton in TypeScript for Node.js 22+ with long polling, typed variables and graceful shutdown. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Python](clients/python/README.md) | `operaton-external-task-client` (PyPI) | External task client for Operaton in Python (PyPI operaton-external-task-client) with sync and asyncio workers, typed variables, filters, retries, BPMN errors and back-off. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Go](clients/go/README.md) | `github.com/kthoms/operaton-extensions/clients/go` | External task client for Operaton in Go - long-polling fetch-and-lock, typed variables, retries and BPMN errors, graceful shutdown, standard library only. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Rust](clients/rust/README.md) | `operaton-external-task-client` (crates.io) | Async external task client for Operaton in Rust (crates.io operaton-external-task-client) on tokio and reqwest, with typed variables, filters, retries, BPMN errors, back-off and graceful shutdown. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [C# / .NET](clients/dotnet/README.md) | `Kthoms.Operaton.ExternalTaskClient` (NuGet) | External task client for Operaton in C# (.NET 8, NuGet Kthoms.Operaton.ExternalTaskClient) with long polling, typed variables, filters, retries, BPMN errors, back-off and graceful shutdown. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Bash](clients/bash/README.md) | `operaton-etc.sh` (file from the release tag) | External task client for Operaton in Bash - handlers are scripts or functions, exit codes decide complete, failure or BPMN error; long polling, typed variables, lock renewal, graceful shutdown, only curl and jq. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [PHP](clients/php/README.md) | `kthoms/operaton-external-task-client` (Packagist) | External task client for Operaton in PHP 8.2+ (Composer kthoms/operaton-external-task-client) with long polling, typed variables, filters, retries, BPMN errors, lock renewal, backoff, basic and bearer auth and graceful shutdown on SIGINT/SIGTERM. | 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Ruby](clients/ruby/README.md) | `operaton-external-task-client` (RubyGems) | External task client for Operaton in Ruby (gem operaton-external-task-client) with long polling, typed variables, retries, BPMN errors, back-off and graceful shutdown, standard library only. | 2.0, 2.1, 2.2 | Incubating |
| [Java (REST API)](clients/java-rest/README.md) | `io.github.kthoms.operaton.client.java-rest:java-rest-client` (Maven Central) | Calls the whole engine from Java: a typed client for the Operaton REST API, 1.0 to 2.2, generated from its OpenAPI document. | 1.0, 1.1, 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [TypeScript / JavaScript (REST API)](clients/js-rest/README.md) | `@kthoms/operaton-rest-client` (npm) | Calls the whole engine from TypeScript and JavaScript: a typed client for the Operaton REST API, 1.0 to 2.2, generated from its OpenAPI document. | 1.0, 1.1, 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [C# / .NET (REST API)](clients/dotnet-rest/README.md) | `Kthoms.Operaton.RestClient` (NuGet) | Calls the whole engine from C#: a typed client for the Operaton REST API, 1.0 to 2.2, generated from its OpenAPI document. | 1.0, 1.1, 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Python (REST API)](clients/python-rest/README.md) | `operaton-rest-client` (PyPI) | Calls the whole engine from Python: a typed client for the Operaton REST API, 1.0 to 2.2, generated from its OpenAPI document. | 1.0, 1.1, 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
| [Rust (REST API)](clients/rust-rest/README.md) | `operaton-rest-client` (crates.io) | Calls the whole engine from Rust: an async client for the Operaton REST API, 1.0 to 2.2, generated from its OpenAPI document, with the engine's date form, errors, uploads and timeouts handled. | 1.0, 1.1, 2.0, 2.1, 2.2 | 0.1.0 - Incubating |
<!-- catalog:clients:end -->

## Quick start

### A connector or plugin (Java)

All modules of an extension share one groupId; the coordinates follow one pattern:

| Kind | groupId | artifactId | Spring Boot starter (`STRUCT-7`) |
|---|---|---|---|
| Plugin | `io.github.kthoms.operaton.plugin.<name>` | `<name>-plugin` | `<name>-plugin-spring-boot-starter` |
| Connector | `io.github.kthoms.operaton.connector.<name>` | `<name>-connector` | `<name>-connector-spring-boot-starter` |

For example, the Kafka connector with Spring Boot:

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.connector.kafka</groupId>
  <artifactId>kafka-connector-spring-boot-starter</artifactId>
  <version><!-- see the extension's README --></version>
</dependency>
```

Then publish a record from a service task once the engine transaction commits:

```xml
<serviceTask id="publish" name="Publish order-confirmed">
  <extensionElements>
    <operaton:connector>
      <operaton:inputOutput>
        <operaton:inputParameter name="topic">order-confirmed</operaton:inputParameter>
        <operaton:inputParameter name="key">${execution.processBusinessKey}</operaton:inputParameter>
        <operaton:inputParameter name="value">${confirmation}</operaton:inputParameter>
      </operaton:inputOutput>
      <operaton:connectorId>kafka-produce</operaton:connectorId>
    </operaton:connector>
  </extensionElements>
</serviceTask>
```

Each extension also works without Spring Boot, on a plain or shared engine; its README shows how.

### An external task client (TypeScript, Python, Go, Rust, C#, Bash, PHP, Ruby)

| Language | Install |
|---|---|
| TypeScript / JavaScript | `npm install @kthoms/operaton-external-task-client` |
| Python | `pip install operaton-external-task-client` |
| Go | `go get github.com/kthoms/operaton-extensions/clients/go` |
| Rust | `cargo add operaton-external-task-client` |
| C# / .NET | `dotnet add package Kthoms.Operaton.ExternalTaskClient` |
| Bash | `curl -fsSLO https://raw.githubusercontent.com/kthoms/operaton-extensions/clients/bash/v<version>/clients/bash/operaton-etc.sh` |
| Ruby | `gem install operaton-external-task-client` (Gemfile: `gem "operaton-external-task-client"`) |
| PHP | `composer require kthoms/operaton-external-task-client` |

```ts
import { Client, Variables } from "@kthoms/operaton-external-task-client";

const client = new Client({ baseUrl: "http://localhost:8080/engine-rest", workerId: "shipper" });

client.subscribe("ship-order", async ({ task, taskService }) => {
  const orderId = task.variables.get("orderId");
  await taskService.complete(Variables.from({ trackingNumber: `TRK-${orderId}` }));
});

client.start();
```

All of them support long polling, typed variables, failures with retries and BPMN errors.

## Why this repository

- **Verified compatibility.** Every extension declares the Operaton minors it supports
  (`extension.yml`), and CI builds and tests it against the latest patch of each of them on every
  change. Dependabot keeps the patch levels current.
- **Released on its own.** Each extension has its own version, changelog and release: you only
  update what you use, and a fix ships without waiting for the rest.
- **Maintained.** The release branch keeps the latest minor of every released extension on minor and
  patch dependency updates, with a monthly patch release when something changed.
- **Documented the same way.** Every extension answers when to use it, how to install it and how to
  use it, and comes with a near-real-world example you can run.
- **Clean provenance.** Code ported from other projects (Camunda 7 community extensions, CIB seven)
  is used only when its license allows, and is attributed in [NOTICE](NOTICE).

## Repository layout

| Path | Content |
|---|---|
| `plugins/<name>/`, `connectors/<name>/` | one Java extension each: artifact, starter (where `STRUCT-7` asks for one), `example/`, docs |
| `clients/<language>/` | one external task client each (`js`, `python`, `go`, `rust`, `dotnet`, `bash`, `php`, `ruby`) |
| `clients/<language>-rest/` | one client of the whole REST API each, generated from its OpenAPI document |
| `<extension>/extension.yml` | manifest of every extension: kind, compatibility, status |
| `parent/` | the shared parent POM |
| `compatibility/` | one POM per supported Operaton minor |
| `docs/` | [conventions](docs/conventions/README.md) and the [backlog](docs/backlog.md) |
| `tools/` | extension template, `new-extension.sh`, `generate-catalog.py`, `rest-client/generate.sh` |
| `.github/` | workflows and scripts: change-based build matrix, per-extension releases |

## Building

Requires JDK 21 (bytecode targets Java 17) and Docker (integration tests use Testcontainers).
Clients other than `java-rest` are not in the Maven reactor; build them with their own toolchain
([clients.md](docs/conventions/clients.md)).

```bash
./mvnw -B verify                              # everything
./mvnw -B -pl connectors/<name> -amd verify   # one extension
./mvnw spotless:apply                         # fix formatting
```

Building against another Operaton version:
[docs/conventions/compatibility.md](docs/conventions/compatibility.md).

## Contributing

New extensions, fixes and ideas are welcome.

- [Contributing](CONTRIBUTING.md) and [contributing an extension](docs/conventions/contributing-an-extension.md)
- [Extension guidelines](docs/conventions/extension-guidelines.md): the step-by-step specification for
  building an extension, with an ID per requirement and a Definition of Done
- [Request an extension](https://github.com/kthoms/operaton-extensions/issues/new?template=new-extension.yml):
  an issue form whose fields give an implementer (person or AI coding agent) everything needed
- [Conventions](docs/conventions/README.md), starting with the
  [repository design](docs/conventions/repository-design.md)
- [Backlog](docs/backlog.md): ideas waiting for an owner

The catalog tables above are generated from the `extension.yml` manifests: run
`tools/generate-catalog.py` after adding or changing an extension.

## License

[Apache License 2.0](LICENSE). Third-party code is listed in [NOTICE](NOTICE).
Operaton is a project of the [Operaton community](https://github.com/operaton/operaton); this
repository is a community effort and not part of the Operaton distribution.
