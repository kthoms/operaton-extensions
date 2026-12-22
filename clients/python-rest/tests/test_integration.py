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

"""Integration tests against a real Operaton engine: ``OPERATON_URL`` (default
``http://localhost:8080/engine-rest``) and ``OPERATON_VERSION`` (the image tag). Run with
``pytest -m integration``. The same tests pass on every Operaton minor the client declares."""

from __future__ import annotations

import contextlib
import json
from collections.abc import Iterator
from datetime import datetime, timedelta, timezone

import pytest

import operaton_rest_client as sdk
from operaton_rest_client.generated import (
    CompleteExternalTaskDto,
    CompleteTaskDto,
    CorrelationMessageDto,
    DeploymentApi,
    ExternalTaskApi,
    FetchExternalTasksDto,
    FetchExternalTaskTopicDto,
    HistoricDetailApi,
    HistoricExternalTaskLogApi,
    HistoricJobLogApi,
    HistoricProcessInstanceApi,
    HistoricVariableInstanceApi,
    JobApi,
    MessageApi,
    ProcessDefinitionApi,
    ProcessInstanceApi,
    StartProcessInstanceDto,
    TaskApi,
    TaskDto,
    VariableValueDto,
    VersionApi,
)
from operaton_rest_client.generated.exceptions import (
    BadRequestException,
    NotFoundException,
)
from tests.support import (
    VERSION,
    deploy,
    deploy_resources,
    external_task_process,
    failing_job_process,
    form_process,
    message_process,
    new_client,
    png,
    required,
    timer_process,
    unique,
    user_task_process,
    wait_for,
)

pytestmark = pytest.mark.integration

UTC = timezone.utc
IST = timezone(timedelta(hours=5, minutes=30))
NEG = timezone(timedelta(hours=-3, minutes=-30))


@pytest.fixture(scope="module")
def client() -> sdk.ApiClient:
    return new_client()


@pytest.fixture
def deployments(client: sdk.ApiClient) -> Iterator[list[str]]:
    """Ids of the deployments a test made; deleted with their instances and history afterwards."""
    ids: list[str] = []
    yield ids
    for deployment_id in ids:
        with contextlib.suppress(NotFoundException):  # the test deleted it itself
            DeploymentApi(client).delete_deployment(deployment_id, cascade=True)


def start_user_task_process(
    client: sdk.ApiClient,
    deployments: list[str],
    variables: dict[str, VariableValueDto] | None = None,
) -> tuple[str, str, str]:
    """Deploy the process with one user task and start it: (key, instance id, task id)."""
    key = unique("sdk-review")
    deployment = deploy(client, key, user_task_process(key).encode())
    deployments.append(required(deployment.id, "id"))
    instance = ProcessDefinitionApi(client).start_process_instance_by_key(
        key, StartProcessInstanceDto(variables=variables or {}, business_key=unique("bk"))
    )
    assert instance.id
    task = wait_for(
        lambda: next(iter(TaskApi(client).get_tasks(process_instance_id=instance.id)), None),
        "the user task",
    )
    assert task.id
    return key, instance.id, task.id


