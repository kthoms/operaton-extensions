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
"""Unreadable answers of every shape, secrets in text forms, encodings of credentials and headers,
error bodies, redirects, settings and uploads, against the local stub."""

from __future__ import annotations

import base64
import inspect
import re
import socket
import threading
from datetime import date, datetime, timezone
from decimal import Decimal
from pathlib import Path

import pytest
import urllib3

import operaton_rest_client as sdk
import operaton_rest_client.generated as generated
from operaton_rest_client.dates import parse_datetime
from operaton_rest_client.generated import (
    BasicUserCredentialsDto,
    DecisionDefinitionApi,
    FilterApi,
    HistoricVariableInstanceApi,
    PasswordPolicyRequestDto,
    ProcessDefinitionApi,
    ProcessInstanceApi,
    StartProcessInstanceDto,
    TaskApi,
    UserApi,
    UserCredentialsDto,
    VariableValueDto,
    VersionApi,
)
from operaton_rest_client.generated.exceptions import ApiValueError
from tests.conftest import Stub

GENERATED = Path(generated.__file__).parent

# ------------------------------------------------------------------ shapes of a 2xx answer

# one operation for each kind of result: model, list of models, map of models, an untyped object
# (a list of strings has its own test below)
RESULTS = {
    "model": lambda c: TaskApi(c).get_task("t1"),
    "list of models": lambda c: TaskApi(c).get_tasks(),
    "map of models": lambda c: ProcessInstanceApi(c).get_process_instance_variables("p1"),
    "untyped": lambda c: FilterApi(c).execute_filter_single_result("f1"),
}

# an answer that is valid JSON of the wrong shape, or no JSON at all
BAD_ANSWERS = {
    "empty object": ("{}", "application/json"),
    "empty array": ("[]", "application/json"),
    "array of strings": ('["x"]', "application/json"),
    "array of objects": ("[{}]", "application/json"),
    "null": ("null", "application/json"),
    "empty body": ("", "application/json"),
    "string": ('"text"', "application/json"),
    "number": ("7", "application/json"),
    "html": ("<html>log in</html>", "text/html"),
    "broken json": ("{broken", "application/json"),
    "bad utf-8": (b'{"a": "\xff\xfe"}', "application/json"),
    "unknown charset": ("{}", "application/json; charset=no-such-charset"),
}

# which of the bad answers a result kind accepts: a shape it declares is not an error (`[]` is a
# list, `{}` a map; `{}` an untyped object)
ACCEPTED = {
    ("model", "empty object"),  # every property of this model is optional
    ("list of models", "empty array"),
    ("list of models", "array of objects"),
    ("map of models", "empty object"),
    ("untyped", "empty object"),
    ("untyped", "empty array"),
    ("untyped", "array of strings"),
    ("untyped", "array of objects"),
    ("untyped", "string"),
    ("untyped", "number"),
}


@pytest.mark.parametrize("answer", BAD_ANSWERS)
@pytest.mark.parametrize("kind", RESULTS)
def test_a_2xx_answer_of_another_shape_is_an_api_error_never_an_empty_result(
    stub: Stub, client: sdk.ApiClient, kind: str, answer: str
) -> None:
    body, content_type = BAD_ANSWERS[answer]
    stub.reply(body, content_type=content_type)
    if (kind, answer) in ACCEPTED:
        RESULTS[kind](client)
        return
    with pytest.raises(sdk.ApiException) as error:
        RESULTS[kind](client)
    assert error.value.status == 200
    assert stub.url in str(error.value)
    assert error.value.__cause__ is not None


def test_a_list_of_strings_answered_with_a_map_is_an_api_error(
    stub: Stub, client: sdk.ApiClient
) -> None:
    from operaton_rest_client.generated import DeploymentApi

    stub.reply({"a": 1})
    with pytest.raises(sdk.ApiException, match="JSON array"):
        DeploymentApi(client).get_registered_deployments()


# ------------------------------------------------------------------ a void operation


