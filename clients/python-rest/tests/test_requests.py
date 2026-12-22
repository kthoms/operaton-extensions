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

"""Requests and answers against a local HTTP stub: dates in body, query and form, authentication,
errors, unknown properties and enum values, text and binary answers, upload, timeouts and retries.
No engine needed."""

from __future__ import annotations

import base64
import json
from datetime import datetime, timedelta, timezone

import pytest
import urllib3

import operaton_rest_client as sdk
import operaton_rest_client.generated.api_client as api_client_module
from operaton_rest_client.generated import (
    CompleteTaskDto,
    DeploymentApi,
    ExternalTaskApi,
    HistoricProcessInstanceApi,
    ProcessDefinitionApi,
    ProcessInstanceApi,
    TaskApi,
    TaskDto,
    VariableValueDto,
)
from operaton_rest_client.generated.exceptions import (
    BadRequestException,
    ForbiddenException,
    ServiceException,
    UnauthorizedException,
)
from tests.conftest import Stub
from tests.support import required

UTC = timezone.utc
IST = timezone(timedelta(hours=5, minutes=30))
NEG = timezone(timedelta(hours=-3, minutes=-30))

# every form of the date contract: (value, what the engine reads)
DATES = [
    (datetime(2030, 1, 23, 13, 42, 42, 0, UTC), "2030-01-23T13:42:42.000+0000"),
    (datetime(2030, 1, 23, 13, 42, 42, 123456, UTC), "2030-01-23T13:42:42.123+0000"),
    (datetime(2030, 1, 23, 13, 42, 42, 0, IST), "2030-01-23T13:42:42.000+0530"),
    (datetime(2030, 1, 23, 13, 42, 42, 999999, NEG), "2030-01-23T13:42:42.999-0330"),
    (datetime(1969, 12, 31, 23, 59, 59, 999999, UTC), "1969-12-31T23:59:59.999+0000"),
    (datetime(1960, 6, 7, 8, 9, 10, 11000, IST), "1960-06-07T08:09:10.011+0530"),
]
NAIVE = datetime(2030, 1, 23, 13, 42, 42)


# ------------------------------------------------------------------------------------- dates


@pytest.mark.parametrize(("value", "text"), DATES)
def test_date_in_a_body(stub: Stub, client: sdk.ApiClient, value: datetime, text: str) -> None:
    TaskApi(client).update_task("t1", task_dto=TaskDto(due=value))
    assert stub.last.method == "PUT"
    assert stub.last.json() == {"due": text}


@pytest.mark.parametrize(("value", "text"), DATES)
def test_date_in_a_query(stub: Stub, client: sdk.ApiClient, value: datetime, text: str) -> None:
    stub.reply([])
    HistoricProcessInstanceApi(client).get_historic_process_instances(started_after=value)
    assert ("startedAfter", text) in stub.last.query


@pytest.mark.parametrize(("value", "text"), DATES)
def test_date_in_a_form_field(
    stub: Stub, client: sdk.ApiClient, value: datetime, text: str
) -> None:
    stub.reply({})
    DeploymentApi(client).create_deployment(
        deployment_activation_time=value, data=("p.bpmn", b"<definitions/>")
    )
    assert f'name="deployment-activation-time"\r\n\r\n{text}\r\n'.encode() in stub.last.body


@pytest.mark.parametrize(("value", "text"), DATES)
def test_date_in_a_task_filter_with_the_public_formatter(
    stub: Stub, client: sdk.ApiClient, value: datetime, text: str
) -> None:
    stub.reply([])
    TaskApi(client).get_tasks(due_after=sdk.format_datetime(value))
    assert ("dueAfter", text) in stub.last.query


@pytest.mark.parametrize(("value", "text"), DATES)
def test_date_inside_a_variable_value(
    stub: Stub, client: sdk.ApiClient, value: datetime, text: str
) -> None:
    dto = CompleteTaskDto(variables={"when": VariableValueDto(value=value, type="Date")})
    TaskApi(client).complete("t1", complete_task_dto=dto)
    assert stub.last.json()["variables"] == {"when": {"value": text, "type": "Date"}}
    assert json.loads(dto.to_json())["variables"]["when"]["value"] == text


def test_naive_datetime_is_refused_in_a_body(stub: Stub, client: sdk.ApiClient) -> None:
    with pytest.raises(ValueError, match="no time zone"):
        TaskApi(client).update_task("t1", task_dto=TaskDto(due=NAIVE))
    assert stub.received == []


