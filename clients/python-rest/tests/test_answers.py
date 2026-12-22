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
"""What an answer is: 204, text, empty files, charsets, depth, header order, nested secrets, and the
settings of the generated configuration, against the local stub."""

from __future__ import annotations

import logging
import re
import subprocess
import sys
from pathlib import Path
from typing import Any, ClassVar

import pytest
import urllib3

import operaton_rest_client as sdk
import operaton_rest_client.generated as generated
from operaton_rest_client.generated import (
    DeploymentApi,
    HistoricExternalTaskLogApi,
    HistoricJobLogApi,
    HistoricVariableInstanceApi,
    JobApi,
    ProcessDefinitionApi,
    ProcessInstanceApi,
    TaskApi,
    UserApi,
    UserCredentialsDto,
    UserDto,
    VersionApi,
)
from tests.conftest import Stub

# ------------------------------------------------------------------ 204


def test_the_three_text_operations_answered_204_return_none(
    stub: Stub, client: sdk.ApiClient
) -> None:
    for call in (
        lambda: JobApi(client).get_stacktrace("j"),
        lambda: HistoricJobLogApi(client).get_stacktrace_historic_job_log("l"),
        lambda: HistoricExternalTaskLogApi(client).get_error_details_historic_external_task_log(
            "l"
        ),
    ):
        stub.reply(None, status=204, content_type=None)
        assert call() is None