def test_a_void_operation_answered_with_a_web_page_is_an_api_error(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply("<html>log in</html>", content_type="text/html")
    with pytest.raises(sdk.ApiException, match="web page"):
        TaskApi(client).claim("t1", {"userId": "u"})  # type: ignore[arg-type]


def test_a_void_operation_answered_with_204_is_a_success(stub: Stub, client: sdk.ApiClient) -> None:
    stub.reply(None, status=204, content_type=None)
    assert TaskApi(client).unclaim("t1") is None


def test_an_operation_with_a_result_answered_with_a_status_the_document_does_not_name(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply({"id": "t1"}, status=202)
    with pytest.raises(sdk.ApiException, match="does not name"):
        TaskApi(client).get_task("t1")


# ------------------------------------------------------------------ unsupported content type


def test_an_unsupported_content_type_names_status_and_url(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply("x", content_type="application/pdf")
    with pytest.raises(sdk.ApiException, match="Unsupported content type") as error:
        TaskApi(client).get_task("t1")
    assert error.value.status == 200 and stub.url + "/task/t1" in str(error.value)


# ------------------------------------------------------------------ headers of an error


def test_the_headers_of_an_error_answer_are_not_in_its_text_but_readable(
    stub: Stub, client: sdk.ApiClient
) -> None:
    planted = {"Set-Cookie": "JSESSIONID=SECRET-COOKIE", "Location": "http://x/?token=SECRET-TOK"}
    stub.reply({"type": "X", "message": "m"}, status=500, headers=planted)
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    everything = "\n".join([str(error.value), repr(error.value), repr(error.value.args)])
    assert "SECRET" not in everything
    assert error.value.headers is not None
    assert error.value.headers["Set-Cookie"] == "JSESSIONID=SECRET-COOKIE"


# ------------------------------------------------------------------ 16/30. bodies of errors


def test_the_body_of_an_error_in_latin1_is_not_dropped_for_a_model_result(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply(
        "Bad gateway: fehlerhafte Antwort \u00fc".encode("latin-1"),
        status=502,
        content_type="text/plain; charset=ISO-8859-1",
    )
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert error.value.status == 502
    assert error.value.body == "Bad gateway: fehlerhafte Antwort \u00fc"


def test_the_body_of_an_error_in_latin1_is_not_dropped_for_a_binary_result(
    stub: Stub, client: sdk.ApiClient
) -> None:
    from operaton_rest_client.generated import DeploymentApi

    stub.reply(b"Bad gateway \xfc", status=502, content_type="text/html")
    with pytest.raises(sdk.ApiException) as error:
        DeploymentApi(client).get_deployment_resource_data("d", "r")
    assert error.value.status == 502
    assert error.value.body is not None and "Bad gateway" in error.value.body


def test_the_body_of_an_error_that_is_not_text_keeps_replacement_characters(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply(b"\xff\xfe broken", status=500, content_type="application/json")
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert error.value.body is not None and "broken" in error.value.body


def test_no_generated_code_swallows_an_exception() -> None:
    offenders = [
        f"{path.relative_to(GENERATED)}:{number}"
        for path in GENERATED.rglob("*.py")
        for number, line in enumerate(path.read_text().splitlines(), 1)
        if re.match(r"\s*except( Exception)?:\s*$", line)
    ]
    for offender in offenders:
        path, number = offender.split(":")
        following = (GENERATED / path).read_text().splitlines()[int(number)]
        assert following.strip() not in ("pass", "..."), offender


# ------------------------------------------------------------------ credentials


def test_basic_credentials_are_sent_as_utf8(stub: Stub) -> None:
    config = sdk.configuration(stub.url, username="user", password="p\u00e4ss\u20ac")
    VersionApi(sdk.ApiClient(config)).get_rest_api_version()
    sent = stub.last.headers["authorization"]
    assert base64.b64decode(sent.removeprefix("Basic ")) == "user:p\u00e4ss\u20ac".encode()


@pytest.mark.parametrize("token", ["t\u00f6ken", "tok\x7f", "tok\ten", "t\u20acken"])
def test_a_token_that_is_not_printable_ascii_is_refused_without_repeating_it(token: str) -> None:
    with pytest.raises(ValueError) as error:
        sdk.configuration("http://localhost:8080/engine-rest", access_token=token)
    assert token not in str(error.value) and "printable ASCII" in str(error.value)


def test_a_lone_surrogate_in_credentials_is_refused_without_the_credential() -> None:
    secret = "pw\ud800SECRET"
    with pytest.raises(ValueError) as error:
        sdk.configuration("http://localhost:8080/engine-rest", username="u", password=secret)
    text = "\n".join([str(error.value), repr(error.value), repr(error.value.__cause__)])
    assert "SECRET" not in text and error.value.__cause__ is None


@pytest.mark.parametrize("credentials", [(1, "x"), ("x", b"x"), (None, "x")])
def test_credentials_that_are_not_text_are_a_value_error(
    credentials: tuple[object, object],
) -> None:
    with pytest.raises(ValueError):
        sdk.configuration(
            "http://localhost:8080/engine-rest",
            username=credentials[0],  # type: ignore[arg-type]
            password=credentials[1],  # type: ignore[arg-type]
        )


# ------------------------------------------------------------------ headers that cannot be sent


@pytest.mark.parametrize(
    "value",
    ["a\r\nX: y", "caf\u00e9 \u20ac", 7],
    ids=["line break", "latin-1", "int"],
)
def test_a_per_call_header_that_cannot_be_sent_is_refused_with_its_name_only(
    stub: Stub, client: sdk.ApiClient, value: object
) -> None:
    with pytest.raises((ValueError, ApiValueError)) as error:
        TaskApi(client).get_task("t1", _headers={"X-Probe": value})  # type: ignore[arg-type]
    text = str(error.value)
    assert "X-Probe" in text and "caf" not in text and "bytes" not in text.replace("not a str", "")
    assert stub.received == []


def test_a_validation_error_of_an_operation_does_not_repeat_the_input(
    client: sdk.ApiClient,
) -> None:
    secret = "SECRET-TOKEN-VALUE"
    with pytest.raises(Exception) as error:
        TaskApi(client).get_task(["x", secret])  # type: ignore[arg-type]
    assert secret not in str(error.value) and secret not in repr(error.value)


def test_every_operation_hides_its_input_in_validation_errors() -> None:
    plain = sum(
        1
        for p in (GENERATED / "api").glob("*.py")
        for line in p.read_text().splitlines()
        if line.strip() == "@validate_call"
    )
    hidden = sum(
        1
        for p in (GENERATED / "api").glob("*.py")
        for line in p.read_text().splitlines()
        if line.strip() == "@validate_call(config=ConfigDict(hide_input_in_errors=True))"
    )
    assert plain == 0 and hidden > 1000


# ------------------------------------------------------------------ passwords in text forms


def password_fields() -> list[tuple[str, str]]:
    """(model, field) for every model field of the generated code with `password` in its name."""
    found = []
    for name in generated.__all__:
        model = getattr(generated, name)
        fields = getattr(model, "model_fields", None)
        if not fields or not name.endswith("Dto"):
            continue
        found += [(name, field) for field in fields if "password" in field.lower()]
    return found


def test_the_enumeration_finds_the_models_with_passwords() -> None:
    names = {model for model, _ in password_fields()}
    assert {"UserCredentialsDto", "BasicUserCredentialsDto", "PasswordPolicyRequestDto"} <= names


@pytest.mark.parametrize(("model_name", "field"), password_fields())
def test_a_password_is_in_no_text_form_of_its_model(model_name: str, field: str) -> None:
    model = getattr(generated, model_name)
    secret = "SECRET-PASSWORD-VALUE"
    # every other required field gets a value of its kind from its default or an empty string
    values = {field: secret}
    for other, info in model.model_fields.items():
        if info.is_required() and other != field:
            values[other] = ""
    instance = model.model_validate(values)
    for text in (repr(instance), str(instance), instance.to_str()):
        assert secret not in text, model_name
    # the form that is sent still holds it
    assert secret in instance.to_json()


def test_a_validation_error_of_a_model_does_not_repeat_the_password() -> None:
    secret = "SECRET-PASSWORD-VALUE"
    with pytest.raises(Exception) as error:
        UserCredentialsDto(password=[secret])  # type: ignore[arg-type]
    assert secret not in str(error.value)


def test_the_text_form_of_a_user_with_credentials_has_no_password() -> None:
    dto = BasicUserCredentialsDto(password="SECRET-PW")  # type: ignore[call-arg]
    assert "SECRET-PW" not in repr(dto)
    assert "SECRET-PW" not in repr(PasswordPolicyRequestDto(password="SECRET-PW"))


# ------------------------------------------------------------------ connection errors


def test_a_refused_connection_names_its_reason() -> None:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]
    client = sdk.ApiClient(sdk.configuration(f"http://localhost:{port}/engine-rest", timeout=5))
    with pytest.raises(urllib3.exceptions.HTTPError) as error:
        VersionApi(client).get_rest_api_version()
    text = repr(error.value) + str(error.value)
    assert re.search(r"refused|Connection refused|Errno 61|Errno 111", text), text
    assert str(port) in text or "localhost" in text


def test_a_name_that_does_not_resolve_names_its_reason() -> None:
    client = sdk.ApiClient(sdk.configuration("http://no-such-host.invalid/engine-rest", timeout=5))
    with pytest.raises(urllib3.exceptions.HTTPError) as error:
        VersionApi(client).get_rest_api_version()
    assert re.search(
        r"resolution|nodename|Name or service|Errno", repr(error.value) + str(error.value)
    )


def test_a_tls_error_is_urllib3s_own_and_names_its_reason(stub: Stub) -> None:
    # the stub speaks plain HTTP: an https client fails in the handshake
    client = sdk.ApiClient(sdk.configuration(stub.url.replace("http://", "https://"), timeout=5))
    with pytest.raises(urllib3.exceptions.HTTPError) as error:
        VersionApi(client).get_rest_api_version()
    assert not isinstance(error.value, sdk.ApiException)
    assert re.search(r"SSL|TLS|WRONG_VERSION|record", repr(error.value) + str(error.value))


# ------------------------------------------------------------------ trailing slash, headers


def test_a_host_with_a_trailing_slash_gives_no_double_slash_whatever_way_it_was_built(
    stub: Stub,
) -> None:
    by_factory = sdk.ApiClient(sdk.configuration(stub.url + "/"))
    by_hand = sdk.ApiClient(sdk.Configuration(host=stub.url + "/"))
    assigned = sdk.Configuration()
    assigned.host = stub.url + "//"
    for client in (by_factory, by_hand, sdk.ApiClient(assigned)):
        VersionApi(client).get_rest_api_version()
        assert stub.last.target == "/engine-rest/version"


@pytest.mark.parametrize("spelling", ["Content-Type", "content-type", "CONTENT-TYPE"])
def test_a_configured_header_the_client_also_sets_is_sent_once(stub: Stub, spelling: str) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    client.set_default_header(spelling, "application/json; charset=utf-8")
    TaskApi(client).set_assignee("t1", {"userId": "u"})  # type: ignore[arg-type]
    lines = [name for name, _ in stub.last.header_lines if name.lower() == "content-type"]
    assert len(lines) == 1


def test_a_per_call_header_wins_over_a_default_header(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    client.set_default_header("X-Probe", "default")
    TaskApi(client).get_task("t1", _headers={"x-probe": "call"})
    values = [value for name, value in stub.last.header_lines if name.lower() == "x-probe"]
    assert values == ["call"]


# ------------------------------------------------------------------ the pool, the timeout probe


def test_leaving_the_with_block_closes_the_connections(stub: Stub) -> None:
    with sdk.ApiClient(sdk.configuration(stub.url)) as client:
        VersionApi(client).get_rest_api_version()
        pool = client.rest_client.pool_manager
        assert len(pool.pools) == 1
    assert len(pool.pools) == 0


def test_the_timeout_check_opens_no_socket_per_call(monkeypatch: pytest.MonkeyPatch) -> None:
    from operaton_rest_client import safety

    safety.check_timeout(12.5)
    opened = []
    monkeypatch.setattr(safety.socket, "socket", lambda *a, **k: opened.append(1))
    for _ in range(50):
        safety.check_timeout(12.5)
    assert opened == []


# ------------------------------------------------------------------ untyped variable values


@pytest.mark.parametrize(
    "value",
    [b"bytes", {1, 2}, date(2030, 1, 23), [b"x"], {"a": {1}}, {"a": [date(2030, 1, 1)]}],
    ids=["bytes", "set", "date", "list with bytes", "map with set", "map with list of dates"],
)
def test_a_variable_value_the_engine_cannot_read_is_refused_clearly(
    stub: Stub, value: object
) -> None:
    with pytest.raises(ValueError):  # pydantic's ValidationError is one
        VariableValueDto(value=value, type="Object")
    assert stub.received == []


def test_a_decimal_is_sent_as_a_string_and_a_datetime_in_the_engine_form() -> None:
    body = VariableValueDto(
        value=[Decimal("1.50"), datetime(2030, 1, 23, 13, 42, 42, tzinfo=timezone.utc)]
    ).to_json()
    assert body == '{"value": ["1.50", "2030-01-23T13:42:42.000+0000"]}'


# ------------------------------------------------------------------ date-times


@pytest.mark.parametrize(
    "text",
    [
        "2030-01-23T13:42:42.000+9900",
        "2030-01-23T13:42:42.000+2500",
        "\u0662\u0660\u0663\u0660-01-23T13:42:42.000+0200",
        "2030-01-23T13:42:42.\u0660\u0660\u0660+0200",
    ],
)
def test_a_date_time_with_an_impossible_offset_or_non_ascii_digits_is_a_value_error(
    text: str,
) -> None:
    with pytest.raises(ValueError, match="date-time"):
        parse_datetime(text)


# ------------------------------------------------------------------ generated names


def test_no_generated_model_has_a_name_the_generator_made_up_and_config_yaml_does_not_pin() -> None:
    config = (Path(__file__).parent.parent / "openapi" / "config.yaml").read_text()
    pinned = set(re.findall(r":\s*(\w+Inner)\s*$", config, re.MULTILINE))
    inner = {
        name
        for name in generated.__all__
        if name.endswith("Inner") and not name.endswith("DtoInner")
    } | {name for name in generated.__all__ if name.endswith("Inner")}
    assert inner and inner <= pinned, sorted(inner - pinned)
    assert pinned <= inner, sorted(pinned - inner)


def test_the_generator_leaves_no_todo_comment_behind() -> None:
    offenders = [
        f"{path.name}:{number}"
        for path in GENERATED.rglob("*.py")
        for number, line in enumerate(path.read_text().splitlines(), 1)
        if "TODO" in line
    ]
    assert offenders == []


def test_the_documented_timeout_is_not_called_the_total_time() -> None:
    offenders = [
        path.name for path in GENERATED.rglob("*.py") if "total request" in path.read_text()
    ]
    assert offenders == []


def test_historic_variable_api_is_unchanged_by_the_shape_check(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply([])
    assert HistoricVariableInstanceApi(client).get_historic_variable_instances() == []


def test_the_signature_of_a_generated_operation_still_takes_the_request_timeout() -> None:
    assert (
        "_request_timeout"
        in inspect.signature(DecisionDefinitionApi.evaluate_decision_by_key).parameters
    )
    assert UserApi is not None


@pytest.mark.parametrize("value", [b"x", {1}], ids=["bytes", "set"])
def test_bytes_and_sets_are_refused_where_they_are_serialized(
    client: sdk.ApiClient, value: object
) -> None:
    with pytest.raises(ValueError, match="cannot be sent"):
        client.sanitize_for_serialization({"value": value})


# ------------------------------------------------------------------ threads


def test_one_client_shared_by_threads_gives_every_caller_its_own_answer(stub: Stub) -> None:
    """The README says a client can be shared by threads: 30 threads with 40 calls each."""
    shared = sdk.ApiClient(sdk.configuration(stub.url, timeout=30))
    stub.replies.clear()
    mismatches: list[str] = []
    failures: list[BaseException] = []

    def worker(number: int) -> None:
        try:
            for call in range(40):
                name = f"t{number}-{call}"
                task = TaskApi(shared).get_task(name)
                if task.id != name:
                    mismatches.append(f"{name} got {task.id}")
        except BaseException as error:
            failures.append(error)

    # the stub answers the id of the request, so that a mixed-up answer shows
    stub.echo_task_id = True
    threads = [threading.Thread(target=worker, args=(n,)) for n in range(30)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join(timeout=120)
    assert not any(thread.is_alive() for thread in threads)
    assert failures == [] and mismatches == []
    assert len(stub.received) == 30 * 40


# ---------------------------------------------------------------- redirects, short bodies, settings


@pytest.mark.parametrize("status", [301, 302, 303, 307, 308])
@pytest.mark.parametrize(
    "retries",
    [
        urllib3.Retry(3),
        urllib3.Retry(total=5, redirect=5),
        urllib3.Retry(redirect=10, allowed_methods=None),
    ],
    ids=["total", "redirect=5", "all methods"],
)
def test_a_retry_object_never_makes_a_redirect_succeed(
    stub: Stub, retries: urllib3.Retry, status: int
) -> None:
    config = sdk.configuration(stub.url)
    config.retries = retries
    stub.reply(None, status=status, content_type=None, headers={"Location": "http://127.0.0.1:1/x"})
    stub.reply({"id": "t1"})
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(sdk.ApiClient(config)).set_assignee("t1", {"userId": "u"})  # type: ignore[arg-type]
    assert error.value.status == status
    assert len(stub.received) == 1


def test_the_status_of_an_answer_with_a_cut_short_body_survives(stub: Stub) -> None:
    for status in (500, 302):
        stub.received.clear()
        stub.reply(
            b"partial",
            status=status,
            content_type="text/plain",
            headers={"Location": "http://127.0.0.1:1/x"} if status == 302 else None,
            declared_length=1000,
        )
        with pytest.raises(sdk.ApiException) as error:
            TaskApi(sdk.ApiClient(sdk.configuration(stub.url, timeout=5))).get_task("t1")
        assert error.value.status == status
        assert error.value.body == "partial"
        assert error.value.__cause__ is not None


@pytest.mark.parametrize(
    "host",
    [
        "http://user:SECRET@localhost:8080/engine-rest",
        "http://localhost/engine-rest?a=1",
        "http://localhost/engine-rest#f",
    ],
)
def test_a_host_assigned_after_construction_is_checked_again_at_the_call(
    stub: Stub, host: str
) -> None:
    config = sdk.configuration(stub.url)
    client = sdk.ApiClient(config)
    config.host = host
    with pytest.raises(ValueError) as error:
        TaskApi(client).get_task("t1")
    assert "SECRET" not in str(error.value)
    assert stub.received == []


def test_default_headers_are_not_in_the_text_form_of_the_client_or_configuration(
    stub: Stub,
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    client.set_default_header("X-Api-Token", "SECRET-HEADER")
    client.set_default_header("Cookie", "SECRET-COOKIE")
    client.cookie = "SECRET-COOKIE2"
    texts = [repr(client), str(client), repr(client.configuration), str(client.configuration)]
    assert not any("SECRET" in text for text in texts)


# ---------------------------------------------------------------- a retry that is used up


@pytest.mark.parametrize("status", [500, 502, 503])
def test_a_used_up_retry_on_a_status_returns_that_status(stub: Stub, status: int) -> None:
    retries = urllib3.Retry(total=2, status_forcelist=[500, 502, 503], backoff_factor=0)
    config = sdk.configuration(stub.url)
    config.retries = retries
    for _ in range(3):
        stub.reply(
            {"type": "RestException", "message": "down"},
            status=status,
            headers={"Retry-After": "0"},
        )
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert error.value.status == status
    assert "down" in str(error.value.body)
    assert len(stub.received) == 3


def test_a_used_up_retry_after_of_a_busy_engine_returns_the_503(stub: Stub) -> None:
    config = sdk.configuration(stub.url)
    config.retries = 2
    for _ in range(3):
        stub.reply("busy", status=503, content_type="text/plain", headers={"Retry-After": "0"})
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert error.value.status == 503 and len(stub.received) == 3


def test_the_retry_object_of_the_caller_is_not_changed(stub: Stub) -> None:
    retries = urllib3.Retry(total=1, status_forcelist=[500])
    config = sdk.configuration(stub.url)
    config.retries = retries
    stub.reply("x", status=500, content_type="text/plain")
    stub.reply("x", status=500, content_type="text/plain")
    with pytest.raises(sdk.ApiException):
        TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert config.retries is retries and retries.raise_on_status is True


def test_a_write_is_not_repeated_on_a_status_even_with_a_status_forcelist(stub: Stub) -> None:
    config = sdk.configuration(stub.url)
    config.retries = urllib3.Retry(total=3, status_forcelist=[500], backoff_factor=0)
    stub.reply("x", status=500, content_type="text/plain")
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(sdk.ApiClient(config)).set_assignee("t1", {"userId": "u"})  # type: ignore[arg-type]
    assert error.value.status == 500 and len(stub.received) == 1


def test_a_redirect_in_a_status_forcelist_is_still_not_followed(stub: Stub) -> None:
    config = sdk.configuration(stub.url)
    config.retries = urllib3.Retry(total=3, status_forcelist=[302], redirect=3, backoff_factor=0)
    for _ in range(4):
        stub.reply(
            None, status=302, content_type=None, headers={"Location": "http://127.0.0.1:1/x"}
        )
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(sdk.ApiClient(config)).get_task("t1")
    assert error.value.status == 302


# ---------------------------------------------------------------- the shape inside an answer


NESTED = {
    "list of models, an array as element": (
        lambda c: TaskApi(c).get_tasks(),
        "[[]]",
    ),
    "list of models, a string as element": (lambda c: TaskApi(c).get_tasks(), '["x"]'),
    "map of models, an array as value": (
        lambda c: ProcessInstanceApi(c).get_process_instance_variables("p1"),
        '{"a": []}',
    ),
    "map of models, a string as value": (
        lambda c: ProcessInstanceApi(c).get_process_instance_variables("p1"),
        '{"a": "x"}',
    ),
    "a map where the model has a map of models": (
        lambda c: ProcessDefinitionApi(c).start_process_instance_by_key(
            "k", StartProcessInstanceDto()
        ),
        '{"id": "p", "variables": []}',
    ),
    "an array as a value of the map of models inside a model": (
        lambda c: ProcessDefinitionApi(c).start_process_instance_by_key(
            "k", StartProcessInstanceDto()
        ),
        '{"id": "p", "variables": {"a": []}}',
    ),
    "a list of models inside a model has an array as element": (
        lambda c: ProcessDefinitionApi(c).start_process_instance_by_key(
            "k", StartProcessInstanceDto()
        ),
        '{"id": "p", "links": [[]]}',
    ),
    "a model inside a model is an array": (
        lambda c: ProcessDefinitionApi(c).start_process_instance_by_key(
            "k", StartProcessInstanceDto()
        ),
        '{"id": "p", "links": [[{}]]}',
    ),
}


@pytest.mark.parametrize("case", NESTED)
def test_an_answer_of_the_wrong_shape_inside_a_model_is_an_api_error(
    stub: Stub, client: sdk.ApiClient, case: str
) -> None:
    call, body = NESTED[case]
    stub.reply(body)
    with pytest.raises(sdk.ApiException) as error:
        call(client)
    assert error.value.status == 200 and error.value.__cause__ is not None
