# Python REST API Client

Calls the whole engine from Python: a typed client for the Operaton REST API, 1.0 to 2.2, generated from its OpenAPI document.

## When to use

Use it when a Python program has to call the Operaton engine over HTTP: deploy models, start process
instances, query and complete tasks, correlate messages, read the history. The `*Api` classes and the
models are generated from the OpenAPI document of Operaton 2.2.3 (REST API version
`operaton_rest_client.REST_API_VERSION`) and cover every endpoint of the engine's REST API; a thin
hand-written layer fixes what the generator gets wrong for this engine (dates, errors, bearer
authentication, uploads, timeouts).

Do not use it to write an external task worker: [`operaton-external-task-client`](../python/) does
fetch-and-lock, retries, locks and graceful shutdown. This client can call the external task endpoints
(see the tests), but it does not loop, back off or extend locks for you.

## Installation

```bash
pip install operaton-rest-client
```

Python 3.10 or newer. The dependencies are `urllib3` 2, `pydantic` 2, `python-dateutil` and
`typing-extensions`. The package is typed (`py.typed`).

## Usage

The first program: it deploys a model from memory, starts an instance with variables, finds the user task,
sets its due date, completes it and reads the history. It needs an engine at `http://localhost:8080/engine-rest`:
`docker compose -f example/compose.yaml up -d --wait` starts one.

```python
from datetime import datetime, timedelta, timezone

import operaton_rest_client as operaton
from operaton_rest_client.generated import (
    CompleteTaskDto,
    DeploymentApi,
    HistoricVariableInstanceApi,
    ProcessDefinitionApi,
    ProcessInstanceApi,
    StartProcessInstanceDto,
    TaskApi,
    TaskDto,
    VariableValueDto,
    VersionApi,
)

client = operaton.ApiClient(operaton.configuration("http://localhost:8080/engine-rest"))
print("engine", VersionApi(client).get_rest_api_version().version)

MODEL = """<?xml version="1.0" encoding="UTF-8"?>
<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
    xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
    targetNamespace="http://operaton.org/examples/readme">
  <process id="readme-review" isExecutable="true" operaton:historyTimeToLive="P1D">
    <startEvent id="start"/>
    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
    <userTask id="review" name="Review request"/>
    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
    <endEvent id="end"/>
  </process>
</definitions>"""

deployment = DeploymentApi(client).create_deployment(
    deployment_name="readme", data=("readme-review.bpmn", MODEL.encode())
)
instance = ProcessDefinitionApi(client).start_process_instance_by_key(
    "readme-review",
    StartProcessInstanceDto(
        business_key="request-1",
        variables={
            "amount": VariableValueDto(value=1500, type="Integer"),
            "customer": VariableValueDto(value="ACME", type="String"),
        },
    ),
)
(task,) = TaskApi(client).get_tasks(process_instance_id=instance.id)
due = datetime.now(timezone.utc) + timedelta(days=2)
# PUT /task/{id} replaces the whole task: a field that is not sent is cleared (assignee, owner,
# description, follow-up date, priority). Start from the task that was read.
update = TaskDto.from_dict(task.to_dict())
update.due = due
TaskApi(client).update_task(task.id, task_dto=update)
print(task.name, "due", TaskApi(client).get_task(task.id).due)
TaskApi(client).complete(
    task.id, CompleteTaskDto(variables={"approved": VariableValueDto(value=True, type="Boolean")})
)
for variable in HistoricVariableInstanceApi(client).get_historic_variable_instances(
    process_instance_id=instance.id
):
    print(variable.name, variable.type, variable.value)
```

A path parameter that is empty, `.` or `..` is refused with a `ValueError` before a request is sent (the URL
handling of an HTTP library would turn `DELETE /process-instance/{id}/variables/..` into
`DELETE /process-instance/{id}`, and delete the process instance); every other character is percent-encoded
and stays in its segment.

Every `*Api` class takes the client; a method is the snake-case name of the operation, its parameters are
the path and query parameters, and the request body is the `<name>_dto` or similar keyword. The generated
methods validate their arguments with pydantic and return models. `Api` classes and models are public API.

### Authentication

`operaton.configuration` builds the configuration of the client:

```python
host = "http://localhost:8080/engine-rest"
anonymous = operaton.configuration(host)
basic = operaton.configuration(host, username="demo", password="demo")
bearer = operaton.configuration(host, access_token="a-token-from-your-identity-provider")
```

