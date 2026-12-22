# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""Texts that go to the engine are real text (no lone surrogate), the names of an answer's headers
are read without regard to case, and the credentials are read once per call."""

from __future__ import annotations

import threading

import pytest

import operaton_rest_client as sdk
from operaton_rest_client.generated import (
    DeploymentApi,
    PatchVariablesDto,
    ProcessInstanceApi,
    TaskApi,
    VariableValueDto,
    VersionApi,
)
from operaton_rest_client.generated.exceptions import ApiValueError

from .conftest import Stub

LONE = "a\ud800"


@pytest.mark.parametrize(
    "call",
    [
        lambda c: ProcessInstanceApi(c).get_process_instance_variable("p", LONE),
        lambda c: ProcessInstanceApi(c).delete_process_instance_variable("p", LONE),
        lambda c: TaskApi(c).get_tasks(name=LONE),
        lambda c: TaskApi(c).get_tasks(assignee_in=LONE),
        lambda c: TaskApi(c).get_tasks(process_variables=LONE),
        lambda c: TaskApi(c).set_assignee("t", {"userId": LONE}),
        lambda c: ProcessInstanceApi(c).set_process_instance_variable(
            "p", "v", VariableValueDto(value=LONE, type="String")
        ),
        lambda c: ProcessInstanceApi(c).set_process_instance_variable(
            "p", "v", VariableValueDto(value={"deep": [LONE]}, type="Json")
        ),
        lambda c: ProcessInstanceApi(c).modify_process_instance_variables(
            "p", PatchVariablesDto(modifications={LONE: VariableValueDto(value=1)})
        ),
        lambda c: DeploymentApi(c).create_deployment(deployment_name=LONE, data=("a.bpmn", b"x")),
        lambda c: DeploymentApi(c).create_deployment(data=(LONE, b"x")),
    ],
    ids=[
        "path",
        "path of a delete",
        "query",
        "query list",
        "query of a variable filter",
        "body field",
        "variable value",
        "variable value nested",
        "variable name as a key",
        "form field",
        "file name",
    ],
)
def test_a_lone_surrogate_is_refused_before_anything_is_sent(stub: Stub, call: object) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    with pytest.raises(ValueError, match=r"lone surrogate|not valid text") as error:
        call(client)  # type: ignore[operator]
    assert "ud800" not in str(error.value).lower()
    assert stub.received == []


@pytest.mark.parametrize("text", ["plain", "M\u00fcller", "emoji \U0001f600", "\ufffd", "\u00a0"])
def test_text_that_is_valid_is_sent_as_given(stub: Stub, text: str) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    TaskApi(client).set_assignee("t", {"userId": text})  # type: ignore[arg-type]
    assert stub.last.json() == {"userId": text}
    stub.reply([])
    TaskApi(client).get_tasks(name=text)
    assert stub.last.query[0][1] == text


# ------------------------------------------------------------ the names of an answer's headers


def test_the_headers_of_an_answer_are_found_without_regard_to_case(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply({"version": "1"}, headers={"x-custom-header": "v", "Retry-After": "3"})
    answer = VersionApi(client).get_rest_api_version_with_http_info()
    assert answer.headers is not None
    assert answer.headers["X-Custom-Header"] == "v" and answer.headers["RETRY-AFTER"] == "3"
    assert answer.headers.get("retry-after") == "3"


def test_the_headers_of_an_error_are_found_without_regard_to_case(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply(
        {"type": "RestException", "message": "busy"}, status=503, headers={"retry-after": "7"}
    )
    with pytest.raises(sdk.ApiException) as error:
        TaskApi(client).get_task("t1")
    headers = error.value.headers
    assert headers is not None
    assert headers["Retry-After"] == "7" and headers["RETRY-AFTER"] == "7"
    assert headers.get("rEtRy-aFtEr") == "7"


def test_the_headers_of_a_raw_answer_are_found_without_regard_to_case(
    stub: Stub, client: sdk.ApiClient
) -> None:
    stub.reply({"id": "t1"}, headers={"X-Mixed-Case": "m"})
    raw = TaskApi(client).get_task_without_preload_content("t1")
    assert raw.headers["x-mixed-case"] == "m" and raw.headers["X-MIXED-CASE"] == "m"


# ------------------------------------------------------------ credentials are read once per call


def test_a_token_cleared_while_calls_run_never_goes_out_as_an_empty_bearer(stub: Stub) -> None:
    config = sdk.configuration(stub.url, access_token="tok")
    client = sdk.ApiClient(config)
    stop = threading.Event()

    def flip() -> None:
        while not stop.is_set():
            config.access_token = None
            config.access_token = "tok"

    thread = threading.Thread(target=flip, daemon=True)
    thread.start()
    try:
        for _ in range(300):
            try:
                VersionApi(client).get_rest_api_version()
            except ApiValueError:
                continue  # a call that saw no credentials at all is refused, not sent bare
    finally:
        stop.set()
        thread.join(2)
    assert stub.received, "no call went out"
    for received in stub.received:
        assert received.headers.get("authorization") in (None, "Bearer tok")


def test_a_basic_password_cleared_while_calls_run_never_goes_out_half_set(stub: Stub) -> None:
    config = sdk.configuration(stub.url, username="u", password="p")
    client = sdk.ApiClient(config)
    stop = threading.Event()

    def flip() -> None:
        while not stop.is_set():
            config.password = None
            config.password = "p"

    thread = threading.Thread(target=flip, daemon=True)
    thread.start()
    try:
        for _ in range(300):
            try:
                VersionApi(client).get_rest_api_version()
            except ApiValueError:
                continue
    finally:
        stop.set()
        thread.join(2)
    for received in stub.received:
        assert received.headers.get("authorization") in (None, "Basic dTpw")  # u:p


class _OneShotConfiguration(sdk.Configuration):
    """A configuration whose token and password are there for the first read only, as if another
    thread cleared them right after."""

    def __init__(self, host: str) -> None:
        self._reads: dict[str, int] = {}
        super().__init__(host=host)

    def _once(self, name: str, value: str | None) -> str | None:
        self._reads[name] = self._reads.get(name, 0) + 1
        return value if self._reads[name] == 1 else None

    @property  # type: ignore[override]
    def access_token(self) -> str | None:
        return self._once("token", self.__dict__.get("_token"))

    @access_token.setter
    def access_token(self, value: str | None) -> None:
        self.__dict__["_token"] = value
        self._reads["token"] = 0


def test_the_token_is_read_once_per_call_and_goes_out_as_read(stub: Stub) -> None:
    config = _OneShotConfiguration(stub.url)
    config.access_token = "tok"
    VersionApi(sdk.ApiClient(config)).get_rest_api_version()
    assert stub.last.headers.get("authorization") == "Bearer tok"


class _OneShotHost(sdk.Configuration):
    """A configuration whose host is the real one for the first read only."""

    reads = 0
    real = ""

    @property  # type: ignore[override]
    def host(self) -> str:
        type(self).reads += 1
        return self.real if type(self).reads == 1 else "http://user:hunter2@127.0.0.1:1/x"

    @host.setter
    def host(self, value: str) -> None:
        pass


def test_the_host_is_read_once_per_call_checked_and_used_as_read(stub: Stub) -> None:
    _OneShotHost.reads = 0
    _OneShotHost.real = stub.url
    config = _OneShotHost(host=stub.url)
    _OneShotHost.reads = 0
    VersionApi(sdk.ApiClient(config)).get_rest_api_version()
    assert len(stub.received) == 1
