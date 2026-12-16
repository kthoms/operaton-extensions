# Vector Store connector — example: support tickets with a knowledge base

A support desk keeps its help articles in a vector store. A process imports the articles, and every
incoming ticket looks up the most similar articles before an agent answers: with the articles at
hand, or, when nothing in the knowledge base is close, by a team lead.

## What it shows

- `vector-store-ingest` inside a sequential multi-instance task: every article is split into chunks,
  embedded and stored with its title and category. Importing again overwrites the articles' chunks (stable chunk
  ids), so the import can run on every start and a retried job leaves no duplicates.
- `vector-store-search` with `maxResults`, `minScore` and the matches as a JSON variable
  (`articles`), and `matchCount` mapped to `relatedCount` for the gateway condition.
- A named store (`kb`, PostgreSQL with pgvector) and a named embedding model (`local`, Ollama
  through its OpenAI-compatible API) in `application.yaml`.
- The error path: when the embedding service is down the job is retried once and then raises an
  incident on "Find related articles"; the incident message names the model, not the ticket text.
  When the service is back, retrying the job continues the ticket.

## Process model

Knowledge base import:

![Knowledge base import](src/main/resources/bpmn/knowledge-base-import.png)

Support ticket:

![Support ticket](src/main/resources/bpmn/support-ticket.png)

[`knowledge-base-import.bpmn`](src/main/resources/bpmn/knowledge-base-import.bpmn) and
[`support-ticket.bpmn`](src/main/resources/bpmn/support-ticket.bpmn) open in the Operaton Modeler,
bpmn.io and Cockpit. A ticket without a related article (no match reaches `minScore` 0.6) is routed
to the leads' group.

## Prerequisites

JDK 21, Docker (Docker Compose). About 300 MB of disk for the embedding model.

## Run it

```bash
cd connectors/vector-store                            # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL with pgvector on 5432, Ollama on 11434 (pulls nomic-embed-text)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
```

The first `up` downloads the embedding model (about 275 MB); `--wait` returns when it is ready.
Cockpit and Tasklist: <http://localhost:8080> — `demo`/`demo` (admin), `alice`/`alice` (group
`support`), `bob`/`bob` (group `leads`). These are throwaway credentials for a local run.

The application imports the five articles in
[`src/main/resources/knowledge-base`](src/main/resources/knowledge-base) when it starts (the import is
opt-in: `example.knowledge-base.load-on-startup` is `false` by default and `application.yaml` sets it
to `true` here; a malformed article file stops it with an error naming the file). Start a ticket
through the REST API:

```bash
curl -s -X POST http://localhost:8080/engine-rest/process-definition/key/support-ticket/start \
  -H 'Content-Type: application/json' \
  -d '{"variables": {
        "ticketId":    {"value": "T-1042"},
        "subject":     {"value": "Parcel arrived damaged"},
        "description": {"value": "The goods in my parcel arrived broken, I want a refund."}}}'
```

The REST API (`/engine-rest`, from `operaton-bpm-spring-boot-starter-rest`) is unauthenticated in this demo: use it for local runs only.

To use another endpoint, override the model through the environment, for example OpenAI:
`EMBEDDING_BASE_URL=https://api.openai.com/v1 EMBEDDING_MODEL=text-embedding-3-small EMBEDDING_DIMENSIONS=1536 EMBEDDING_API_KEY=sk-... ./mvnw -pl example spring-boot:run`.
The store's `dimension` must equal the model's vector size, and a pgvector table holds the vectors
of one model only: when you change the model, also change the store's `table` (or drop the old one).

## Walkthrough

- **Happy path**: the ticket above gets the article "Refunds for damaged or wrong goods" as best
  match. Cockpit shows the `articles` variable as JSON (text, score, document id, chunk index,
  title and category) and the ticket waits as "Reply with suggested articles" in alice's group.
- **No related article**: a ticket about something the articles do not cover ends up as "Answer
  ticket without suggestions" in bob's group; `relatedCount` is `0`.
- **Error path**: stop Ollama (`docker compose -f example/compose.yaml stop ollama`) and start a ticket. The job is retried
  after a second, then Cockpit shows an incident on "Find related articles". Start Ollama again and
  retry the job in Cockpit: the ticket continues.

## How it works

| Model element | Where it is configured |
|---|---|
| Ingest article (service task, multi-instance over `articles`) | `operaton:connector` with `vector-store-ingest`: store, document id, text, chunk size and overlap, metadata `title` and `category` |
| Find related articles (service task, async) | `operaton:connector` with `vector-store-search`: query from the ticket, `maxResults` 3, `minScore` 0.6, `resultVariable` `articles`, output mapping `relatedCount = ${matchCount}` |
| Related articles found? | condition `${relatedCount > 0}` |
| Store `kb`, model `local` | `operaton.extensions.connector.vector-store.*` in [`application.yaml`](src/main/resources/application.yaml) |
| Articles at start | [`KnowledgeBaseLoader`](src/main/java/io/github/kthoms/operaton/connector/vectorstore/example/KnowledgeBaseLoader.java) |
| JSON variables | Spin JSON (`operaton-engine-plugin-spin`) and `operaton.bpm.default-serialization-format: application/json` |
| Users and groups | [`SeedUsers`](src/main/java/io/github/kthoms/operaton/connector/vectorstore/example/SeedUsers.java) |

## Run the tests

```bash
./mvnw verify   # from the extension's root: extension tests and the example's integration tests
```

[`SupportTicketIT`](src/test/java/io/github/kthoms/operaton/connector/vectorstore/example/SupportTicketIT.java)
runs both processes end to end on PostgreSQL with pgvector (Testcontainers): the import at start,
re-import without duplicates, tickets that find the refund and the password article, a ticket that
finds nothing, and an embedding outage that ends in an incident and continues after a retry. The
embedding model is a local fake of the embeddings API (`FakeEmbeddingsServer`, a deterministic
word-hash model), so the tests run offline; everything else is real.
