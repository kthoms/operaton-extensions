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
"""Path parameters, redirects, unreadable answers, secrets, credentials, dates in untyped values and
timeouts, against the local stub (contract rules, docs/conventions/clients.md)."""

from __future__ import annotations

import inspect
import logging
import re
from datetime import datetime, timedelta, timezone
from urllib.parse import quote, urlsplit

import pytest

import operaton_rest_client as sdk
import operaton_rest_client.generated as generated
from operaton_rest_client.generated import (
    CompleteTaskDto,
    DeploymentApi,
    ProcessDefinitionApi,
    ProcessInstanceApi,
    StartProcessInstanceDto,
    TaskApi,
    VariableValueDto,
)
from operaton_rest_client.generated.exceptions import ApiValueError
from tests.conftest import Stub

# ------------------------------------------------------------------ 1. path parameters


def path_operations() -> list[tuple[str, str, list[str]]]:
    """(Api class, operation, argument names of the path parameters) of every operation with a
    path parameter, read from the generated code."""
    found = []
    for class_name in generated.__all__:
        if not class_name.endswith("Api"):
            continue
        api_class = getattr(generated, class_name)
        for name, function in inspect.getmembers(api_class, inspect.isfunction):
            if not (name.startswith("_") and name.endswith("_serialize")):
                continue
            names = re.findall(r"_path_params\['\w+'\] = (\w+)", inspect.getsource(function))
            if names:
                found.append((class_name, name[1 : -len("_serialize")], names))
    return found


PATH_OPERATIONS = path_operations()
IDS = [f"{c}.{n}" for c, n, _ in PATH_OPERATIONS]


def serialize(
    client: sdk.ApiClient, class_name: str, operation: str, **values: str
) -> tuple[str, str]:
    """Build the request of an operation with the given path parameters; (method, url)."""
    api = getattr(generated, class_name)(client)
    function = getattr(api, f"_{operation}_serialize")
    arguments = {
        name: values.get(name)
        for name in inspect.signature(function).parameters
        if not name.startswith("_")
    }
    method, url, *_ = function(
        **arguments, _request_auth=None, _content_type=None, _headers=None, _host_index=0
    )
    return method, url


def test_the_table_covers_every_operation_with_a_path_parameter() -> None:
    assert len(PATH_OPERATIONS) > 100
    assert "delete_process_instance_variable" in {n for _, n, _ in PATH_OPERATIONS}


@pytest.mark.parametrize(("class_name", "operation", "names"), PATH_OPERATIONS, ids=IDS)
@pytest.mark.parametrize("bad", ["", ".", ".."], ids=["empty", "dot", "dotdot"])
def test_an_empty_dot_or_dotdot_path_parameter_is_refused_for_every_operation(
    client: sdk.ApiClient, class_name: str, operation: str, names: list[str], bad: str
) -> None:
    for name in names:
        values = dict.fromkeys(names, "ok")
        values[name] = bad
        with pytest.raises(ValueError, match="path parameter"):
            serialize(client, class_name, operation, **values)


NASTY = "a/b c%?#\u00fc\u00df&=+;:@"


@pytest.mark.parametrize(("class_name", "operation", "names"), PATH_OPERATIONS, ids=IDS)
def test_every_other_character_stays_in_its_segment_for_every_operation(
    client: sdk.ApiClient, class_name: str, operation: str, names: list[str]
) -> None:
    _, plain = serialize(client, class_name, operation, **dict.fromkeys(names, "x"))
    _, nasty = serialize(client, class_name, operation, **dict.fromkeys(names, NASTY))
    parts = urlsplit(nasty)
    assert parts.query == "" and parts.fragment == ""
    assert parts.path.count("/") == urlsplit(plain).path.count("/")
    assert quote(NASTY, safe="") in nasty


def test_a_dotdot_variable_name_does_not_delete_the_process_instance(
    stub: Stub, client: sdk.ApiClient
) -> None:
    with pytest.raises(ValueError, match="path parameter"):
        ProcessInstanceApi(client).delete_process_instance_variable("some-id", "..")
    assert stub.received == []


def test_a_path_parameter_with_special_characters_reaches_the_engine_in_one_segment(
    stub: Stub, client: sdk.ApiClient
) -> None:
    TaskApi(client).get_task("a/b c%?#\u00fc")
    assert stub.last.target == "/engine-rest/task/a%2Fb%20c%25%3F%23%C3%BC"


def test_the_encoding_of_path_parameters_cannot_be_changed_by_the_configuration(
    stub: Stub,
) -> None:
    with pytest.raises(TypeError):
        sdk.Configuration(host=stub.url, safe_chars_for_path_param="/")  # type: ignore[call-arg]
    config = sdk.configuration(stub.url)
    TaskApi(sdk.ApiClient(config)).get_task("a/b")
    assert stub.last.target == "/engine-rest/task/a%2Fb"