The OpenAPI document declares HTTP basic only. A bearer token is sent as `Authorization: Bearer <token>`
in the place of the basic credentials (the generated `Configuration.access_token`); basic and bearer
together, a user without password, an empty token and a credential with a line break are refused with a
`ValueError`, and a call is never sent unauthenticated in their place. Use `https` for the engine outside
local use: basic credentials and tokens are sent in clear over `http`. User info in the host
(`http://user:password@host`), a query or a fragment is refused, without repeating it in the message; pass
`username` and `password` instead. Neither the representation of a configuration, nor an error, nor the
debug log holds a credential. The generated
settings that had no effect on this engine (`api_key`, `api_key_prefix`, `refresh_api_key_hook`) are removed.

### Dates

The engine reads one date form only, `2030-01-23T13:42:42.000+0200`: it answers 400 to `Z`, to `+02:00` and
to missing milliseconds, and takes microseconds for milliseconds, which shifts the time. The client sends every
`datetime` of a body, a query parameter or a form field in that form: three fraction digits, finer digits cut off
towards the past (not rounded), the offset without a colon. A `datetime` without a time zone is refused with a
`ValueError` that says so, everywhere, also when a model is built or assigned. Reading accepts `+0200`,
`+02:00`, `Z` and zero to nine fraction digits.

The date filters of `GET /task` (`due_after`, `created_on`, ...) and `due_dates` of `GET /job` are plain
strings in the document; format the date with the public `format_datetime`:

```python
tz = timezone(timedelta(hours=2))
moment = datetime(2030, 1, 23, 13, 42, 42, 123456, tzinfo=tz)
print(operaton.format_datetime(moment))  # 2030-01-23T13:42:42.123+0200
due_soon = TaskApi(client).get_tasks(due_before=operaton.format_datetime(moment))
print(len(due_soon), "task(s) due before", operaton.format_datetime(moment))
print(operaton.parse_datetime("2030-01-23T11:42:42.123456789Z"))

try:
    operaton.format_datetime(datetime(2030, 1, 23, 13, 42, 42))
except ValueError as error:
    print(error)
```

### Variables

A `VariableValueDto` keeps its value as the engine answers it: strings, integers, 64-bit integers, doubles,
booleans and `None` stay what they are (Python integers have no 2^53 limit), a string that looks like a date
stays a string, and the text of a `Json` or `Object` variable is not parsed. Pass the type for everything but
the JSON basics:

```python
variables = {
    "note": VariableValueDto(value="2030-01-23T13:42:42.000+0200", type="String"),
    "big": VariableValueDto(value=2**63 - 1, type="Long"),
    "price": VariableValueDto(value=0.1, type="Double"),
    "payload": VariableValueDto(value='{"items": [1, 2.5, null]}', type="Json"),
    "received": VariableValueDto(value=datetime.now(timezone.utc), type="Date"),
}
second = ProcessDefinitionApi(client).start_process_instance_by_key(
    "readme-review", StartProcessInstanceDto(variables=variables)
)
read = ProcessInstanceApi(client).get_process_instance_variables(
    second.id, deserialize_values=False
)
print({name: (v.type, v.value) for name, v in read.items()})
```

### Errors

An answer outside 2xx raises `operaton_rest_client.ApiException` or a subclass of
`operaton_rest_client.generated.exceptions` (`BadRequestException` 400, `UnauthorizedException` 401,
`ForbiddenException` 403, `NotFoundException` 404, `ConflictException` 409,
`UnprocessableEntityException` 422, `ServiceException` 5xx). The exception has `status`, `reason`, `body`,
`headers`, and, when the body is the engine's error, `error_type` and `error_message`. An answer that cannot
be read (invalid JSON, another content type than the document names) raises an `ApiException` that keeps the
HTTP status. Unknown properties and unknown enum values in an answer do not break reading it; the client does
not check enum values it sends, the engine does.

```python
from operaton_rest_client.generated.exceptions import NotFoundException

try:
    TaskApi(client).get_task("no-such-task")
except NotFoundException as error:
    print(error.status, error.error_type, error.error_message)
```

A 3xx answer is an error as well: redirects are never followed (a write that was redirected to a login page
is not a success, and a `307` would send the variables and headers to another host). The error has the
status and the headers, including `Location`. An answer that cannot be read (2xx with HTML or broken JSON)
raises an `ApiException` with the status, the URL and the body, and the parser's error as its cause.

