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

This package is not published to PyPI yet. Install it from the repository (a pre-release, `0.1.0.dev0`):

```bash
pip install "git+https://github.com/kthoms/operaton-extensions.git#subdirectory=clients/python-rest"
```

Once it is published, `pip install --pre operaton-rest-client` does the same.

Python 3.10 or newer (the unit tests run on 3.10, 3.11, 3.12, 3.13, 3.14 and 3.15). The dependencies are `urllib3` 2, `pydantic` 2, `python-dateutil` and
`typing-extensions`. The package is typed (`py.typed`).

## Usage

The first program: it deploys a model from memory, starts an instance with variables, finds the user task,
sets its due date, completes it and reads the history. It needs an engine at `http://localhost:8080/engine-rest`.
From a clone of the repository, `docker compose -f clients/python-rest/example/compose.yaml up -d --wait` run from
the repository's top folder starts one (see [`example/`](example/)).

```python
from datetime import datetime, timedelta, timezone
from typing import TypeVar

import operaton_rest_client as operaton
from operaton_rest_client.generated import (
    CompleteTaskDto,
    DeploymentApi,
    DeploymentWithDefinitionsDto,
    HistoricVariableInstanceApi,
    PatchVariablesDto,
    ProcessDefinitionApi,
    ProcessInstanceApi,
    StartProcessInstanceDto,
    TaskApi,
    TaskDto,
    VariableValueDto,
    VersionApi,
)

T = TypeVar("T")


def present(value: T | None, what: str) -> T:
    """The engine always answers these fields; a missing one is an error, not an empty default."""
    if value is None:
        raise RuntimeError(f"the engine answered no {what}")
    return value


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
        businessKey="request-1",
        variables={
            "amount": VariableValueDto(value=1500, type="Integer"),
            "customer": VariableValueDto(value="ACME", type="String"),
        },
    ),
)
(task,) = TaskApi(client).get_tasks(process_instance_id=instance.id)
task_id = present(task.id, "task id")
due = datetime.now(timezone.utc) + timedelta(days=2)
# PUT /task/{id} replaces the whole task: a field that is not sent is cleared (assignee, owner,
# description, follow-up date, priority). Start from the task that was read; `from_dict` ignores the
# fields of the answer that a TaskDto does not have (a request model refuses unknown fields).
update = present(TaskDto.from_dict(task.to_dict()), "task")
update.due = due
TaskApi(client).update_task(task_id, task_dto=update)
print(task.name, "due", TaskApi(client).get_task(task_id).due)
TaskApi(client).complete(
    task_id, CompleteTaskDto(variables={"approved": VariableValueDto(value=True, type="Boolean")})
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
together (an empty password with a user name is valid), a user without password, an empty token and a credential with a line break are refused with a
`ValueError`, and a call is never sent unauthenticated in their place. Basic credentials are sent as UTF-8; a
token must be printable ASCII (anything else is refused without repeating it). Use `https` for the engine outside
local use: basic credentials and tokens are sent in clear over `http`. User info in the host
(`http://user:password@host`), a query or a fragment is refused, without repeating it in the message; pass
`username` and `password` instead. Neither the representation of a configuration, nor an error, nor the
debug log holds a credential. The text forms of the models that carry a password
(`UserCredentialsDto`, `BasicUserCredentialsDto`, `PasswordPolicyRequestDto`) leave it out, and the error of an
argument that fails validation does not repeat the argument. The generated settings that had no effect on this
engine (`api_key`, `api_key_prefix`, `refresh_api_key_hook`, `safe_chars_for_path_param`, `client_side_validation`,
`server_operation_index`, `server_operation_variables`, `ignore_operation_servers`) are removed.

A parameter an operation requires is never filled in for you: `None` is refused with a `ValueError` before a request
is sent. Every header you set (a default header, `user_agent`, `_headers=`) is checked at the call: a name that is not
an RFC 9110 token, a value with a line break or one that is not latin-1 text is refused with the header's name. A value
with characters outside ASCII but inside latin-1 (`Müller`) is sent as latin-1 bytes, as `http.client` writes headers; the
headers of an answer, also of an error, are found without regard to the case of their names. A text that goes to the
engine (a path value, a query parameter, a form field, a body, a variable name) that holds a lone surrogate (`"a\ud800"`)
is refused before anything is sent, with where it is and not what it is: it would arrive as U+FFFD, another name.
The credentials and the host are read once per call, so another thread that changes them meanwhile never makes a call
go out half set.

