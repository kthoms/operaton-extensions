# Kubernetes Job — example

A nightly customer file process: every file that arrives is processed by a containerised batch Job on a Kubernetes cluster; the process waits for the Job without holding an engine thread, reads the end of the pod log into a variable and cleans the Job up, and a file the Job cannot process goes to a review task with the log.

## What it shows

- the `kubernetes-job` external task topic (`Process customer file`): image, command, arguments, the customer file as an environment variable (the name `CUSTOMER_FILE` is on the connector's `allowed-env-names`), a memory limit and an active deadline, all as input parameters of the task
- the wait without a thread: the process instance waits in the external task while the Job runs; the connector's worker watches the Job and completes the task when it has finished
- failure mapping with `onFailure=bpmn-error`: a Job that fails is thrown as the BPMN error `FILE_PROCESSING_FAILED`, an error boundary event catches it, and `kubernetesJobLogTail` and `processingError` are there for the reviewer
- the policy of the configuration: the process can only run `busybox:1.37.0` in the namespace `default`, with the memory and deadline limits of `application.yaml`
- cleanup: the Job and its pod are deleted when the step has ended
- the seed users `alice` and `bob` (passwords `alice`, `bob`) in the group `operations`, which reviews failed files

## Process model

![Customer file processing](src/main/resources/bpmn/customer-file-processing.png)

`src/main/resources/bpmn/customer-file-processing.bpmn`: Customer file arrived (form field `customerFile`), Process customer file (external task, topic `kubernetes-job`) with the error boundary event Processing failed, Review failed file (`operations`), and the end events File processed and File rejected. Open it in bpmn.io or Cockpit.

## Prerequisites

JDK 21, Docker (a privileged container for k3s: Docker Desktop and Colima allow it; on Colima set `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock` for the tests).

## Run it

```bash
cd connectors/kubernetes-job                          # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL on 5432, a k3s cluster with its API server on 6443
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit and Tasklist: http://localhost:8080 (demo / demo; alice / alice)
```

If every Job stays `Pending` because the node reports disk pressure (a Docker host with less than about 5 % free disk), free some disk space; the example does not lower the kubelet's eviction thresholds, because that setting does not belong on a cluster you keep. Only the integration test's throwaway cluster does, for small CI and developer disks.

k3s writes its kubeconfig to `example/k3s/kubeconfig.yaml`, which `application.yaml` points at; the file is not committed. The credentials of PostgreSQL (`operaton` / `operaton`) and of the local cluster are throwaway values for this example only. Stop everything with `docker compose -f example/compose.yaml down`.

## Walkthrough

1. Happy path: in Tasklist start "Customer file processing" with the customer file `customers-2026-12-17.csv`. After a few seconds the Job has run (the first run pulls `busybox`, which takes longer) and the process ends in "File processed"; `kubernetesJobLogTail` is `processed customers-2026-12-17.csv: 3 records`. Watch it in the cluster while it runs: `KUBECONFIG=example/k3s/kubeconfig.yaml kubectl get jobs,pods -w` (the Job and its pod are gone when the step has ended).
2. Error path: start it with the file `customers-corrupt.csv`. The Job prints `cannot parse customers-corrupt.csv` to stderr and exits with 1; the process waits in "Review failed file" (log in as `alice`) with `kubernetesJobReason` `BackoffLimitExceeded`, `kubernetesJobLogTail` and `processingError`. Complete the task; the process ends in "File rejected".

## How it works

- [`customer-file-processing.bpmn`](src/main/resources/bpmn/customer-file-processing.bpmn): the task `processFile` is an external task of the topic `kubernetes-job`; its `inputParameter`s are the call (see the connector's README, Usage).
- [`application.yaml`](src/main/resources/application.yaml): the configuration of the starter, `operaton.extensions.connector.kubernetes-job.*`: the kubeconfig, the allowed namespace, image and environment variable name, the deadline limits.
- [`compose.yaml`](compose.yaml): PostgreSQL and the k3s cluster.
- [`NightlyFilesApplication`](src/main/java/io/github/kthoms/operaton/connector/kubernetesjob/example/NightlyFilesApplication.java) and [`DemoUsers`](src/main/java/io/github/kthoms/operaton/connector/kubernetesjob/example/DemoUsers.java): the application and the seed users; there is no other code, the connector is configured, not programmed.

## Run the tests

```bash
./mvnw verify    # from connectors/kubernetes-job: the extension's tests and the example's integration test (Docker required)
```

[`NightlyFilesIT`](src/test/java/io/github/kthoms/operaton/connector/kubernetesjob/example/NightlyFilesIT.java) starts PostgreSQL and a k3s cluster with Testcontainers and runs both paths end to end: the process ends or waits at the review task, the variables hold the exact log tail, and the Job is gone from the cluster.