def test_naive_datetime_is_refused_in_a_query(stub: Stub, client: sdk.ApiClient) -> None:
    with pytest.raises(ValueError, match="no time zone"):
        HistoricProcessInstanceApi(client).get_historic_process_instances(started_after=NAIVE)
    assert stub.received == []


def test_naive_datetime_is_refused_in_a_form_field(stub: Stub, client: sdk.ApiClient) -> None:
    with pytest.raises(ValueError, match="no time zone"):
        DeploymentApi(client).create_deployment(
            deployment_activation_time=NAIVE, data=("p.bpmn", b"<definitions/>")
        )
    assert stub.received == []


def test_naive_datetime_is_refused_inside_a_variable_value(
    stub: Stub, client: sdk.ApiClient
) -> None:
    with pytest.raises(ValueError, match="no time zone"):  # refused when the model is built
        VariableValueDto(value=NAIVE, type="Date")
    dto = CompleteTaskDto(variables={"when": VariableValueDto(value=1, type="Date")})
    dto.variables["when"].__dict__["value"] = NAIVE  # past the validators: still refused on send
    with pytest.raises(ValueError, match="no time zone"):
        TaskApi(client).complete("t1", complete_task_dto=dto)
    with pytest.raises(ValueError, match="no time zone"):
        dto.to_json()
    assert stub.received == []


def test_naive_datetime_is_refused_by_the_generated_serializer_for_any_object(
    client: sdk.ApiClient,
) -> None:
    for value in (NAIVE, {"a": [NAIVE]}, (NAIVE,)):
        with pytest.raises(ValueError, match="no time zone"):
            client.sanitize_for_serialization(value)


def test_dates_in_an_answer_are_read_in_every_form(stub: Stub, client: sdk.ApiClient) -> None:
    for text, expected in [
        ("2030-01-23T13:42:42.000+0200", datetime(2030, 1, 23, 11, 42, 42, tzinfo=UTC)),
        ("2030-01-23T13:42:42.000+02:00", datetime(2030, 1, 23, 11, 42, 42, tzinfo=UTC)),
        ("2030-01-23T13:42:42Z", datetime(2030, 1, 23, 13, 42, 42, tzinfo=UTC)),
        ("2030-01-23T13:42:42.123456789Z", datetime(2030, 1, 23, 13, 42, 42, 123456, tzinfo=UTC)),
    ]:
        stub.reply({"id": "t1", "due": text})
        assert TaskApi(client).get_task("t1").due == expected