The client has no interceptor or middleware hook. The credentials of the configuration are applied last: a
default header or a per-call `_headers=` named `Authorization` is replaced by them, so a header can never remove
the authentication. To send other credentials for one call, pass `_request_auth=` (for example
`{"in": "header", "key": "Authorization", "type": "bearer", "value": "Bearer <token>"}`); it replaces the
configured ones for that call only.

The token is read at every call: a program with an expiring token assigns the new one to the client in use, and
the next call sends it (the client does not renew a token itself):

```python
long_running = operaton.ApiClient(bearer)
long_running.configuration.access_token = "the-next-token-from-your-identity-provider"
```

### Dates

The engine reads one date form only, `2030-01-23T13:42:42.000+0200`: it answers 400 to `Z`, to `+02:00` and
to missing milliseconds, and takes microseconds for milliseconds, which shifts the time. The client sends every
`datetime` of a body, a query parameter or a form field in that form: three fraction digits, finer digits cut off
towards the past (not rounded), the offset without a colon. A `datetime` without a time zone is refused with a
`ValueError` that says so, everywhere, also when a model is built or assigned (also as an untyped variable value,
`VariableValueDto(value=naive)`, at any depth). Reading accepts `+0200`,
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
the JSON basics. A `datetime` without `type="Date"` is sent as a string and the engine stores a **String**
variable (a test pins this); only `type="Date"` makes a Date variable:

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
second_id = present(second.id, "process instance id")
read = ProcessInstanceApi(client).get_process_instance_variables(
    second_id, deserialize_values=False
)
print({name: (v.type, v.value) for name, v in read.items()})
```

### Errors

Which exception a failure raises:

| What went wrong | What is raised |
|---|---|
| The engine answered outside 2xx | `operaton_rest_client.ApiException`, or the subclass of `operaton_rest_client.generated.exceptions` for the status: `BadRequestException` 400, `UnauthorizedException` 401, `ForbiddenException` 403, `NotFoundException` 404, `ConflictException` 409, `UnprocessableEntityException` 422, `ServiceException` 5xx |
| A 3xx answer (redirects are never followed) | `ApiException` with the status and the headers, `Location` included |
| A 2xx answer that cannot be read: broken JSON, HTML instead of JSON, valid JSON of another shape than the document names (a map for a list, an empty body, `null`), a charset that does not decode, another content type than the document names, a status the document does not name for an operation with a result, a web page where an operation has no result | `ApiException` with the status, the URL, the body and the parser's error as its cause; never an empty result |
| An argument or a body that does not fit the operation | `pydantic.ValidationError` (a `ValueError`); it does not repeat the input |
| A value the client refuses: a path parameter that is empty, `.` or `..`, a `datetime` without a time zone, a credential or header that cannot be sent, a timeout the platform cannot represent, `NaN` or infinity in a body, `bytes`, a set or a `date` in an untyped variable value | `ValueError` (`ApiValueError` for a header) naming what was refused, never its value |
| The engine cannot be reached: connection refused, no such host, TLS handshake, timeout | the exceptions of `urllib3`: `urllib3.exceptions.HTTPError` and its subclasses (`NewConnectionError`, `SSLError`, `ReadTimeoutError`, ...), with their own reason |

An `ApiException` has `status`, `reason`, `body` (an error body is decoded with the answer's charset, else as
UTF-8 with replacement characters; it is never dropped), `headers`, and, when the body is the engine's error,
`error_type` and `error_message`. The headers are readable on the exception but are not in its text: a
`Set-Cookie` or a token in a `Location` would otherwise reach every log. Unknown properties and unknown enum
values in an answer do not break reading it; the client does not check enum values it sends, the engine does.

```python
from operaton_rest_client.generated.exceptions import NotFoundException