Connection errors and timeouts are not HTTP answers: they are the exceptions of `urllib3`
(`urllib3.exceptions.HTTPError` and its subclasses, for example `ReadTimeoutError`).

### Binary data and uploads

Diagrams, deployment resources and binary variables arrive as `bytes`, byte for byte; forms and stack traces
arrive as `str`. A file to upload is a pair `(file name, bytes)`: the engine keeps the file name, and a
`bytes` value without a name, a `str` (it is not taken for content and not opened as a path) or an empty name
is refused with a `ValueError`.

```python
blob = bytes(range(256)) * 4
ProcessInstanceApi(client).set_process_instance_variable_binary(
    second.id, "blob", data=("blob.bin", blob), value_type="Bytes"
)
assert ProcessInstanceApi(client).get_process_instance_variable_binary(second.id, "blob") == blob

definition = ProcessDefinitionApi(client).get_process_definition_by_key("readme-review")
xml = ProcessDefinitionApi(client).get_process_definition_bpmn20_xml(definition.id).bpmn20_xml
print(xml.splitlines()[0])
```

`create_deployment` takes one file, as the document says. A model with its diagram image is deployed as one
call in two ways: a `.zip` or `.bar` archive (the engine unpacks it: `data=("order.zip", archive_bytes)`), or
several file parts built with the generated client's own request builder, which keeps the file names:

```python
def deploy_resources(client, name, resources):
    request = client.param_serialize(
        method="POST",
        resource_path="/deployment/create",
        header_params={"Accept": "application/json", "Content-Type": "multipart/form-data"},
        post_params=[("deployment-name", name)],
        files={f"resource-{i}": item for i, item in enumerate(resources.items())},
        auth_settings=["basicAuth"],
    )
    response = client.call_api(*request)
    response.read()
    return client.response_deserialize(response, {"200": "DeploymentWithDefinitionsDto"}).data


second_model = MODEL.replace("readme-review", "readme-second").encode()
two_files = deploy_resources(
    client,
    "readme-two-files",
    {"readme-second.bpmn": second_model, "readme-second.png": b"\x89PNG\r\n\x1a\n"},
)
print(sorted(r.name for r in DeploymentApi(client).get_deployment_resources(two_files.id)))
```

### Timeouts and retries

A request times out after 30 seconds (`operaton.DEFAULT_TIMEOUT`): the limit of connecting and of every
wait for data. Pass `timeout=` to `operaton.configuration` (a number, `(connect, read)` or `None` for no limit),
or `_request_timeout=` to one call. A value the platform cannot represent (zero, negative, `NaN`,
infinite, a `bool`, longer than the platform can wait) is refused with a `ValueError`. There are no retries
unless `Configuration.retries` is set.

- The default timeout cuts a long poll: `fetch_and_lock` with an `async_response_timeout` of 60 seconds
  needs a client timeout larger than that (`_request_timeout=70`), or the call fails with a timeout while
  the engine still holds the lock request.
- After a timeout of a write (`POST`, `PUT`, `DELETE`) the outcome is unknown: the engine may have done
  it. Read the state before you repeat it.

```python
patient = operaton.ApiClient(operaton.configuration(host, timeout=(3.05, 120)))
print(VersionApi(patient).get_rest_api_version().version)
print(TaskApi(client).get_tasks_count(_request_timeout=5.0).count, "tasks")
```

### Clean up

```python
DeploymentApi(client).delete_deployment(deployment.id, cascade=True)
DeploymentApi(client).delete_deployment(two_files.id, cascade=True)
```

### Limitations

- `create_deployment` takes one file per call (see above for the ways around it).
- The two reports that answer CSV (`GET /task/report/candidate-group-count`,
  `GET /history/process-instance/report`) are typed JSON in the document, so the generated method cannot
  read the CSV. Use the raw response with an `Accept` header:

  ```python
  response = TaskApi(client).get_task_count_by_candidate_group_without_preload_content(
      _headers={"Accept": "text/csv"}
  )
  print(response.status, response.headers["Content-Type"], response.data.decode().splitlines()[0])
  ```

- Enum values you send are not checked by the client (the generator's check is removed so that an engine
  that knows more values than this document still works); the engine answers 400.
