# __TITLE__ — example

TODO: the scenario in two sentences (who does what, and where the extension comes in).

## Process model

![TODO process name](src/main/resources/bpmn/TODO-process.png)

TODO: the elements of the model in one or two sentences. Render the PNG from the BPMN with
`tools/render-bpmn.sh <extension>` and commit it with the `.bpmn` file.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd __KINDS__/__NAME__
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (and the services the scenario needs)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

## Test it

```bash
./mvnw verify                 # from __KINDS__/__NAME__: the extension's tests and the example's Testcontainers integration tests, Docker required
```

## What to look at

TODO: the BPMN file, the configuration and the code that use the extension.
