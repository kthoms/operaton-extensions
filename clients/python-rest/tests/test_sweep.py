# Copyright 2026 the Operaton Extensions contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""The sweep: every ``GET`` operation of the generated client that needs no parameter is called
against a real engine with data present, and its answer is read. The list comes from the generated
code, not from a hand-written list: a new operation of a regenerated client is swept with no change
here."""

from __future__ import annotations

import inspect
from collections.abc import Iterator

import pytest

import operaton_rest_client as sdk
import operaton_rest_client.generated as generated
from operaton_rest_client.generated import (
    CompleteTaskDto,
    CorrelationMessageDto,
    DeploymentApi,
    MessageApi,
    ProcessDefinitionApi,
    StartProcessInstanceDto,
    TaskApi,
    VariableValueDto,
)
from tests.support import (
    deploy,
    external_task_process,
    message_process,
    new_client,
    required,
    unique,
    user_task_process,
    wait_for,
)

pytestmark = pytest.mark.integration

# Operations that answer with an error by design when no parameter is given, with the exact status
# and why. Checked against the engine on every minor the client declares.
ERRORS_BY_DESIGN: dict[str, tuple[int, str]] = {
    "get_historic_task_instance_report": (
        400,
        "the document leaves reportType optional; the engine refuses a report without one",
    ),
    "find_cleanup_job": (404, "the engine has no history cleanup job until one has run"),
    "find_cleanup_jobs": (404, "the engine has no history cleanup job until one has run"),
    "get_password_policy": (404, "the engine has no password policy unless one is configured"),
}


def sweepable_operations() -> list[tuple[str, str]]:
    """(Api class name, method name) of every GET operation without a required parameter, read from
    the generated code: a public method with no parameter without default, whose
    ``_<name>_serialize`` builds a GET request."""
    client = sdk.ApiClient(sdk.configuration("http://localhost:8080/engine-rest"))
    found = []
    for class_name in generated.__all__:
        if not class_name.endswith("Api"):
            continue
        api_class = getattr(generated, class_name)
        api = api_class(client)
        for name, function in inspect.getmembers(api_class, inspect.isfunction):
            if name.startswith("_") or name.endswith(
                ("_with_http_info", "_without_preload_content")
            ):
                continue
            parameters = [
                p for p in inspect.signature(function).parameters.values() if p.name != "self"
            ]
            if any(p.default is inspect.Parameter.empty for p in parameters):
                continue
            arguments = {p.name: None for p in parameters if not p.name.startswith("_")}
            serialize = getattr(api, f"_{name}_serialize")
            method, *_ = serialize(
                **arguments, _request_auth=None, _content_type=None, _headers=None, _host_index=0
            )
            if method == "GET":
                found.append((class_name, name))
    return found


OPERATIONS = sweepable_operations()


@pytest.fixture(scope="module")
def client() -> sdk.ApiClient:
    return new_client()


@pytest.fixture(scope="module")
def data_present(client: sdk.ApiClient) -> Iterator[None]:
    """Instances, a task, an external task, a message, history and a variable of every type, so
    that the answers of the queries are not all empty lists."""
    ids = []
    try:
        key = unique("sdk-sweep")
        review = deploy(client, key, user_task_process(key).encode())
        ids.append(required(review.id, "id"))
        variables = {
            "text": VariableValueDto(value="x", type="String"),
            "number": VariableValueDto(value=1.5, type="Double"),
            "big": VariableValueDto(value=2**40, type="Long"),
            "flag": VariableValueDto(value=True, type="Boolean"),
            "nothing": VariableValueDto(value=None, type="Null"),
            "json": VariableValueDto(value='{"a": 1}', type="Json"),
        }
        for _ in range(2):
            ProcessDefinitionApi(client).start_process_instance_by_key(
                key, StartProcessInstanceDto(variables=variables)
            )
        done = ProcessDefinitionApi(client).start_process_instance_by_key(
            key, StartProcessInstanceDto(variables=variables)
        )
        task = wait_for(
            lambda: next(iter(TaskApi(client).get_tasks(process_instance_id=done.id)), None),
            "a task to complete",
        )
        TaskApi(client).complete(required(task.id, "id"), CompleteTaskDto())

        message, topic = unique("sweep-message"), unique("sweep-topic")
        waiting = unique("sdk-sweep-msg")
        ids.append(
            required(deploy(client, waiting, message_process(waiting, message).encode()).id, "id")
        )
        ProcessDefinitionApi(client).start_process_instance_by_key(
            waiting, StartProcessInstanceDto()
        )
        external = unique("sdk-sweep-ext")
        ids.append(
            required(
                deploy(client, external, external_task_process(external, topic).encode()).id, "id"
            )
        )
        ProcessDefinitionApi(client).start_process_instance_by_key(
            external, StartProcessInstanceDto()
        )
        MessageApi(client).deliver_message(CorrelationMessageDto(message_name=message))
        yield
    finally:
        for deployment_id in ids:
            if deployment_id:
                DeploymentApi(client).delete_deployment(deployment_id, cascade=True)


def test_the_sweep_covers_the_get_operations_of_the_generated_client() -> None:
    assert len(OPERATIONS) > 60
    names = {name for _, name in OPERATIONS}
    assert {
        "get_tasks",
        "get_deployments",
        "get_rest_api_version",
        "get_process_definitions",
    } <= names
    assert set(ERRORS_BY_DESIGN) <= names, "an operation of the table of errors by design is gone"


@pytest.mark.parametrize(("class_name", "name"), OPERATIONS, ids=[n for _, n in OPERATIONS])
def test_get_operation_answers_and_the_answer_is_read(
    client: sdk.ApiClient, data_present: None, class_name: str, name: str
) -> None:
    operation = getattr(getattr(generated, class_name)(client), name)
    if name in ERRORS_BY_DESIGN:
        status, reason = ERRORS_BY_DESIGN[name]
        with pytest.raises(sdk.ApiException) as error:
            operation()
        assert error.value.status == status, f"{name}: {reason}"
        return
    operation()  # raises when the engine answers an error or the answer cannot be read