try:
    TaskApi(client).get_task("no-such-task")
except NotFoundException as error:
    print(error.status, error.error_type, error.error_message)
```

A body field the engine does not know is ignored by the engine, on every declared minor (an integration test
proves it): a misspelled filter, or one that a newer engine has, does not narrow the result but leaves it as wide
as without the filter. A bulk delete with such a filter would delete everything. So the request models of this
client **refuse** a field they do not know: a model or a dict body with a misspelled `processDefinitionKey`
raises a `pydantic.ValidationError` that names the field (not its value), before anything is sent, at any depth.
To send a field of a newer engine, build the request with `client.param_serialize(...)` and `call_api` yourself.
Answers stay tolerant: an unknown field in an answer is ignored.

Redirects are never followed: a write that was redirected to a login page is not a success, and a `307`
would send the variables and headers to another host. This holds whatever `Configuration.retries` is, a `urllib3.Retry` that allows redirects included. An error
answer whose body is cut short keeps its status: the `ApiException` has the part of the body that was read and the read
error as its cause. The host is checked again at every call, so a host assigned after the client was built is refused
if it has user info, a query or a fragment; default headers are not in any text form of the client.

Three names that appear in every method: `_request_timeout=` is the timeout of this call, `_headers=` adds
headers to this call (one that cannot be sent is refused with its name only; the order is: the operation's own
headers, then the client's default headers, then these, then `_content_type=`, names compared without case; a
`Content-Type` of the client's default headers that is not the kind of body of the operation, such as `application/json`
for an upload, is not used for that operation, and one for this call of another kind, such as `text/plain` for a JSON
operation or `application/json` for an upload, is refused with the header's name: the body of an operation is JSON, or
multipart for the six uploads), and the
`<operation>_without_preload_content` variant returns the raw `urllib3` response instead of a model. The raw
variant **never raises for a status**: a 401, a 500 or a 3xx comes back as a normal response, so check
`response.status` yourself (the CSV snippet below does).

Three text operations answer `204 No Content` on every engine for an entry without an exception, although the
document lists only `200`: `JobApi.get_stacktrace` (a job without a failure),
`HistoricJobLogApi.get_stacktrace_historic_job_log` and
`HistoricExternalTaskLogApi.get_error_details_historic_external_task_log` (a creation entry). Their result is
`Optional[str]`: `None` for the 204, so check it before use. Any other operation answered with a status its
document does not name raises, a `204` included.

These 18 operations declare that there may be no result, `Optional[...]`, as their `_with_http_info` variants do: the nine
diagrams (`get_process_definition_diagram*`, `get_decision_definition_diagram*`,
`get_decision_requirements_definition_diagram*`), `get_external_task_error_details`,
`execute_filter_single_result`, `post_execute_filter_single_result`, `deliver_message`, `complete`, `submit` and the three text
operations above. A test derives the list from the generated code and runs each with a 204.

A form the engine answers as JSON (`operaton-forms:deployment:f.form`) is returned as the text the engine sent,
not parsed and printed again.

### Binary data and uploads

Diagrams, deployment resources and binary variables arrive as `bytes`, byte for byte; forms and stack traces
arrive as `str`. A file to upload is a pair `(file name, bytes)`: the engine keeps the file name (spaces, umlauts
and single quotes arrive unchanged; a control character or a double quote in a name is refused with a `ValueError`, and so is a name the engine
would change: a leading or trailing space (cut off), a blank name, an encoded word such as `=?UTF-8?Q?a=20b?=` (decoded; one at the start of the name or after a space, up to the first `?=`, is refused whatever its charset, because the engine's Java knows charsets that Python does not, and without claiming that it decodes each of them; a word in the middle of a name is left alone and sent), a lone surrogate,
since the multipart encoding would turn a double quote into `%22`, another name), and a
`bytes` value without a name, a `str` (it is not taken for content and not opened as a path) or an empty name
is refused with a `ValueError`.

```python
blob = bytes(range(256)) * 4
ProcessInstanceApi(client).set_process_instance_variable_binary(
    second_id, "blob", data=("blob.bin", blob), value_type="Bytes"
)
if ProcessInstanceApi(client).get_process_instance_variable_binary(second_id, "blob") != blob:
    raise RuntimeError("the binary variable did not come back byte for byte")