def test_a_date_without_an_offset_in_an_answer_is_an_error_with_the_status(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply({"id": "t1", "due": "2030-01-23T13:42:42.000"})
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert error.value.status == 200
    assert "not a date-time with an offset" in str(error.value.reason)


# ---------------------------------------------------------------------------------- variables


def test_variable_values_keep_their_type_and_precision(stub: Stub, client: sdk.ApiClient) -> None:
    stub.reply(
        {
            "text": {"value": "2030-01-23T13:42:42.000+0200", "type": "String", "valueInfo": {}},
            "int": {"value": 5, "type": "Integer", "valueInfo": {}},
            "long": {"value": 2**62 + 1, "type": "Long", "valueInfo": {}},
            "double": {"value": 1.5, "type": "Double", "valueInfo": {}},
            "whole": {"value": 3.0, "type": "Double", "valueInfo": {}},
            "bool": {"value": True, "type": "Boolean", "valueInfo": {}},
            "null": {"value": None, "type": "Null", "valueInfo": {}},
            "json": {"value": '{"a": 1}', "type": "Json", "valueInfo": {}},
            "object": {"value": "[1, 2]", "type": "Object", "valueInfo": {"objectTypeName": "x"}},
        }
    )
    values = {
        k: v.value
        for k, v in ProcessInstanceApi(client).get_process_instance_variables("p1").items()
    }
    assert values["text"] == "2030-01-23T13:42:42.000+0200"
    assert type(values["text"]) is str
    assert values["int"] == 5 and type(values["int"]) is int
    assert values["long"] == 2**62 + 1 and type(values["long"]) is int
    assert values["double"] == 1.5
    assert values["whole"] == 3.0 and type(values["whole"]) is float
    assert values["bool"] is True
    assert values["null"] is None
    assert values["json"] == '{"a": 1}'
    assert values["object"] == "[1, 2]"


def test_variable_values_are_written_with_their_type_and_precision(
    stub: Stub, client: sdk.ApiClient
) -> None:
    variables = {
        "text": VariableValueDto(value="2030-01-23T13:42:42.000+0200", type="String"),
        "int": VariableValueDto(value=5, type="Integer"),
        "long": VariableValueDto(value=2**62 + 1, type="Long"),
        "double": VariableValueDto(value=1.5, type="Double"),
        "bool": VariableValueDto(value=False, type="Boolean"),
        "null": VariableValueDto(value=None, type="Null"),
        "json": VariableValueDto(value='{"a": null}', type="Json"),
    }
    TaskApi(client).complete("t1", complete_task_dto=CompleteTaskDto(variables=variables))
    sent = stub.last.json()["variables"]
    assert sent["text"]["value"] == "2030-01-23T13:42:42.000+0200"
    assert sent["long"]["value"] == 2**62 + 1
    assert stub.last.body.count(b"1.5") == 1
    assert sent["bool"]["value"] is False
    assert sent["null"] == {"value": None, "type": "Null"}
    assert sent["json"]["value"] == '{"a": null}'


# ------------------------------------------------------------------------------ authentication


def test_no_authentication_sends_no_authorization_header(stub: Stub) -> None:
    TaskApi(sdk.ApiClient(sdk.configuration(stub.url))).get_task("t1")
    assert "authorization" not in stub.last.headers


def test_basic_authentication(stub: Stub) -> None:
    config = sdk.configuration(stub.url, username="demo", password="p:ss")
    TaskApi(sdk.ApiClient(config)).get_task("t1")
    expected = "Basic " + base64.b64encode(b"demo:p:ss").decode()
    assert stub.last.headers["authorization"] == expected


def test_bearer_authentication(stub: Stub) -> None:
    config = sdk.configuration(stub.url, access_token="abc.def")
    TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert stub.last.headers["authorization"] == "Bearer abc.def"


def test_bearer_token_set_on_the_generated_configuration_has_effect(stub: Stub) -> None:
    config = sdk.Configuration(host=stub.url, access_token="tok")
    TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert stub.last.headers["authorization"] == "Bearer tok"


def test_a_token_assigned_later_has_effect(stub: Stub) -> None:
    config = sdk.configuration(stub.url)
    client = sdk.ApiClient(config)
    TaskApi(client).get_task("t1")
    config.access_token = "later"
    TaskApi(client).get_task("t1")
    assert "authorization" not in stub.received[0].headers
    assert stub.received[1].headers["authorization"] == "Bearer later"


@pytest.mark.parametrize(
    "arguments",
    [
        {"username": "u"},
        {"password": "p"},
        {"username": "u", "password": "p", "access_token": "t"},
        {"access_token": ""},
    ],
)
def test_a_half_or_double_authentication_is_refused(arguments: dict[str, str]) -> None:
    with pytest.raises(ValueError, match=r"(both|either|empty)"):
        sdk.configuration("http://localhost:8080/engine-rest", **arguments)


def test_the_generated_configuration_refuses_what_the_factory_refuses(stub: Stub) -> None:
    for config in (
        sdk.Configuration(host=stub.url, username="u"),
        sdk.Configuration(host=stub.url, username="u", password="p", access_token="t"),
        sdk.Configuration(host=stub.url, access_token=""),
    ):
        with pytest.raises(ValueError):
            TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert stub.received == []


def test_the_generated_configuration_offers_no_setting_without_effect() -> None:
    config = sdk.Configuration()
    for name in (
        "api_key",
        "api_key_prefix",
        "refresh_api_key_hook",
        "datetime_format",
        "date_format",
        "safe_chars_for_path_param",
        "client_side_validation",
        "server_operation_index",
        "server_operation_variables",
        "ignore_operation_servers",
    ):
        assert not hasattr(config, name), name
    assert not hasattr(config, "get_api_key_with_prefix")
    assert set(config.auth_settings()) == set()
    for name in (
        "api_key",
        "api_key_prefix",
        "datetime_format",
        "date_format",
        "safe_chars_for_path_param",
        "client_side_validation",
        "server_operation_index",
        "server_operation_variables",
        "ignore_operation_servers",
    ):
        with pytest.raises(TypeError):
            sdk.Configuration(**{name: "x"})  # type: ignore[arg-type]


@pytest.mark.parametrize(
    ("arguments", "message"),
    [
        ({"host": "localhost:8080/engine-rest"}, "http"),
        ({"host": "ftp://localhost/engine-rest"}, "http"),
        ({"timeout": 0}, "positive"),
        ({"timeout": -1.0}, "positive"),
        ({"timeout": (1.0, 0)}, "positive"),
    ],
)
def test_the_factory_refuses_a_bad_host_and_a_bad_timeout(
    arguments: dict[str, object], message: str
) -> None:
    with pytest.raises(ValueError, match=message):
        sdk.configuration(**arguments)  # type: ignore[arg-type]


def test_the_factory_strips_a_trailing_slash(stub: Stub) -> None:
    TaskApi(sdk.ApiClient(sdk.configuration(stub.url + "/"))).get_task("t1")
    assert stub.last.path == "/engine-rest/task/t1"


def test_the_client_names_itself_in_the_user_agent(stub: Stub, client: sdk.ApiClient) -> None:
    TaskApi(client).get_task("t1")
    assert stub.last.headers["user-agent"] == "operaton-rest-client-python"


# ------------------------------------------------------------------------------------- errors


def test_an_error_with_the_engines_json_body(stub: Stub, client: sdk.ApiClient) -> None:
    body = {"type": "InvalidRequestException", "message": "Task with id 'x' does not exist"}
    stub.reply(body, status=400)
    with pytest.raises(BadRequestException) as error:
        TaskApi(client).get_task("x")
    e = error.value
    assert e.status == 400
    assert json.loads(required(e.body, "body")) == body
    assert (e.error_type, e.error_message) == (body["type"], body["message"])
    assert "InvalidRequestException: Task with id 'x' does not exist" in str(e)


def test_an_error_whose_status_the_document_does_not_list_has_type_and_message(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply({"type": "AuthorizationException", "message": "no"}, status=403)
    with pytest.raises(ForbiddenException) as error:
        TaskApi(client).get_task("x")
    assert error.value.status == 403
    assert error.value.error_type == "AuthorizationException"
    assert error.value.error_message == "no"


def test_an_error_without_a_json_body_keeps_status_and_body(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply("<html>Bad Gateway</html>", status=502, content_type="text/html")
    with pytest.raises(ServiceException) as error:
        TaskApi(client).get_task("x")
    e = error.value
    assert e.status == 502
    assert e.body == "<html>Bad Gateway</html>"
    assert (e.error_type, e.error_message) == (None, None)


def test_an_error_without_any_body(stub: Stub, client: sdk.ApiClient) -> None:
    stub.reply(None, status=401, content_type=None)
    with pytest.raises(UnauthorizedException) as error:
        TaskApi(client).get_task("x")
    assert error.value.status == 401
    assert not error.value.body


def test_an_error_with_a_json_body_that_is_not_the_engines(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply({"error": "teapot"}, status=418)
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("x")
    assert error.value.status == 418
    assert json.loads(required(error.value.body, "body")) == {"error": "teapot"}
    assert error.value.error_type is None


def test_an_answer_with_an_unexpected_content_type_keeps_its_status(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply(b"%PDF-1.4", status=200, content_type="application/pdf")
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    e = error.value
    assert e.status == 200
    assert "application/pdf" in str(e.reason)
    assert e.body == "%PDF-1.4"


def test_an_error_answer_with_an_unexpected_content_type_keeps_its_status(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply(b"%PDF-1.4", status=409, content_type="application/pdf")
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert error.value.status == 409


def test_a_success_answer_that_is_not_json_keeps_its_status(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply("not json", status=200, content_type="application/json")
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert error.value.status == 200
    assert error.value.body == "not json"


def test_a_success_answer_that_does_not_fit_the_model_keeps_its_status(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply({"id": ["not", "a", "string"]})
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert error.value.status == 200
    assert "cannot be read" in str(error.value.reason)
    assert isinstance(error.value.__cause__, ValueError)


def test_no_content_is_none(stub: Stub, client: sdk.ApiClient) -> None:
    stub.reply(None, status=204, content_type=None)
    assert TaskApi(client).claim("t1") is None


# ------------------------------------------------------------ unknown properties and enums


def test_unknown_properties_and_enum_values_do_not_break_reading(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply(
        [
            {"id": "t1", "delegationState": "FUTURE_STATE", "brandNew": {"a": [1, 2]}},
            {"id": "t2", "delegationState": "PENDING"},
        ]
    )
    tasks = TaskApi(client).get_tasks()
    assert [t.id for t in tasks] == ["t1", "t2"]
    assert tasks[0].delegation_state == "FUTURE_STATE"
    assert tasks[1].delegation_state == "PENDING"


def test_unknown_values_survive_a_round_trip(stub: Stub, client: sdk.ApiClient) -> None:
    stub.reply({"id": "t1", "delegationState": "FUTURE_STATE", "brandNew": 1})
    task = TaskApi(client).get_task("t1")
    assert task.to_dict()["delegationState"] == "FUTURE_STATE"


def test_no_model_checks_its_enum_values() -> None:
    """The class: a value of an enum that a newer engine adds must not break reading an answer, so
    no generated model validates one (the generator writes a validator per enum property)."""
    from pydantic import BaseModel

    from operaton_rest_client.generated import models

    checked = 0
    for name, model in vars(models).items():
        if isinstance(model, type) and issubclass(model, BaseModel):
            validators = model.__pydantic_decorators__.field_validators
            assert not [v for v in validators if v.endswith("_validate_enum")], name
            checked += 1
    assert checked > 200


# --------------------------------------------------------------------- text and binary answers


def test_a_binary_answer_arrives_byte_for_byte(stub: Stub, client: sdk.ApiClient) -> None:
    payload = bytes(range(256)) * 5 + b"\r\n\x00\xff"
    for content_type in ("application/octet-stream", "image/png", "*/*"):
        stub.reply(payload, content_type=content_type)
        assert ProcessDefinitionApi(client).get_process_definition_diagram("d1") == payload
    stub.reply(payload, content_type="application/octet-stream")
    assert DeploymentApi(client).get_deployment_resource_data("d1", "r1") == payload


def test_a_text_answer_is_text_whatever_its_content_type(stub: Stub, client: sdk.ApiClient) -> None:
    form = "<html><body><form>Grüße €</form></body></html>"
    stub.reply(form.encode(), content_type="application/xhtml+xml;charset=UTF-8")
    assert TaskApi(client).get_deployed_form("t1") == form
    stacktrace = "java.lang.RuntimeException: boom\n\tat x.Y(Y.java:1)"
    stub.reply(stacktrace, content_type="text/plain;charset=UTF-8")
    assert ExternalTaskApi(client).get_external_task_error_details("e1") == stacktrace


# ----------------------------------------------------------------------------------- upload


def test_upload_keeps_the_file_name_and_the_bytes(stub: Stub, client: sdk.ApiClient) -> None:
    content = b"\xff\x00<definitions/>\r\n\xfe"
    DeploymentApi(client).create_deployment(data=("my-process.bpmn", content))
    assert b'name="data"; filename="my-process.bpmn"' in stub.last.body
    assert content in stub.last.body
    assert stub.last.headers["content-type"].startswith("multipart/form-data; boundary=")


def test_upload_of_bytes_without_a_name_is_refused(stub: Stub, client: sdk.ApiClient) -> None:
    with pytest.raises(ValueError, match="no file name"):
        DeploymentApi(client).create_deployment(data=b"<definitions/>")
    assert stub.received == []


def test_a_str_is_neither_a_path_nor_content(
    stub: Stub, client: sdk.ApiClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    def no_open(*args: object, **kwargs: object) -> None:
        raise AssertionError("a str was opened as a file")

    # only the module that builds the upload sees this `open`, not the interpreter's other code
    monkeypatch.setattr(api_client_module, "open", no_open, raising=False)
    for value in ("/etc/hostname", "<definitions/>", "p.bpmn"):
        with pytest.raises(ValueError, match="str"):
            DeploymentApi(client).create_deployment(data=value)
    assert stub.received == []


def test_upload_with_an_empty_file_name_is_refused(stub: Stub, client: sdk.ApiClient) -> None:
    with pytest.raises(ValueError, match="file name"):
        DeploymentApi(client).create_deployment(data=("", b"x"))
    assert stub.received == []


# --------------------------------------------------------------------- timeouts and retries


def test_the_default_timeout_is_set_and_documented() -> None:
    assert sdk.DEFAULT_TIMEOUT == 30.0
    assert sdk.configuration().timeout == 30.0
    assert sdk.Configuration().timeout == 30.0
    assert sdk.configuration(timeout=None).timeout is None
    assert sdk.configuration(timeout=(1.0, 2.0)).timeout == (1.0, 2.0)


def test_the_default_timeout_reaches_the_connection(
    stub: Stub, monkeypatch: pytest.MonkeyPatch
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    seen: list[object] = []
    original = client.rest_client.pool_manager.request

    def spy(*args: object, **kwargs: object) -> object:
        seen.append(kwargs.get("timeout"))
        return original(*args, **kwargs)  # type: ignore[arg-type]

    monkeypatch.setattr(client.rest_client.pool_manager, "request", spy)
    TaskApi(client).get_task("t1")
    assert [t.total for t in seen] == [30.0]  # type: ignore[attr-defined]
    TaskApi(client).get_task("t1", _request_timeout=7.0)
    assert seen[-1].total == 7.0  # type: ignore[attr-defined]


def test_a_request_that_takes_longer_than_the_timeout_fails(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url, timeout=0.3))
    stub.reply({"id": "t1"}, delay=1.5)
    with pytest.raises(urllib3.exceptions.TimeoutError):
        TaskApi(client).get_task("t1")
    assert len(stub.received) == 1  # and was not retried


def test_a_timeout_of_one_call_wins_over_the_configuration(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url, timeout=None))
    stub.reply({"id": "t1"}, delay=1.5)
    with pytest.raises(urllib3.exceptions.TimeoutError):
        TaskApi(client).get_task("t1", _request_timeout=0.3)


def test_there_are_no_retries_unless_configured(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url, timeout=2))
    for _ in range(10):
        stub.reply(drop=True)
    with pytest.raises(urllib3.exceptions.HTTPError):
        TaskApi(client).get_task("t1")
    assert len(stub.received) == 1


def test_retries_happen_when_configured(stub: Stub) -> None:
    config = sdk.Configuration(
        host=stub.url, timeout=2, retries=urllib3.Retry(total=2, backoff_factor=0)
    )
    for _ in range(10):
        stub.reply(drop=True)
    with pytest.raises(urllib3.exceptions.HTTPError):
        TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert len(stub.received) == 3


def test_a_redirect_is_not_followed(stub: Stub, client: sdk.ApiClient) -> None:
    stub.reply(None, status=302, content_type=None)
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert error.value.status == 302
    assert len(stub.received) == 1


@pytest.mark.parametrize("name", ['a"b', "a\tb", "a\rb", "a\nb", "a\x00b", "a\x1fb", "a\x7fb"])
def test_an_upload_file_name_with_a_control_character_or_a_quote_is_refused_without_a_request(
    stub: Stub, client: sdk.ApiClient, name: str
) -> None:
    with pytest.raises(ValueError, match="control character") as error:
        DeploymentApi(client).create_deployment(data=(name, b"x"))
    assert name not in str(error.value)
    assert stub.received == []


@pytest.mark.parametrize(
    "name",
    [
        " leading.bpmn",
        "trailing.bpmn ",
        " ",
        "   ",
        "=?UTF-8?Q?a=20b?=",
        "=?UTF-8?B?YWJj?=",
        "=?UTF-8?Q?a?b=20c?=.bpmn",
        "a =?UTF-8?Q?b?=.bpmn",
        "=?no-such?Q?a?=.bpmn",
        "=?UTF-8?Q?a\u00a0b?=.bpmn",
        "x =?UTF-8?B?\u00a0?=",
        "=?UTF-32?B?AAAAYQ==?=.bpmn",
        "=?IBM037?Q?a?=.bpmn",
        "=?x-MacRoman?q?a?=.bpmn",
        "=?CESU-8?Q?a?=.bpmn",
        "=?ISO8859_1?B?YQ==?=.bpmn",
        "lone\ud800surrogate.bpmn",
    ],
)
def test_an_upload_file_name_the_engine_changes_is_refused_without_a_request(
    stub: Stub, client: sdk.ApiClient, name: str
) -> None:
    with pytest.raises(ValueError, match=r"another file name|not valid text"):
        DeploymentApi(client).create_deployment(data=(name, b"x"))
    assert stub.received == []


@pytest.mark.parametrize(
    "name",
    [
        "inner space.bpmn",
        "back\\slash",
        "a/b",
        "a;b",
        "it''s",
        "%22",
        "ends\\",
        "Pr\u00fcfung.bpmn",
    ],
)
def test_an_upload_file_name_the_engine_keeps_is_sent_as_given(
    stub: Stub, client: sdk.ApiClient, name: str
) -> None:
    DeploymentApi(client).create_deployment(data=(name, b"x"))
    assert len(stub.received) == 1


def test_the_accept_header_of_a_text_operation_allows_text_and_json_for_its_errors(
    stub: Stub, client: sdk.ApiClient
) -> None:
    from operaton_rest_client.generated import JobApi

    JobApi(client).get_stacktrace("j1")
    assert stub.last.headers["accept"] == "text/plain, application/json"
    TaskApi(client).get_task("t1")
    assert stub.last.headers["accept"] == "application/json"