def test_a_datetime_without_a_type_is_stored_as_a_string(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    """Pins what the README says: only `type="Date"` makes a Date variable; the engine stores the
    date-time of an untyped value as a String, in the engine's date form."""
    moment = datetime(2031, 5, 6, 7, 8, 9, 123456, IST)
    _, instance_id, _ = start_user_task_process(
        client,
        deployments,
        {
            "untyped": VariableValueDto(value=moment),
            "typed": VariableValueDto(value=moment, type="Date"),
        },
    )
    read = ProcessInstanceApi(client).get_process_instance_variables(
        instance_id, deserialize_values=False
    )
    assert read["untyped"].type == "String"
    assert read["untyped"].value == "2031-05-06T07:08:09.123+0530"
    assert read["typed"].type == "Date"


def test_the_engine_is_the_version_under_test(client: sdk.ApiClient) -> None:
    assert VERSION, "OPERATON_VERSION is not set: it names the image tag the engine runs"
    assert VersionApi(client).get_rest_api_version().version == VERSION


def test_deploy_start_with_typed_variables_and_query_the_task(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    moment = datetime(2031, 5, 6, 7, 8, 9, 123456, IST)
    variables = {
        "text": VariableValueDto(value="plain", type="String"),
        "date_text": VariableValueDto(value="2030-01-23T13:42:42.000+0200", type="String"),
        "int": VariableValueDto(value=-7, type="Integer"),
        "long": VariableValueDto(value=2**40 + 1, type="Long"),
        "big_long": VariableValueDto(value=2**63 - 1, type="Long"),
        "double": VariableValueDto(value=0.1, type="Double"),
        "double_long": VariableValueDto(value=907.3038322028689, type="Double"),
        "double_small": VariableValueDto(value=0.9046212365765801, type="Double"),
        "true": VariableValueDto(value=True, type="Boolean"),
        "nothing": VariableValueDto(value=None, type="Null"),
        "json": VariableValueDto(value='{"a": [1, 2.5, null]}', type="Json"),
        "date": VariableValueDto(value=moment, type="Date"),
    }
    key, instance_id, task_id = start_user_task_process(client, deployments, variables)

    task = TaskApi(client).get_task(task_id)
    assert task.name == "Review request"
    assert task.task_definition_key == "review"
    assert task.process_instance_id == instance_id
    assert task.created is not None and task.created.utcoffset() is not None

    read = ProcessInstanceApi(client).get_process_instance_variables(
        instance_id, deserialize_values=False
    )
    assert set(read) == set(variables)
    assert read["text"].value == "plain" and read["text"].type == "String"
    assert read["date_text"].value == "2030-01-23T13:42:42.000+0200"
    assert type(read["date_text"].value) is str
    assert read["int"].value == -7 and type(read["int"].value) is int
    assert read["long"].value == 2**40 + 1 and type(read["long"].value) is int
    assert read["big_long"].value == 2**63 - 1
    assert read["double"].value == 0.1 and type(read["double"].value) is float
    assert read["double_long"].value == 907.3038322028689
    assert read["double_small"].value == 0.9046212365765801
    assert type(read["double_long"].value) is float
    assert read["true"].value is True
    assert read["nothing"].value is None and read["nothing"].type == "Null"
    assert read["json"].value == '{"a": [1, 2.5, null]}'
    assert type(read["json"].value) is str
    assert read["date"].type == "Date"
    assert sdk.parse_datetime(str(read["date"].value)) == moment.replace(microsecond=123000)

    by_query = TaskApi(client).get_tasks(process_definition_key=key, task_definition_key="review")
    assert [t.id for t in by_query] == [task_id]
    assert TaskApi(client).get_tasks_count(process_definition_key=key).count == 1
    assert [
        t.id
        for t in TaskApi(client).get_tasks(
            process_instance_id=instance_id, process_variables="text_eq_plain"
        )
    ] == [task_id]


DUE_DATES = [
    datetime(2031, 5, 6, 7, 8, 9, 0, UTC),
    datetime(2031, 5, 6, 7, 8, 9, 123456, UTC),  # microseconds: cut off, not read as 123456 ms
    datetime(2031, 5, 6, 7, 8, 9, 999999, IST),
    datetime(2031, 5, 6, 7, 8, 9, 5000, NEG),
    datetime(2100, 12, 31, 23, 59, 59, 1000, UTC),
    datetime(1999, 12, 31, 23, 59, 59, 999000, UTC),
    datetime(1969, 12, 31, 23, 59, 59, 999999, UTC),  # before 1970
    datetime(1960, 6, 7, 8, 9, 10, 11999, IST),
]


@pytest.mark.parametrize("due", DUE_DATES, ids=lambda d: d.isoformat())
def test_due_date_is_set_read_back_and_found_by_query_equal_to_the_millisecond(
    client: sdk.ApiClient, deployments: list[str], due: datetime
) -> None:
    _, instance_id, task_id = start_user_task_process(client, deployments)
    expected = due - timedelta(microseconds=due.microsecond % 1000)  # towards the past

    TaskApi(client).update_task(task_id, task_dto=TaskDto(due=due, follow_up=due))
    task = TaskApi(client).get_task(task_id)
    assert task.due == expected
    assert task.follow_up == expected
    assert task.due is not None and task.due.utcoffset() is not None

    formatted = sdk.format_datetime(due)
    found = TaskApi(client).get_tasks(process_instance_id=instance_id, due_date=formatted)
    assert [t.id for t in found] == [task_id]
    millisecond = timedelta(milliseconds=1)
    window = TaskApi(client).get_tasks(
        process_instance_id=instance_id,
        due_after=sdk.format_datetime(expected - millisecond),
        due_before=sdk.format_datetime(expected + millisecond),
    )
    assert [t.id for t in window] == [task_id]
    after = TaskApi(client).get_tasks(
        process_instance_id=instance_id, due_after=sdk.format_datetime(expected)
    )
    assert after == []  # the instant itself is not after itself: nothing shifted
    assert [
        t.id
        for t in TaskApi(client).get_tasks(
            process_instance_id=instance_id, follow_up_date=formatted
        )
    ] == [task_id]


def test_the_engine_refuses_the_forms_the_client_never_sends(client: sdk.ApiClient) -> None:
    for text in (
        "2030-01-23T13:42:42.000Z",
        "2030-01-23T13:42:42.000+02:00",
        "2030-01-23T13:42:42+0200",
    ):
        with pytest.raises(BadRequestException) as error:
            TaskApi(client).get_tasks(due_after=text)
        assert error.value.status == 400
        assert error.value.error_type
        assert error.value.error_message


def test_complete_the_task_and_read_the_history(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    variables = {
        "amount": VariableValueDto(value=1500, type="Integer"),
        "note": VariableValueDto(value="2030-01-23T13:42:42.000+0200", type="String"),
    }
    key, instance_id, task_id = start_user_task_process(client, deployments, variables)

    TaskApi(client).complete(
        task_id,
        CompleteTaskDto(variables={"approved": VariableValueDto(value=True, type="Boolean")}),
    )
    with pytest.raises(NotFoundException) as gone:
        ProcessInstanceApi(client).get_process_instance(instance_id)
    assert gone.value.status == 404

    historic = HistoricProcessInstanceApi(client).get_historic_process_instance(instance_id)
    assert historic.state == "COMPLETED"
    assert historic.process_definition_key == key
    assert historic.start_time is not None and historic.end_time is not None
    assert historic.start_time <= historic.end_time
    assert historic.start_time.utcoffset() is not None

    by_dates = HistoricProcessInstanceApi(client).get_historic_process_instances(
        process_instance_id=instance_id,
        started_after=historic.start_time - timedelta(seconds=1),
        started_before=historic.start_time + timedelta(seconds=1),
        finished_after=historic.end_time - timedelta(seconds=1),
        finished_before=historic.end_time + timedelta(seconds=1),
    )
    assert [h.id for h in by_dates] == [instance_id]

    values = {
        v.name: v
        for v in HistoricVariableInstanceApi(client).get_historic_variable_instances(
            process_instance_id=instance_id
        )
    }
    assert set(values) == {"amount", "note", "approved"}
    assert values["amount"].value == 1500 and values["amount"].type == "Integer"
    assert values["note"].value == "2030-01-23T13:42:42.000+0200"
    assert values["approved"].value is True

    details = HistoricDetailApi(client).get_historic_details(process_instance_id=instance_id)
    assert {d.variable_name: d.value for d in details if d.variable_name} == {
        "amount": 1500,
        "note": "2030-01-23T13:42:42.000+0200",
        "approved": True,
    }
    assert all(d.time is not None and d.time.utcoffset() is not None for d in details)


def test_correlate_a_message(client: sdk.ApiClient, deployments: list[str]) -> None:
    key, message = unique("sdk-message"), unique("answer")
    deployments.append(
        required(deploy(client, key, message_process(key, message).encode()).id, "id")
    )
    instance = ProcessDefinitionApi(client).start_process_instance_by_key(
        key, StartProcessInstanceDto()
    )
    assert instance.id
    assert ProcessInstanceApi(client).get_process_instance(instance.id).ended is False

    results = MessageApi(client).deliver_message(
        CorrelationMessageDto(
            message_name=message,
            process_instance_id=instance.id,
            process_variables={"answer": VariableValueDto(value="yes", type="String")},
            result_enabled=True,
        )
    )
    assert results is not None and len(results) == 1
    assert results[0].execution is not None
    assert results[0].execution.process_instance_id == instance.id
    historic = HistoricVariableInstanceApi(client).get_historic_variable_instances(
        process_instance_id=instance.id
    )
    assert [(v.name, v.value) for v in historic] == [("answer", "yes")]
    with pytest.raises(NotFoundException):
        ProcessInstanceApi(client).get_process_instance(instance.id)

    with pytest.raises(BadRequestException) as nobody:
        MessageApi(client).deliver_message(CorrelationMessageDto(message_name=message))
    assert nobody.value.status == 400


def test_fetch_and_lock_and_complete_an_external_task(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    key, topic, worker = unique("sdk-external"), unique("topic"), unique("worker")
    deployments.append(
        required(deploy(client, key, external_task_process(key, topic).encode()).id, "id")
    )
    instance = ProcessDefinitionApi(client).start_process_instance_by_key(
        key,
        StartProcessInstanceDto(variables={"amount": VariableValueDto(value=21, type="Integer")}),
    )
    assert instance.id

    locked = wait_for(
        lambda: ExternalTaskApi(client).fetch_and_lock(
            FetchExternalTasksDto(
                worker_id=worker,
                max_tasks=5,
                topics=[
                    FetchExternalTaskTopicDto(
                        topic_name=topic, lock_duration=60000, variables=["amount"]
                    )
                ],
            )
        ),
        "the external task",
    )
    assert len(locked) == 1
    task = locked[0]
    assert task.worker_id == worker
    assert task.process_instance_id == instance.id
    assert task.variables is not None and task.variables["amount"].value == 21
    assert (
        task.lock_expiration_time is not None and task.lock_expiration_time.utcoffset() is not None
    )

    ExternalTaskApi(client).complete_external_task_resource(
        required(task.id, "id"),
        CompleteExternalTaskDto(
            worker_id=worker,
            variables={"doubled": VariableValueDto(value=42, type="Integer")},
        ),
    )
    history = HistoricVariableInstanceApi(client).get_historic_variable_instances(
        process_instance_id=instance.id, variable_name="doubled"
    )
    assert [v.value for v in history] == [42]
    with pytest.raises(NotFoundException):
        ProcessInstanceApi(client).get_process_instance(instance.id)


def test_bpmn_xml_diagram_and_binary_variable_arrive_byte_for_byte(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    key = unique("sdk-diagram")
    xml = user_task_process(key).encode()
    picture = png()
    deployment = deploy_resources(client, key, {f"{key}.bpmn": xml, f"{key}.png": picture})
    deployments.append(required(deployment.id, "id"))
    assert deployment.deployed_process_definitions
    definition = next(iter(deployment.deployed_process_definitions.values()))
    assert definition.id

    xml_dto = ProcessDefinitionApi(client).get_process_definition_bpmn20_xml(definition.id)
    assert required(xml_dto.bpmn20_xml, "BPMN XML").encode() == xml
    assert ProcessDefinitionApi(client).get_process_definition_diagram(definition.id) == picture

    resources = {
        r.name: r
        for r in DeploymentApi(client).get_deployment_resources(required(deployment.id, "id"))
    }
    assert resources[f"{key}.png"].id
    data = DeploymentApi(client).get_deployment_resource_data(
        required(deployment.id, "id"), required(resources[f"{key}.png"].id, "resource id")
    )
    assert data == picture

    instance = ProcessDefinitionApi(client).start_process_instance_by_key(
        key, StartProcessInstanceDto()
    )
    assert instance.id
    blob = bytes(range(256)) * 40 + b"\r\n\x00\xff\r\n"
    ProcessInstanceApi(client).set_process_instance_variable_binary(
        instance.id, "blob", data=("blob.bin", blob), value_type="Bytes"
    )
    assert (
        ProcessInstanceApi(client).get_process_instance_variable_binary(instance.id, "blob") == blob
    )

    variable = ProcessInstanceApi(client).get_process_instance_variable(
        instance.id, "blob", deserialize_value=False
    )
    assert variable.type == "Bytes"


def test_a_file_variable_keeps_its_file_name(client: sdk.ApiClient, deployments: list[str]) -> None:
    _, instance_id, _ = start_user_task_process(client, deployments)
    content = "größe,€\r\n1,2\r\n".encode()
    ProcessInstanceApi(client).set_process_instance_variable_binary(
        instance_id, "report", data=("report.csv", content), value_type="File"
    )
    variable = ProcessInstanceApi(client).get_process_instance_variable(
        instance_id, "report", deserialize_value=False
    )
    assert variable.type == "File"
    assert (variable.value_info or {}).get("filename") == "report.csv"
    assert (
        ProcessInstanceApi(client).get_process_instance_variable_binary(instance_id, "report")
        == content
    )


def test_the_deployment_keeps_the_name_of_its_file(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    key = unique("sdk-named")
    deployment = deploy(client, key, user_task_process(key).encode(), file_name="my-order.bpmn")
    deployments.append(required(deployment.id, "id"))
    resources = DeploymentApi(client).get_deployment_resources(required(deployment.id, "id"))
    assert [r.name for r in resources] == ["my-order.bpmn"]


def test_errors_400_and_404_carry_status_type_and_message(client: sdk.ApiClient) -> None:
    with pytest.raises(NotFoundException) as missing:
        TaskApi(client).get_task("does-not-exist")
    assert missing.value.status == 404
    assert required(missing.value.error_type, "error type").endswith("Exception")
    assert "does-not-exist" in required(missing.value.error_message, "error message")
    assert missing.value.body and "does-not-exist" in missing.value.body

    with pytest.raises(BadRequestException) as bad:
        TaskApi(client).get_tasks(due_after="yesterday")
    assert bad.value.status == 400
    assert bad.value.error_type and bad.value.error_message


def test_delete_the_deployment(client: sdk.ApiClient) -> None:
    key = unique("sdk-delete")
    deployment = deploy(client, key, user_task_process(key).encode())
    assert deployment.id
    ProcessDefinitionApi(client).start_process_instance_by_key(key, StartProcessInstanceDto())
    assert DeploymentApi(client).get_deployment(deployment.id).id == deployment.id

    DeploymentApi(client).delete_deployment(deployment.id, cascade=True)
    with pytest.raises(NotFoundException) as gone:
        DeploymentApi(client).get_deployment(deployment.id)
    assert gone.value.status == 404
    assert DeploymentApi(client).get_deployments(id=deployment.id) == []


def test_the_csv_form_of_the_reports_through_the_raw_response(client: sdk.ApiClient) -> None:
    """The generated methods read JSON: the CSV form of a report is the raw response of the
    ``*_without_preload_content`` method with an Accept header (README, section Limitations)."""
    groups = TaskApi(client).get_task_count_by_candidate_group_without_preload_content(
        _headers={"Accept": "text/csv"}
    )
    assert groups.status == 200
    assert groups.headers["Content-Type"].startswith("text/csv")
    assert groups.data.decode().splitlines()[0] == "CANDIDATE_GROUP_NAME,TASK_COUNT"

    duration = HistoricProcessInstanceApi(
        client
    ).get_historic_process_instance_duration_report_without_preload_content(
        report_type="duration", period_unit="month", _headers={"Accept": "application/csv"}
    )
    assert duration.status == 200
    assert duration.headers["Content-Type"].startswith("application/csv")
    assert duration.data.decode().splitlines()[0] == "PERIOD,PERIOD_UNIT,MINIMUM,MAXIMUM,AVERAGE"


def test_a_dotdot_path_parameter_is_refused_and_the_process_instance_survives(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    """On a real engine ``DELETE /process-instance/{id}/variables/..`` is normalised to
    ``DELETE /process-instance/{id}`` and deletes the instance, reported as a success."""
    _, instance_id, _ = start_user_task_process(client, deployments)
    for bad in ("..", ".", ""):
        with pytest.raises(ValueError, match="path parameter"):
            ProcessInstanceApi(client).delete_process_instance_variable(instance_id, bad)
    assert ProcessInstanceApi(client).get_process_instance(instance_id).ended is False
    # a name with a slash stays in its segment: the web server refuses the encoded slash (400) or
    # the engine does not find the variable (404), and the instance is untouched
    with pytest.raises(sdk.ApiException) as refused:
        ProcessInstanceApi(client).delete_process_instance_variable(instance_id, "a/b")
    assert refused.value.status in (400, 404)
    assert ProcessInstanceApi(client).get_process_instance(instance_id).ended is False


def test_the_three_text_operations_that_answer_204_return_none(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    """The document lists only 200 for these, every engine minor answers 204 for an entry without
    an exception: the answer is nothing (None), not an error and not an empty string."""
    timer_key, task_key, topic = unique("sdk-timer"), unique("sdk-ext"), unique("topic")
    deployments.append(
        required(deploy(client, timer_key, timer_process(timer_key).encode()).id, "id")
    )
    deployments.append(
        required(deploy(client, task_key, external_task_process(task_key, topic).encode()).id, "id")
    )
    timer_instance = ProcessDefinitionApi(client).start_process_instance_by_key(
        timer_key, StartProcessInstanceDto()
    )
    task_instance = ProcessDefinitionApi(client).start_process_instance_by_key(
        task_key, StartProcessInstanceDto()
    )

    (job,) = JobApi(client).get_jobs(process_instance_id=timer_instance.id)
    assert JobApi(client).get_stacktrace(required(job.id, "job id")) is None

    (job_log,) = HistoricJobLogApi(client).get_historic_job_logs(
        process_instance_id=timer_instance.id, creation_log=True
    )
    assert (
        HistoricJobLogApi(client).get_stacktrace_historic_job_log(required(job_log.id, "log id"))
        is None
    )

    (task_log,) = HistoricExternalTaskLogApi(client).get_historic_external_task_logs(
        process_instance_id=task_instance.id, creation_log=True
    )
    assert (
        HistoricExternalTaskLogApi(client).get_error_details_historic_external_task_log(
            required(task_log.id, "log id")
        )
        is None
    )


UPLOAD_NAMES = [
    "plain.bpmn",
    "with space.bpmn",
    "Pr\u00fcfung \u00e4\u20ac.bpmn",
    "it's.bpmn",
    "back\\slash.bpmn",
    "a;b.bpmn",
    "a/b.bpmn",
    "a%22b.bpmn",
    "\u00a0lead.bpmn",
    "trail\u00a0",
    "\u3000lead.bpmn",
    "trail\u3000",
    "a\u00a0=?UTF-8?Q?b?=.bpmn",
    "a=?UTF-8?Q?b?=.bpmn",
    "(=?UTF-8?Q?a=20b?=).bpmn",
    "ends with a backslash\\",
]


@pytest.mark.parametrize("name", UPLOAD_NAMES)
def test_an_upload_file_name_arrives_at_the_engine_unchanged(
    client: sdk.ApiClient, deployments: list[str], name: str
) -> None:
    key = unique("sdk-name")
    deployment = deploy(client, key, user_task_process(key).encode(), file_name=name)
    deployments.append(required(deployment.id, "id"))
    resources = DeploymentApi(client).get_deployment_resources(required(deployment.id, "id"))
    assert [r.name for r in resources] == [name]


@pytest.mark.parametrize(
    "name", ['a"b.bpmn', "a\tb.bpmn", "a\nb.bpmn", "a\x00b.bpmn", "a\x7fb.bpmn"]
)
def test_an_upload_file_name_the_engine_would_read_differently_is_refused(
    client: sdk.ApiClient, name: str
) -> None:
    with pytest.raises(ValueError, match="control character or a double quote"):
        deploy(client, "never", b"<definitions/>", file_name=name)


def test_the_stacktrace_operations_are_not_answered_406(client: sdk.ApiClient) -> None:
    """They answer text/plain: the Accept header the client sends must allow it, or the engine
    refuses every call, a failure's stacktrace included."""
    with pytest.raises(NotFoundException) as error:
        JobApi(client).get_stacktrace("no-such-job")
    assert error.value.status == 404


def test_the_stacktrace_of_a_job_that_failed_arrives_as_text(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    key = unique("sdk-failing")
    deployments.append(required(deploy(client, key, failing_job_process(key).encode()).id, "id"))
    instance = ProcessDefinitionApi(client).start_process_instance_by_key(
        key, StartProcessInstanceDto()
    )
    job = wait_for(
        lambda: next(
            iter(JobApi(client).get_jobs(process_instance_id=instance.id, with_exception=True)),
            None,
        ),
        "the failed job",
    )
    trace = JobApi(client).get_stacktrace(required(job.id, "job id"))
    assert trace is not None and "DoesNotExist" in trace and "\n" in trace
    failure_log = wait_for(
        lambda: next(
            iter(
                HistoricJobLogApi(client).get_historic_job_logs(
                    process_instance_id=instance.id, failure_log=True
                )
            ),
            None,
        ),
        "the failure entry of the job log",
    )
    logged = HistoricJobLogApi(client).get_stacktrace_historic_job_log(
        required(failure_log.id, "log id")
    )
    assert logged is not None and "DoesNotExist" in logged


FORM = '{"type":"default","id":"f","components":[{"label":"Name","type":"textfield","key":"name"}]}'


def test_a_deployed_form_answered_as_json_arrives_as_the_engine_sent_it(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    key = unique("sdk-form")
    deployment = deploy_resources(
        client, key, {f"{key}.bpmn": form_process(key, "f").encode(), "f.form": FORM.encode()}
    )
    deployments.append(required(deployment.id, "id"))
    instance = ProcessDefinitionApi(client).start_process_instance_by_key(
        key, StartProcessInstanceDto()
    )
    task = wait_for(
        lambda: next(iter(TaskApi(client).get_tasks(process_instance_id=instance.id)), None),
        "the user task",
    )
    raw_task_form = TaskApi(client).get_deployed_form_without_preload_content(
        required(task.id, "task id")
    )
    assert raw_task_form.status == 200
    sent = raw_task_form.data.decode()
    assert TaskApi(client).get_deployed_form(required(task.id, "task id")) == sent
    assert json.loads(sent) == json.loads(FORM)

    raw_start = ProcessDefinitionApi(client).get_deployed_start_form_by_key_without_preload_content(
        key
    )
    assert raw_start.status == 200
    assert (
        ProcessDefinitionApi(client).get_deployed_start_form_by_key(key) == raw_start.data.decode()
    )


def test_the_engine_ignores_a_body_field_it_does_not_know(
    client: sdk.ApiClient, deployments: list[str]
) -> None:
    """The README says so: a filter that this engine does not know does not narrow the result."""
    _, instance_id, _ = start_user_task_process(client, deployments)

    def count(body: dict[str, object]) -> int:
        request = client.param_serialize(
            method="POST",
            resource_path="/task/count",
            header_params={"Accept": "application/json", "Content-Type": "application/json"},
            body=body,
            auth_settings=["basicAuth"],
        )
        response = client.call_api(*request)
        response.read()
        return int(json.loads(response.data)["count"])

    known = count({"processInstanceId": instance_id})
    assert known == 1
    assert count({"processInstanceId": instance_id, "aFilterOfANewerEngine": "x"}) == known