definition = ProcessDefinitionApi(client).get_process_definition_by_key("readme-review")
xml = (
    ProcessDefinitionApi(client)
    .get_process_definition_bpmn20_xml(present(definition.id, "definition id"))
    .bpmn20_xml
)
print(present(xml, "BPMN XML").splitlines()[0])
```

`create_deployment` takes one file, as the document says. A model with its diagram image is deployed as one
call in two ways: a `.zip` or `.bar` archive (the engine unpacks it: `data=("order.zip", archive_bytes)`), or
several file parts built with the generated client's own request builder, which keeps the file names:

```python
def deploy_resources(
    client: operaton.ApiClient, name: str, resources: dict[str, bytes]
) -> DeploymentWithDefinitionsDto:
    request = client.param_serialize(
        method="POST",
        resource_path="/deployment/create",
        header_params={"Accept": "application/json", "Content-Type": "multipart/form-data"},
        post_params=[("deployment-name", name)],
        files={f"resource-{i}": item for i, item in enumerate(resources.items())},
        auth_settings=["basicAuth"],
    )
    response = client.call_api(*request)
    response.read()  # type: ignore[no-untyped-call]  # the generated method has no annotation
    deployed = client.response_deserialize(response, {"200": "DeploymentWithDefinitionsDto"}).data
    if not isinstance(deployed, DeploymentWithDefinitionsDto):
        raise RuntimeError("the engine's answer is not a deployment")
    return deployed


second_model = MODEL.replace("readme-review", "readme-second").encode()
two_files = deploy_resources(
    client,
    "readme-two-files",
    {"readme-second.bpmn": second_model, "readme-second.png": b"\x89PNG\r\n\x1a\n"},
)
print(
    sorted(
        present(r.name, "resource name")
        for r in DeploymentApi(client).get_deployment_resources(
            present(two_files.id, "deployment id")
        )
    )
)
```

### Timeouts and retries

A request times out after 30 seconds (`operaton.DEFAULT_TIMEOUT`): the limit of connecting and of every
wait for data. **It is not a limit on the total time of a call**: an answer that drips one byte at a time never
waits longer than the limit for the next byte and can take much longer in all (a 1 second timeout let a dripping
body run for 5.9 seconds). Pass `timeout=` to `operaton.configuration` (a number, `(connect, read)` or `None` for no limit),
or `_request_timeout=` to one call. A value the platform cannot represent (zero, negative, `NaN`,
infinite, a `bool`, longer than the platform can wait) is refused with a `ValueError`. There are no retries
unless `Configuration.retries` is set.

- The default timeout cuts a long poll: `fetch_and_lock` with an `async_response_timeout` of 60 seconds
  needs a client timeout larger than that (`_request_timeout=70`), or the call fails with a timeout while
  the engine still holds the lock request.
- After a timeout of a write (`POST`, `PUT`, `DELETE`) the outcome is unknown: the engine may have done
  it. Read the state before you repeat it.
- `Configuration.retries = 3` makes `urllib3` repeat a request that could not connect, for every method. After a
  read timeout or a dropped answer it repeats only the idempotent methods (`GET`, `PUT`, `DELETE`, ...), and
  answers 413, 429 and 503 with `Retry-After` likewise: a `POST` that times out while reading is sent once, a `PUT`
  four times (both are tests). A retry that is used up returns the last answer, whatever its status: the
  `ApiException` has that status and body (also with `status_forcelist`), and the `urllib3.Retry` you pass is copied, not
  changed. Redirects stay unfollowed. To retry reads only, name the methods. The settings of the pool (retries, proxy, TLS,
  pool size) are read when `ApiClient(...)` is created, so set them first:

```python
import urllib3

reads_only = operaton.configuration(host)
reads_only.retries = urllib3.Retry(3, allowed_methods=["GET"])  # before ApiClient(...)
retrying = operaton.ApiClient(reads_only)
print(VersionApi(retrying).get_rest_api_version().version)