# ------------------------------------------------------------------ 2. redirects


@pytest.mark.parametrize("status", [301, 302, 303, 307, 308])
@pytest.mark.parametrize("retries", [None, 3])
def test_a_redirect_is_an_error_with_its_status(
    stub: Stub, status: int, retries: int | None
) -> None:
    config = sdk.configuration(stub.url, access_token="tok")
    config.retries = retries
    client = sdk.ApiClient(config)
    stub.reply(None, status=status, content_type=None)
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).complete("t1", complete_task_dto=CompleteTaskDto())
    assert error.value.status == status
    assert error.value.headers is not None
    assert len(stub.received) == 1  # nothing was sent again, to this host or to another
    assert stub.last.method == "POST"


# ------------------------------------------------------------------ 3. unreadable answers


@pytest.mark.parametrize(
    ("content_type", "body"),
    [
        ("text/html", "<html>log in</html>"),
        ("application/json", "{broken"),
        ("application/json", "[1, 2]"),
    ],
)
def test_an_unreadable_answer_names_status_url_and_body_and_keeps_the_cause(
    stub: Stub, client: sdk.ApiClient, content_type: str, body: str
) -> None:
    stub.reply(body, content_type=content_type)
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    text = str(error.value)
    assert error.value.status == 200 and "200" in text
    assert stub.url + "/task/t1" in text
    assert body in text and error.value.body == body
    assert error.value.__cause__ is not None


# ------------------------------------------------------------------ 4. secrets

TOKEN = "tok-SECRET-0123456789"
PASSWORD = "pw-SECRET-0123456789"


def everything_about(error: BaseException) -> str:
    """The message, repr and the whole chain of causes and contexts of an error."""
    parts = []
    seen: BaseException | None = error
    while seen is not None:
        parts += [str(seen), repr(seen), repr(seen.args)]
        seen = seen.__cause__ or seen.__context__
    return "\n".join(parts)


@pytest.mark.parametrize(
    "host",
    [
        f"http://user:{PASSWORD}@localhost:8080/engine-rest",
        f"http://{TOKEN}@localhost:8080/engine-rest",
        f"http://localhost:8080/engine-rest?token={TOKEN}",
        f"http://localhost:8080/engine-rest#{TOKEN}",
        f"localhost:8080/{TOKEN}",
        f"ftp://u:{PASSWORD}@localhost/engine-rest",
    ],
    ids=["userinfo", "token-as-user", "query", "fragment", "no-scheme", "ftp"],
)
def test_a_bad_base_url_is_refused_without_echoing_it(host: str) -> None:
    with pytest.raises(ValueError) as error:
        sdk.configuration(host)
    assert "SECRET" not in everything_about(error.value)


def test_user_info_in_the_base_url_points_to_basic_authentication() -> None:
    with pytest.raises(ValueError, match="username and password"):
        sdk.configuration(f"http://u:{PASSWORD}@localhost/engine-rest")


def test_a_configuration_made_by_hand_with_user_info_is_refused_before_a_request(
    stub: Stub,
) -> None:
    parts = urlsplit(stub.url)
    host = f"{parts.scheme}://u:{PASSWORD}@{parts.netloc}{parts.path}"
    client = sdk.ApiClient(sdk.Configuration(host=host))
    with pytest.raises(ValueError) as error:
        TaskApi(client).get_task("t1")
    assert "SECRET" not in everything_about(error.value)
    assert stub.received == []
    assert "SECRET" not in repr(client.configuration) + str(client.configuration)


@pytest.mark.parametrize(
    "arguments",
    [
        {"access_token": f"{TOKEN}\r\nX-Injected: 1"},
        {"access_token": f"{TOKEN}\n"},
        {"username": "demo", "password": f"{PASSWORD}\r\nX: 1"},
        {"username": f"de\nmo{TOKEN}", "password": "x"},
        {"username": f"de:mo{TOKEN}", "password": "x"},
    ],
    ids=["token-crlf", "token-lf", "password-crlf", "user-lf", "user-colon"],
)
def test_a_credential_with_a_line_break_is_refused_without_echoing_it(
    stub: Stub, arguments: dict[str, str]
) -> None:
    with pytest.raises(ValueError) as error:
        sdk.configuration(stub.url, **arguments)
    assert "SECRET" not in everything_about(error.value)
    # also when it is set on the generated configuration
    config = sdk.Configuration(host=stub.url, **arguments)
    with pytest.raises(ApiValueError) as late:
        TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert "SECRET" not in everything_about(late.value)
    assert stub.received == []