- Free-form `value` fields of the history and of variable queries are `Any`: the engine answers any JSON.
- Importing the package builds every model, which takes about a second.
- `update_task` (`PUT /task/{id}`) replaces the whole task: send the task you read, with your change.

## Configuration

`operaton.configuration(host, *, username, password, access_token, timeout)` returns a
`Configuration`; the generated `Configuration` has more fields (`retries`, `verify_ssl`, `ssl_ca_cert`,
`cert_file`, `key_file`, `proxy`, `connection_pool_maxsize`, `debug`), all documented in
`operaton_rest_client/generated/configuration.py`.

| Option | Default | Meaning |
|---|---|---|
| `host` | `http://localhost:8080/engine-rest` | REST root of the engine; a named engine is `.../engine-rest/engine/<name>` |
| `username`, `password` | none | HTTP basic authentication; both or neither |
| `access_token` | none | bearer token; not together with basic |
| `timeout` | `30.0` | seconds; a number, `(connect, read)`, or `None` for no limit |
| `Configuration.retries` | none (no retries) | `urllib3` retry setting, for example `3` |
| `Configuration.verify_ssl` | `True` | verify the TLS certificate of the engine |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`), with the REST API document of
Operaton 2.2.3 (`operaton_rest_client.REST_API_VERSION`):

| Operaton | Verified with |
|---|---|
| 1.0 | `operaton/operaton` 1.0.x (latest patch) |
| 1.1 | `operaton/operaton` 1.1.x (latest patch) |
| 2.0 | `operaton/operaton` 2.0.x (latest patch) |
| 2.1 | `operaton/operaton` 2.1.x (latest patch) |
| 2.2 | `operaton/operaton` 2.2.x (latest patch) |

The pins of the minors, the versions the tests run against, are in
[`compatibility/`](../../compatibility/). The integration tests run unchanged against each of them. An endpoint that a minor does not have answers
404 from the engine; the client does not know which endpoints a minor offers.

## Example

[`example/`](example/): an invoice approval: deploys the BPMN model, starts two invoices with typed variables,
finds the approval task, sets its due date, completes it, reads the history and handles an error;
`compose.yaml` starts an engine.

## Development

```bash
python3 -m venv .venv && .venv/bin/pip install -e '.[dev]'
.venv/bin/ruff format . && .venv/bin/ruff check . && .venv/bin/mypy
.venv/bin/pytest -m "not integration"
OPERATON_URL=http://localhost:8080/engine-rest OPERATON_VERSION=<engine version> .venv/bin/pytest -m integration
.venv/bin/python -m build
```

CI runs the same stages through `.github/scripts/client-build.sh clients/python-rest <stage>`. The
unit tests use a local HTTP stub; the integration tests (`OPERATON_URL`, `OPERATON_VERSION`) run the scenarios
of `docs/conventions/clients.md` against a real engine, the sweep over every `GET` operation without required
parameters (taken from the generated code), the example, and every Python snippet of this README.

The generated code is never edited: `openapi/spec.properties` pins the document and the generator,
`openapi/config.yaml` the options, `openapi/templates/` the license header and `openapi/postprocess.sh` the
changes to the output, each of which fails when its text is not found exactly as often as expected.
Regenerate with `tools/rest-client/generate.sh clients/python-rest` from the repository root.

### Design notes and best-guess decisions

- **Dates** are one pydantic type (`OperatonDateTime`) in every generated model, so that body, query and form
  go through the same formatter, and naive datetimes fail at the model. The generator's `datetime_format`
  setting is removed.
- **Enum validators** of the models are removed: an unknown value must not break reading an answer.
- **Forms** (`GET /task/{id}/deployed-form`, ...) are typed `format: binary` in the document; they are XHTML
  text, so they return `str`.
- **Bearer** is delivered under the `basicAuth` key of the generated `Configuration.auth_settings`, since
  the document declares no other scheme.
- **Retries** are off: the generated `urllib3` pool retried three times by default.
- **Number and date values** that are `NaN` or infinite are refused in a body; a `datetime` inside an
  untyped `value` (a `Json` variable, a list, a nested dict) is sent in the engine's form.
- **Version** `0.1.0.dev0` is PEP 440 for the repository's `0.1.0-SNAPSHOT`; the release sets the real one.
- **Python floor** is the lowest version the unit tests ran on.
- Importing is slower than a hand-written client because every model is a pydantic class.