patient = operaton.ApiClient(operaton.configuration(host, timeout=(3.05, 120)))
print(VersionApi(patient).get_rest_api_version().version)
print(TaskApi(client).get_tasks_count(_request_timeout=5.0).count, "tasks")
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
  if response.status != 200:  # the raw variants never raise for a status
      raise RuntimeError(f"the report answered {response.status}")
  print(response.status, response.headers["Content-Type"], response.data.decode().splitlines()[0])
  ```

- The operations that answer binary data or text (diagrams, deployment resources, forms, the CSV reports) are
  read as they come: a `200` login page of a gateway in front of the engine cannot be told from the content
  (the operations with a JSON result or no result do refuse a web page). To check, use the `_with_http_info`
  variant, which has the headers, and look at the content type:

  ```python
  resource = DeploymentApi(client).get_deployment_resources(present(deployment.id, "deployment id"))[
      0
  ]
  answer = DeploymentApi(client).get_deployment_resource_data_with_http_info(
      present(deployment.id, "deployment id"), present(resource.id, "resource id")
  )
  print(
      answer.status_code,
      present(answer.headers, "headers")["Content-Type"],
      len(present(answer.raw_data, "body")),
  )
  ```

- The client is synchronous only: there is no `async` API and no pagination helper (page with `first_result` and
  `max_results` yourself). To call it from `asyncio`, run a call in a thread (a client can be shared by threads):

  ```python
  import asyncio


  async def count_tasks() -> int:
      return (await asyncio.to_thread(TaskApi(client).get_tasks_count)).count or 0


  print(asyncio.run(count_tasks()), "tasks, counted from asyncio")
  ```

- A path value that contains `/` cannot be addressed: it is sent as `%2F`, which the engine's web server
  (Tomcat) rejects with a 400, for example the name of a variable with a slash. The operations that take the
  names in the body do reach it: set and delete the variable through `modify_process_instance_variables`:

  ```python
  ProcessInstanceApi(client).modify_process_instance_variables(
      second_id,
      PatchVariablesDto(modifications={"a/b": VariableValueDto(value=1, type="Integer")}),
  )
  print(sorted(ProcessInstanceApi(client).get_process_instance_variables(second_id)))
  ProcessInstanceApi(client).modify_process_instance_variables(
      second_id, PatchVariablesDto(deletions=["a/b"])
  )
  ```
- Enum values you send are not checked by the client (the generator's check is removed so that an engine
  that knows more values than this document still works); the engine answers 400.
- Free-form `value` fields of the history and of variable queries are `Any`: the engine answers any JSON.
- Importing the package builds every model, which takes about a second.
- `Decimal` values in an untyped variable are sent as strings; use `type="Double"` or a string with the type you
  mean. `bytes`, sets and `date` (not `datetime`) in an untyped value are refused with a `ValueError`.
- `update_task` (`PUT /task/{id}`) replaces the whole task: send the task you read, with your change (build the
  request model with `TaskDto.from_dict(task.to_dict())`: a request model refuses the fields it does not know,
  and the answer of `get_tasks` has `variables`, `attachment` and `comment`, which a `TaskDto` has not).

### Clean up

```python
DeploymentApi(client).delete_deployment(present(deployment.id, "deployment id"), cascade=True)
DeploymentApi(client).delete_deployment(present(two_files.id, "deployment id"), cascade=True)
```

## Configuration

`operaton.configuration(host, *, username, password, access_token, timeout)` returns a
`Configuration`; the generated `Configuration` has more fields (the TLS, proxy and pool settings below,
`debug`), all documented in `operaton_rest_client/generated/configuration.py`.

| Option | Default | Meaning | Read |
|---|---|---|---|
| `host` | `http://localhost:8080/engine-rest` | REST root of the engine; a named engine is `.../engine-rest/engine/<name>`; a trailing slash is ignored | every call |
| `username`, `password` | none | HTTP basic authentication; both or neither | every call |
| `access_token` | none | bearer token; not together with basic | every call |
| `timeout` | `30.0` | seconds; a number, `(connect, read)`, or `None` for no limit; not the total time of a call | every call |
| `Configuration.retries` | none (no retries) | `urllib3` retry setting: `3` repeats a connection error of any method, a read error or a 413/429/503 only of the idempotent ones | at `ApiClient(...)` |
| `Configuration.verify_ssl` | `True` | verify the TLS certificate of the engine | at `ApiClient(...)` |
| `Configuration.ssl_ca_cert`, `ca_cert_data` | none | CA certificates to trust: a file, or `ca_cert_data` as PEM text (`str`) or DER bytes | at `ApiClient(...)` |
| `Configuration.cert_file`, `key_file` | none | client certificate and key (mutual TLS) | at `ApiClient(...)` |
| `Configuration.connection_pool_maxsize` | 5 times the number of CPUs | connections kept per host | at `ApiClient(...)` |
| `Configuration.proxy`, `no_proxy`, `proxy_headers` | from the environment | see below | at `ApiClient(...)` |