def test_no_representation_of_the_configuration_holds_a_credential() -> None:
    for config in (
        sdk.configuration(access_token=TOKEN),
        sdk.configuration(username="demo", password=PASSWORD),
    ):
        text = repr(config) + str(config) + config.to_debug_report()
        assert "SECRET" not in text
        assert "demo" not in text


def test_an_error_answer_does_not_carry_the_request_credentials(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url, access_token=TOKEN))
    stub.reply({"type": "X", "message": "denied"}, status=403)
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert "SECRET" not in everything_about(error.value)


def test_debug_mode_logs_no_credential(
    stub: Stub, caplog: pytest.LogCaptureFixture, capfd: pytest.CaptureFixture[str]
) -> None:
    config = sdk.configuration(stub.url, access_token=TOKEN)
    config.debug = True
    try:
        with caplog.at_level(logging.DEBUG):
            TaskApi(sdk.ApiClient(config)).get_task("t1")
    finally:
        config.debug = False
    captured = capfd.readouterr()
    assert TOKEN not in caplog.text + captured.out + captured.err
    assert stub.last.headers["authorization"] == f"Bearer {TOKEN}"


# ------------------------------------------------------------------ 5. incomplete credentials


@pytest.mark.parametrize(
    "arguments",
    [
        {"username": "demo"},
        {"password": "x"},
        {"username": "", "password": "x"},
        {"access_token": ""},
        {"access_token": "   "},
        {"username": "demo", "password": "x", "access_token": "t"},
    ],
    ids=["user-only", "password-only", "empty-user", "empty-token", "blank-token", "both"],
)
def test_incomplete_credentials_are_refused_and_never_sent_as_an_anonymous_call(
    stub: Stub, arguments: dict[str, str]
) -> None:
    with pytest.raises(ValueError):
        sdk.configuration(stub.url, **arguments)
    with pytest.raises(ApiValueError):
        TaskApi(sdk.ApiClient(sdk.Configuration(host=stub.url, **arguments))).get_task("t1")
    assert stub.received == []


def test_a_credential_that_is_none_is_no_credential_and_sends_no_header(stub: Stub) -> None:
    config = sdk.configuration(stub.url, username=None, access_token=None)
    TaskApi(sdk.ApiClient(config)).get_task("t")
    assert "authorization" not in stub.last.headers


# ------------------------------------------------------------------ 6. dates in untyped values

AWARE = datetime(2030, 1, 23, 13, 42, 42, 999999, timezone(timedelta(hours=2)))
EXPECTED = "2030-01-23T13:42:42.999+0200"


def test_a_datetime_inside_an_untyped_value_is_sent_in_the_engines_form(
    stub: Stub, client: sdk.ApiClient
) -> None:
    for value in (AWARE, [AWARE], {"a": {"b": [AWARE]}}):
        dto = StartProcessInstanceDto(variables={"v": VariableValueDto(value=value, type="Json")})
        ProcessDefinitionApi(client).start_process_instance_by_key(
            "p", start_process_instance_dto=dto
        )
        text = stub.last.body.decode()
        assert EXPECTED in text
        assert "T13:42:42.999999" not in text and "+02:00" not in text


def test_a_naive_datetime_inside_an_untyped_value_is_refused_and_nothing_is_sent(
    stub: Stub, client: sdk.ApiClient
) -> None:
    naive = datetime(2030, 1, 23, 13, 42, 42)
    for value in (naive, [naive], {"a": {"b": [naive]}}):
        dto = CompleteTaskDto(variables={"v": VariableValueDto(value=value, type="Json")})
        with pytest.raises(ValueError, match="no time zone"):
            TaskApi(client).complete("t1", complete_task_dto=dto)
    assert stub.received == []


# ------------------------------------------------------------------ 7. timeouts


@pytest.mark.parametrize(
    "timeout",
    [
        float("nan"),
        float("inf"),
        1e30,
        True,
        "5",
        (1.0, 2.0, 3.0),
        (1.0, float("nan")),
        (True, 1.0),
        0,
        -1,
    ],
)
def test_a_timeout_the_platform_cannot_represent_is_refused(timeout: object) -> None:
    with pytest.raises(ValueError):
        sdk.configuration(timeout=timeout)  # type: ignore[arg-type]


def test_a_bad_timeout_assigned_later_is_refused_before_a_request(stub: Stub) -> None:
    config = sdk.configuration(stub.url)
    config.timeout = 1e30
    with pytest.raises(ValueError, match="timeout"):
        TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert stub.received == []