def test_an_operation_whose_document_names_204_returns_none(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply(None, status=204, content_type=None)
    assert ProcessDefinitionApi(client).get_process_definition_diagram("d") is None


@pytest.mark.parametrize(
    "call",
    [
        lambda c: TaskApi(c).get_task("t"),
        lambda c: TaskApi(c).get_tasks(),
        lambda c: ProcessInstanceApi(c).get_process_instance_variables("p"),
        lambda c: DeploymentApi(c).get_deployment_resource_data("d", "r"),
        lambda c: DeploymentApi(c).get_deployment_resources("d"),
    ],
    ids=["model", "list", "map", "bytes", "list of models"],
)
def test_a_204_for_an_operation_with_a_result_the_document_does_not_name_raises(
    stub: Stub, client: sdk.ApiClient, call: Any
) -> None:
    stub.reply(None, status=204, content_type=None)
    with pytest.raises(sdk.ApiException) as error:
        call(client)
    assert error.value.status == 204


def mypy_of(program: str, tmp_path: Path) -> subprocess.CompletedProcess[str]:
    source = tmp_path / "caller.py"
    source.write_text(program)
    return subprocess.run(
        [sys.executable, "-m", "mypy", "--strict", "--no-incremental", str(source)],
        capture_output=True,
        text=True,
        cwd=tmp_path,
        check=False,
    )


def test_the_result_of_a_stacktrace_is_optional_for_a_typed_caller(tmp_path: Path) -> None:
    header = (
        "import operaton_rest_client as operaton\n"
        "from operaton_rest_client.generated import JobApi\n"
        "client = operaton.ApiClient(operaton.configuration())\n"
    )
    unchecked = mypy_of(
        header + "print(JobApi(client).get_stacktrace('j').splitlines())\n", tmp_path
    )
    assert unchecked.returncode != 0 and "splitlines" in unchecked.stdout
    checked = mypy_of(
        header
        + "trace = JobApi(client).get_stacktrace('j')\n"
        + "print(trace.splitlines() if trace is not None else [])\n",
        tmp_path,
    )
    assert checked.returncode == 0, checked.stdout


# ------------------------------------------------------------------ text, empty files, charsets


def test_a_form_answered_as_json_arrives_as_the_engine_sent_it(
    stub: Stub, client: sdk.ApiClient
) -> None:
    text = '{"type": "default",  "components": [{"key": "a", "x": 1.0}]}'
    stub.reply(text, content_type="application/json")
    assert TaskApi(client).get_deployed_form("t1") == text
    stub.reply(text, content_type="application/json")
    assert ProcessDefinitionApi(client).get_deployed_start_form_by_key("k") == text
    stub.reply(text, content_type="application/json")
    assert ProcessDefinitionApi(client).get_deployed_start_form("d") == text


def test_a_json_object_for_a_text_operation_is_not_printed_as_a_python_dict(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply('{"a":1}', content_type="application/json")
    assert JobApi(client).get_stacktrace("j") == '{"a":1}'


def test_a_binary_operation_answered_200_without_bytes_gives_an_empty_file(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply(b"", content_type="application/octet-stream")
    assert DeploymentApi(client).get_deployment_resource_data("d", "r") == b""


@pytest.mark.parametrize("tail", ["<html>", " x", "{}", "]"])
def test_text_after_the_json_makes_the_answer_unreadable(
    stub: Stub, client: sdk.ApiClient, tail: str
) -> None:
    stub.reply("[]" + tail)
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_tasks()
    assert error.value.status == 200 and error.value.__cause__ is not None


@pytest.mark.parametrize("charset", ["hex", "base64", "zlib", "rot13", "utf-7", "no-such"])
def test_an_unusable_charset_never_costs_the_status_of_an_error(
    stub: Stub, client: sdk.ApiClient, charset: str
) -> None:
    stub.reply(b"gateway", status=500, content_type=f"text/plain; charset={charset}")
    with pytest.raises(generated.exceptions.ServiceException) as error:
        TaskApi(client).get_task("t")
    assert error.value.status == 500 and error.value.body is not None


@pytest.mark.parametrize("charset", ["hex", "base64", "no-such"])
def test_an_unusable_charset_of_a_2xx_answer_is_an_api_error(
    stub: Stub, client: sdk.ApiClient, charset: str
) -> None:
    stub.reply(b"{}", content_type=f"application/json; charset={charset}")
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t")
    assert error.value.status == 200


@pytest.mark.parametrize("status", [500, 200])
def test_a_deeply_nested_body_is_handled_like_a_broken_one(
    stub: Stub, client: sdk.ApiClient, status: int
) -> None:
    stub.reply("[" * 200_000 + "]" * 200_000, status=status)
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t")
    assert error.value.status == status


def test_a_null_element_of_a_list_or_a_map_is_not_a_result(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply([None])
    with pytest.raises(sdk.ApiException, match="null"):
        TaskApi(client).get_tasks()
    stub.reply({"a": None})
    with pytest.raises(sdk.ApiException, match="null"):
        ProcessInstanceApi(client).get_process_instance_variables("p")


# ------------------------------------------------------------------ cut short, interrupted


@pytest.mark.parametrize(
    "call",
    [
        lambda c: JobApi(c).get_stacktrace("j"),
        lambda c: DeploymentApi(c).get_deployment_resource_data("d", "r"),
        lambda c: TaskApi(c).unclaim("t"),
        lambda c: TaskApi(c).get_tasks(),
    ],
    ids=["text", "binary", "void", "list"],
)
def test_a_2xx_body_that_ends_early_is_an_error_never_a_result(stub: Stub, call: Any) -> None:
    stub.reply(b"partial", content_type="text/plain", declared_length=1000)
    client = sdk.ApiClient(sdk.configuration(stub.url, timeout=5))
    with pytest.raises(urllib3.exceptions.HTTPError):
        call(client)


def test_an_interrupt_while_the_body_is_read_ends_the_call_and_is_not_wrapped(
    stub: Stub, client: sdk.ApiClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    def interrupted(self: Any, amt: int) -> bytes:
        raise KeyboardInterrupt

    monkeypatch.setattr(urllib3.HTTPResponse, "read1", interrupted)
    stub.reply({"id": "t"})
    with pytest.raises(KeyboardInterrupt):
        TaskApi(client).get_task("t")


# ------------------------------------------------------------------ headers


def test_header_order_is_generated_then_default_then_per_call_then_content_type(
    stub: Stub,
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    client.set_default_header("Accept", "d/e")
    client.set_default_header("Content-Type", "application/json; charset=utf-8")
    TaskApi(client).set_assignee("t", {"userId": "u"})  # type: ignore[arg-type]
    assert stub.last.headers["accept"] == "d/e"
    assert stub.last.headers["content-type"] == "application/json; charset=utf-8"

    TaskApi(client).set_assignee(
        "t",
        {"userId": "u"},  # type: ignore[arg-type]
        _headers={"ACCEPT": "p/q", "content-type": "application/json;charset=UTF-8"},
    )
    assert stub.last.headers["accept"] == "p/q"
    assert stub.last.headers["content-type"] == "application/json;charset=UTF-8"
    for name in ("accept", "content-type"):
        assert [n for n, _ in stub.last.header_lines if n.lower() == name].__len__() == 1

    TaskApi(client).set_assignee(
        "t",
        {"userId": "u"},
        _content_type="application/vnd.forced+json",
        _headers={"content-type": "x/y"},  # type: ignore[arg-type]
    )
    assert stub.last.headers["content-type"] == "application/vnd.forced+json"


def test_the_generated_headers_apply_when_nothing_else_is_set(
    stub: Stub, client: sdk.ApiClient
) -> None:
    TaskApi(client).set_assignee("t", {"userId": "u"})  # type: ignore[arg-type]
    assert stub.last.headers["accept"] == "application/json"
    assert stub.last.headers["content-type"] == "application/json"


# ------------------------------------------------------------------ unsupported values


def test_a_value_of_an_unsupported_type_is_refused_naming_its_type(client: sdk.ApiClient) -> None:
    class Strange:
        pass

    with pytest.raises(ValueError, match="Strange"):
        client.sanitize_for_serialization({"value": Strange()})
    from datetime import date

    with pytest.raises(ValueError, match="date"):
        client.sanitize_for_serialization({"value": date(2030, 1, 1)})


def test_a_date_in_an_untyped_query_parameter_goes_out_in_the_engines_form(
    stub: Stub, client: sdk.ApiClient
) -> None:
    from datetime import datetime, timezone

    stub.reply([])
    HistoricVariableInstanceApi(client).get_historic_variable_instances(
        variable_value=datetime(2030, 1, 1, 12, 30, 15, 123456, tzinfo=timezone.utc)  # type: ignore[arg-type]
    )
    assert "variableValue=2030-01-01T12%3A30%3A15.123%2B0000" in stub.last.target


# ------------------------------------------------------------------ nested secrets


def models_with_a_secret_model() -> list[tuple[str, str, bool]]:
    """(model, field, in a list) for every model with a field that holds, directly or in a list or
    map, a model that has a secret (`repr=False`) field of its own, from the generated code."""
    secret_models = {
        name
        for name in generated.__all__
        if name.endswith("Dto")
        and any(info.repr is False for info in getattr(generated, name).model_fields.values())
    }
    found = []
    for name in generated.__all__:
        model = getattr(generated, name)
        if not (name.endswith("Dto") and hasattr(model, "model_fields")):
            continue
        for field, info in model.model_fields.items():
            text = str(info.annotation)
            for secret in secret_models:
                if re.search(rf"\b{secret}\b", text):
                    found.append((name, field, "List[" in text or "list[" in text))
    return found


def test_the_enumeration_finds_user_dto() -> None:
    assert ("UserDto", "credentials", False) in models_with_a_secret_model()


@pytest.mark.parametrize(("model_name", "field", "in_list"), models_with_a_secret_model())
def test_a_model_that_holds_a_secret_model_does_not_show_the_secret(
    model_name: str, field: str, in_list: bool
) -> None:
    secret = "SECRET-PASSWORD-VALUE"
    nested = UserCredentialsDto(password=secret, authenticated_user_password=secret)
    model = getattr(generated, model_name)
    values: dict[str, Any] = {field: [nested] if in_list else nested}
    instance = model.model_validate(values)
    for text in (repr(instance), str(instance), instance.to_str()):
        assert secret not in text, model_name
    assert secret in instance.to_json()


def test_user_dto_to_str_has_no_password() -> None:
    secret = "SECRETPW"
    user = UserDto(credentials=UserCredentialsDto(password=secret))
    assert secret not in user.to_str() and secret not in repr(user) and secret not in str(user)
    assert UserApi is not None


# ---------------------------------------------------------------- what retries repeat


def test_retries_repeat_a_put_after_a_read_timeout_and_send_a_post_once(stub: Stub) -> None:
    config = sdk.configuration(stub.url, timeout=(5, 0.3))
    config.retries = 3
    client = sdk.ApiClient(config)
    for _ in range(8):
        stub.reply({}, delay=1.0)
    stub.received.clear()
    with pytest.raises(urllib3.exceptions.HTTPError):
        TaskApi(client).complete("t", None)  # POST
    assert len(stub.received) == 1
    stub.received.clear()
    with pytest.raises(urllib3.exceptions.HTTPError):
        TaskApi(client).update_task("t", task_dto=None)  # PUT
    assert len(stub.received) == 4


class _CountingRetry(urllib3.Retry):
    """Counts every failed attempt the retry is told about, over all copies of it."""

    attempts: ClassVar[list[str | None]] = []

    def increment(self, method=None, *args, **kwargs):  # type: ignore[no-untyped-def]
        self.attempts.append(method)
        return super().increment(method, *args, **kwargs)


@pytest.mark.parametrize("method", ["GET", "POST", "PUT", "DELETE"])
def test_retries_repeat_a_refused_connection_for_every_method(method: str) -> None:
    import socket

    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]  # nothing listens here once the socket is closed
    config = sdk.configuration(f"http://127.0.0.1:{port}/engine-rest", timeout=2)
    config.retries = _CountingRetry(3, backoff_factor=0)
    client = sdk.ApiClient(config)
    calls = {
        "GET": lambda: TaskApi(client).get_task("t"),
        "POST": lambda: TaskApi(client).complete("t", None),
        "PUT": lambda: TaskApi(client).update_task("t", task_dto=None),
        "DELETE": lambda: TaskApi(client).delete_task("t"),
    }
    _CountingRetry.attempts.clear()
    with pytest.raises(urllib3.exceptions.HTTPError):
        calls[method]()
    assert _CountingRetry.attempts == [method] * 4


# ------------------------------------------------------------------ every setting has an effect


def test_the_credentials_token_host_and_timeout_are_read_at_every_call(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    config = client.configuration
    VersionApi(client).get_rest_api_version()
    assert "authorization" not in stub.last.headers

    config.username, config.password = "u", "p"
    VersionApi(client).get_rest_api_version()
    assert stub.last.headers["authorization"].startswith("Basic ")

    config.username = config.password = None
    config.access_token = "tok"
    VersionApi(client).get_rest_api_version()
    assert stub.last.headers["authorization"] == "Bearer tok"

    config.access_token = "tok2"
    VersionApi(client).get_rest_api_version()
    assert stub.last.headers["authorization"] == "Bearer tok2"

    config.host = stub.url + "/"  # a trailing slash and a changed host
    VersionApi(client).get_rest_api_version()
    assert stub.last.target == "/engine-rest/version"

    config.timeout = 0.2
    stub.reply({}, delay=1.0)
    with pytest.raises(urllib3.exceptions.ReadTimeoutError):
        VersionApi(client).get_rest_api_version()


def test_server_index_and_server_variables_build_the_host(stub: Stub) -> None:
    port = stub.url.split(":")[2].split("/")[0]
    config = sdk.Configuration(server_index=0, server_variables={"host": "127.0.0.1", "port": port})
    assert config.host == stub.url
    VersionApi(sdk.ApiClient(config)).get_rest_api_version()
    assert stub.last.target == "/engine-rest/version"
    with pytest.raises(ValueError, match="not both"):
        sdk.Configuration(host=stub.url, server_index=0)


def test_the_pool_settings_reach_the_pool() -> None:
    config = sdk.Configuration(
        verify_ssl=False,
        ssl_ca_cert="/nonexistent-ca.pem",
        cert_file="/nonexistent-cert.pem",
        key_file="/nonexistent-key.pem",
        assert_hostname=False,
        tls_server_name="engine.example",
        connection_pool_maxsize=7,
        socket_options=[(1, 2, 3)],
        retries=urllib3.Retry(2),
    )
    kw = sdk.ApiClient(config).rest_client.pool_manager.connection_pool_kw
    assert kw["cert_reqs"] == 0 and kw["ca_certs"] == "/nonexistent-ca.pem"
    assert kw["cert_file"] == "/nonexistent-cert.pem" and kw["key_file"] == "/nonexistent-key.pem"
    assert kw["assert_hostname"] is False and kw["server_hostname"] == "engine.example"
    assert kw["maxsize"] == 7 and kw["socket_options"] == [(1, 2, 3)]
    assert kw["retries"].total == 2


def test_the_proxy_settings_reach_the_pool() -> None:
    config = sdk.Configuration(
        host="http://engine.example/engine-rest",
        proxy="http://proxy.example:3128",
        proxy_headers=urllib3.make_headers(proxy_basic_auth="u:p"),
    )
    manager = sdk.ApiClient(config).rest_client.pool_manager
    assert isinstance(manager, urllib3.ProxyManager)
    assert manager.proxy_headers["proxy-authorization"].startswith("Basic ")
    bypass = sdk.Configuration(
        host="http://engine.example/engine-rest",
        proxy="http://proxy.example:3128",
        no_proxy="engine.example",
    )
    assert not isinstance(sdk.ApiClient(bypass).rest_client.pool_manager, urllib3.ProxyManager)


def test_debug_switches_the_package_logger(stub: Stub) -> None:
    config = sdk.Configuration(host=stub.url, debug=True)
    logger = logging.getLogger("operaton_rest_client.generated")
    assert logger.level == logging.DEBUG
    config.debug = False
    assert logger.level != logging.DEBUG


def test_every_public_setting_of_the_configuration_is_tested_for_its_effect() -> None:
    """A setting added to the generated configuration must be named in a test above."""
    import inspect

    tested = {
        "host", "username", "password", "access_token", "server_index", "server_variables",
        "ssl_ca_cert", "retries", "ca_cert_data", "cert_file", "key_file", "verify_ssl",
        "assert_hostname", "tls_server_name", "connection_pool_maxsize", "proxy", "no_proxy",
        "proxy_headers", "proxy_ssl_context", "socket_options", "timeout", "debug",
    }  # fmt: skip
    assert set(inspect.signature(sdk.Configuration).parameters) == tested

    # and a test other than this list mentions each of them
    here = Path(__file__).read_text()
    start = here.index("    tested = {")
    here = here[:start] + here[here.index("}  # fmt: skip", start) :]
    others = "".join(
        p.read_text() for p in Path(__file__).parent.glob("test_*.py") if p != Path(__file__)
    )
    for name in tested:
        assert re.search(rf"\b{name}\b", here + others), f"no test mentions {name}"


def test_credentials_of_the_configuration_are_applied_after_every_header_the_caller_sets(
    stub: Stub,
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url, access_token="configured"))
    client.set_default_header("Authorization", "Bearer from-default-header")
    VersionApi(client).get_rest_api_version(_headers={"authorization": "Bearer from-call"})
    assert stub.last.headers["authorization"] == "Bearer configured"
    assert [n for n, _ in stub.last.header_lines if n.lower() == "authorization"].__len__() == 1


def test_a_request_auth_replaces_the_configured_credentials_for_one_call(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url, access_token="configured"))
    VersionApi(client).get_rest_api_version(
        _request_auth={
            "in": "header",
            "key": "Authorization",
            "type": "bearer",
            "value": "Bearer once",
        }
    )
    assert stub.last.headers["authorization"] == "Bearer once"
    VersionApi(client).get_rest_api_version()
    assert stub.last.headers["authorization"] == "Bearer configured"


def test_an_empty_password_with_a_user_name_is_valid_basic_authentication(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url, username="demo", password=""))
    VersionApi(client).get_rest_api_version()
    import base64

    assert stub.last.headers["authorization"] == "Basic " + base64.b64encode(b"demo:").decode()


@pytest.mark.parametrize(
    "settings",
    [
        {"username": "demo"},
        {"password": "x"},
        {"username": "", "password": "x"},
        {"username": "", "password": ""},
        {"access_token": ""},
        {"access_token": "  "},
    ],
)
def test_a_missing_password_an_empty_user_name_and_an_empty_token_are_refused(
    settings: dict[str, str],
) -> None:
    with pytest.raises(ValueError):
        sdk.configuration("http://localhost:8080/engine-rest", **settings)


# ------------------------------------------------------------------ charset names


@pytest.mark.parametrize(
    "content_type",
    [
        "application/json; CHARSET=ISO-8859-1",
        "application/json; Charset=iso-8859-1",
        'application/json; charset="ISO-8859-1"',
    ],
)
def test_a_charset_parameter_is_read_without_regard_to_case(
    stub: Stub, client: sdk.ApiClient, content_type: str
) -> None:
    stub.reply('{"id": "t1", "name": "M\u00fcller"}'.encode("latin-1"), content_type=content_type)
    assert TaskApi(client).get_task("t1").name == "M\u00fcller"
    stub.reply(
        '{"type": "RestException", "message": "M\u00fcller"}'.encode("latin-1"),
        status=404,
        content_type=content_type,
    )
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert error.value.body is not None and "M\u00fcller" in error.value.body


def test_a_codec_that_turns_the_bytes_of_an_error_into_nothing_does_not_empty_the_body(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply(b"\xfcbel", status=500, content_type="text/plain; charset=punycode")
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    assert error.value.status == 500 and error.value.body


# ------------------------------------------------------------ every status outside 2xx is an error


# (100 is not here: http.client consumes a `100 Continue` itself, it is no answer)
@pytest.mark.parametrize("status", [101, 199, 300, 304, 400, 404, 500, 599, 600, 999])
def test_every_status_outside_2xx_is_an_error_for_a_model_a_void_and_a_raw_operation(
    stub: Stub, client: sdk.ApiClient, status: int
) -> None:
    for call in (
        lambda: TaskApi(client).get_task("t1"),
        lambda: TaskApi(client).unclaim("t1"),
        lambda: TaskApi(client).get_task_without_preload_content("t1"),
    ):
        stub.reply({"id": "t1"}, status=status)
        try:
            outcome = call()
        except sdk.ApiException as error:
            assert error.status == status
        except Exception:
            raise
        else:
            # the raw variant returns the response for any status, by contract
            assert hasattr(outcome, "status") and outcome.status == status