The proxy is taken from the environment when `proxy` is not set: `http_proxy`, `https_proxy`, `all_proxy` and
`no_proxy` (and the system settings Python reads), and the request, with its `Authorization` header, then goes to
that proxy. User info in the proxy URL (`http://user:password@proxy`) is **ignored**; a proxy that needs
credentials gets them as headers:

```python
proxied = operaton.configuration(host)
proxied.proxy = "http://proxy.example:3128"
proxied.proxy_headers = urllib3.make_headers(proxy_basic_auth="proxy-user:proxy-password")
via_proxy = operaton.ApiClient(proxied)  # nothing is sent until a call is made
```

A client can be shared by threads: its pool is thread-safe, and 30 threads with 40 calls each got every answer
back to the right caller in a test. Do not change the configuration or the default headers of a client while
calls are running; leaving a `with operaton.ApiClient(...) as client:` block closes its connections.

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
[`compatibility/`](../../compatibility/). The integration tests run unchanged against each of them. The client is
generated from the 2.2.3 document and does not know which operations an older minor offers: a call to one that a
minor lacks gets the engine's answer as an `ApiException`. On each minor the tests run the scenarios of
[`docs/conventions/clients.md`](../../docs/conventions/clients.md) (deploy, start, tasks, variables, messages, external tasks, history, forms, uploads,
errors) and a sweep that calls every `GET` operation without required parameters.

## Example

[`example/`](example/): an invoice approval: deploys the BPMN model, starts two invoices with typed variables,
finds the approval task, sets its due date, completes it, reads the history and handles an error;
`compose.yaml` starts an engine.

## Development

For contributors to this repository, from a clone; run the commands in `clients/python-rest`.

```bash
python3 -m venv .venv && .venv/bin/pip install -e '.[dev]'
.venv/bin/ruff format . && .venv/bin/ruff check . && .venv/bin/mypy
.venv/bin/pytest -m "not integration"
OPERATON_URL=http://localhost:8080/engine-rest OPERATON_VERSION=<engine version> .venv/bin/pytest -m integration
.venv/bin/python -m build
```

The unit tests use a local HTTP stub; the integration tests (`OPERATON_URL`, `OPERATON_VERSION`) run the scenarios
of [`docs/conventions/clients.md`](../../docs/conventions/clients.md) against a real engine, the sweep over every `GET` operation without required
parameters (taken from the generated code), the example, and every Python snippet of this README.

The generated code is never edited: `openapi/spec.properties` pins the document and the generator,
`openapi/config.yaml` the options, `openapi/templates/` the license header and `openapi/postprocess.sh` the
changes to the output, each of which fails when its text is not found exactly as often as expected.
Regenerate with `tools/rest-client/generate.sh clients/python-rest` from the repository's top folder.

Sources: the template in `openapi/templates/` is ported from OpenAPITools/openapi-generator 7.28.0 (Apache-2.0), see
`NOTICE`; the code is generated from Operaton's OpenAPI document (Apache-2.0). CI runs the stages through
`.github/scripts/client-build.sh clients/python-rest <stage>` from the top folder.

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