def test_a_bad_timeout_of_one_call_is_refused_before_a_request(
    stub: Stub, client: sdk.ApiClient
) -> None:
    with pytest.raises(ValueError):
        TaskApi(client).get_task("t1", _request_timeout=1e30)
    assert stub.received == []


def test_a_long_but_representable_timeout_is_accepted(stub: Stub) -> None:
    TaskApi(sdk.ApiClient(sdk.configuration(stub.url, timeout=3600))).get_task("t1")
    TaskApi(sdk.ApiClient(sdk.configuration(stub.url, timeout=(3.05, 600)))).get_task("t1")
    assert len(stub.received) == 2


def test_an_upload_is_untouched_by_the_checks(stub: Stub, client: sdk.ApiClient) -> None:
    DeploymentApi(client).create_deployment(data=("p.bpmn", b"<definitions/>"))
    assert b'filename="p.bpmn"' in stub.last.body


# ------------------------------------------------------------------ 8. untyped values


@pytest.mark.parametrize("value", ["text", 7, 1.5, True, False, None, {"a": 1}, [1, "b"]])
def test_the_values_the_document_types_as_object_read_and_write_any_json(
    stub: Stub, client: sdk.ApiClient, value: object
) -> None:
    from operaton_rest_client.generated import (
        HistoricDecisionInputInstanceDto,
        HistoricDecisionOutputInstanceDto,
        HistoricDetailApi,
        HistoricDetailDto,
        HistoricVariableInstanceApi,
        HistoricVariableInstanceQueryDto,
    )

    for model in (HistoricDecisionInputInstanceDto, HistoricDecisionOutputInstanceDto):
        assert model.from_dict({"value": value}).value == value  # type: ignore[attr-defined]
    detail = HistoricDetailDto.from_dict({"value": value, "fieldValue": value})
    assert detail.value == value and detail.field_value == value
    stub.reply([{"value": value, "variableName": "v"}])
    assert HistoricDetailApi(client).get_historic_details()[0].value == value
    assert HistoricVariableInstanceQueryDto(variable_value=value).variable_value == value
    if isinstance(value, str | int | float | bool):
        stub.reply([])
        HistoricVariableInstanceApi(client).get_historic_variable_instances(variable_value=value)
        sent = dict(stub.last.query)["variableValue"]
        assert sent == (str(value).lower() if isinstance(value, bool) else str(value))


# ------------------------------------------------------------------ 9. NaN, Infinity, uploads


@pytest.mark.parametrize("number", [float("nan"), float("inf"), float("-inf")])
def test_nan_and_infinity_in_a_body_are_refused_and_never_sent(
    stub: Stub, client: sdk.ApiClient, number: float
) -> None:
    dto = CompleteTaskDto(variables={"v": VariableValueDto(value=number, type="Double")})
    with pytest.raises(ValueError, match="JSON"):
        TaskApi(client).complete("t1", complete_task_dto=dto)
    with pytest.raises(ValueError, match="JSON"):
        dto.to_json()
    assert stub.received == []


@pytest.mark.parametrize("content", [None, "text", 5, 1.5, ["x"], bytearray(b"x")])
def test_upload_content_of_a_wrong_type_or_null_is_refused(
    stub: Stub, client: sdk.ApiClient, content: object
) -> None:
    with pytest.raises(ValueError):
        DeploymentApi(client).create_deployment(data=("p.bpmn", content))  # type: ignore[arg-type]
    assert stub.received == []


# ------------------------------------------------------------------ 10. every way to build a client


def test_a_header_value_with_a_line_break_is_refused_without_echoing_it(
    stub: Stub, client: sdk.ApiClient
) -> None:
    client.set_default_header("X-Token", f"{TOKEN}\r\nX-Injected: 1")
    with pytest.raises(ValueError) as error:
        TaskApi(client).get_task("t1")
    assert "SECRET" not in everything_about(error.value)
    assert "X-Token" in str(error.value)
    assert stub.received == []


def test_a_per_call_header_with_a_line_break_is_refused(stub: Stub, client: sdk.ApiClient) -> None:
    with pytest.raises(ValueError) as error:
        TaskApi(client).get_task("t1", _headers={"X-Token": f"{TOKEN}\n"})
    assert "SECRET" not in everything_about(error.value)
    assert stub.received == []


def test_the_default_configuration_is_checked_like_any_other(stub: Stub) -> None:
    config = sdk.Configuration(host=f"http://u:{PASSWORD}@localhost/engine-rest")
    for client in (sdk.ApiClient(config), sdk.ApiClient()):
        client.configuration.host = f"http://u:{PASSWORD}@localhost/engine-rest"
        with pytest.raises(ValueError) as error:
            TaskApi(client).get_task("t1")
        assert "SECRET" not in everything_about(error.value)
