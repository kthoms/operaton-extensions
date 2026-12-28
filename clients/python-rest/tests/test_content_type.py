# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""A Content-Type of the caller (default header, per call) never damages a body: an upload stays
multipart with its boundary, a JSON operation keeps a JSON body, or the call is refused by name."""

from __future__ import annotations

import re
from collections.abc import Callable
from pathlib import Path
from typing import Any

import pytest

import operaton_rest_client as sdk
from operaton_rest_client import generated
from operaton_rest_client.generated import (
    DeploymentApi,
    ExecutionApi,
    ProcessInstanceApi,
    TaskApi,
    TaskAttachmentApi,
    TaskLocalVariableApi,
    TaskVariableApi,
)
from operaton_rest_client.generated.exceptions import ApiValueError

from .conftest import Stub

GENERATED = Path(generated.__file__).parent

DATA = ("a.bin", b"DATA-OF-THE-FILE")

# the six operations whose body is multipart/form-data
UPLOADS: dict[str, Callable[..., Any]] = {
    "create_deployment": lambda c, **k: DeploymentApi(c).create_deployment(
        deployment_name="n", data=DATA, **k
    ),
    "set_local_execution_variable_binary": lambda c, **k: ExecutionApi(
        c
    ).set_local_execution_variable_binary("e", "v", data=DATA, value_type="File", **k),
    "set_process_instance_variable_binary": lambda c, **k: ProcessInstanceApi(
        c
    ).set_process_instance_variable_binary("p", "v", data=DATA, value_type="File", **k),
    "add_attachment": lambda c, **k: TaskAttachmentApi(c).add_attachment(
        "t", attachment_name="n", content=DATA, **k
    ),
    "set_binary_task_local_variable": lambda c, **k: TaskLocalVariableApi(
        c
    ).set_binary_task_local_variable("t", "v", data=DATA, value_type="File", **k),
    "set_binary_task_variable": lambda c, **k: TaskVariableApi(c).set_binary_task_variable(
        "t", "v", data=DATA, value_type="File", **k
    ),
}


def test_the_table_has_every_multipart_operation_of_the_generated_code() -> None:
    found = set()
    for path in (GENERATED / "api").glob("*.py"):
        text = path.read_text()
        for match in re.finditer(r"def _(\w+)_serialize\(.*?(?=\n    def |\Z)", text, re.S):
            if "'multipart/form-data'" in match.group(0):
                found.add(match.group(1))
    assert found == set(UPLOADS), found ^ set(UPLOADS)


def _is_multipart_with_the_file(stub: Stub) -> None:
    content_type = stub.last.headers["content-type"]
    assert content_type.startswith("multipart/form-data; boundary=")
    boundary = content_type.split("boundary=")[1]
    assert stub.last.body.count(f"--{boundary}".encode()) >= 2
    assert DATA[1] in stub.last.body and b'filename="a.bin"' in stub.last.body


WRONG_DEFAULTS = [
    "application/json",
    "application/json; charset=utf-8",
    "application/x-www-form-urlencoded",
    "text/plain",
]


@pytest.mark.parametrize("operation", UPLOADS)
@pytest.mark.parametrize("default", WRONG_DEFAULTS)
def test_an_upload_is_multipart_whatever_default_content_type_the_client_has(
    stub: Stub, operation: str, default: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    client.set_default_header("Content-Type", default)
    UPLOADS[operation](client)
    _is_multipart_with_the_file(stub)
    assert [n for n, _ in stub.last.header_lines if n.lower() == "content-type"].__len__() == 1


@pytest.mark.parametrize("operation", UPLOADS)
@pytest.mark.parametrize("wrong", WRONG_DEFAULTS)
def test_an_upload_with_a_content_type_of_another_kind_for_the_call_is_refused_by_name(
    stub: Stub, operation: str, wrong: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    for call in ({"_headers": {"content-type": wrong}}, {"_content_type": wrong}):
        with pytest.raises(ApiValueError, match="Content-Type"):
            UPLOADS[operation](client, **call)
    assert stub.received == []


@pytest.mark.parametrize("operation", UPLOADS)
def test_an_upload_with_a_multipart_content_type_for_the_call_still_works(
    stub: Stub, operation: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    UPLOADS[operation](client, _headers={"Content-Type": "multipart/form-data"})
    _is_multipart_with_the_file(stub)


def _assign(client: sdk.ApiClient, **call: Any) -> None:
    TaskApi(client).set_assignee("t", {"userId": "u"}, **call)  # type: ignore[arg-type]


@pytest.mark.parametrize(
    "default", ["application/x-www-form-urlencoded", "text/plain", "multipart/form-data"]
)
def test_a_json_operation_keeps_its_json_body_whatever_default_content_type_the_client_has(
    stub: Stub, default: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    client.set_default_header("Content-Type", default)
    _assign(client)
    assert stub.last.json() == {"userId": "u"}
    assert stub.last.headers["content-type"] == "application/json"


@pytest.mark.parametrize(
    "content_type",
    [
        "application/json",
        "Application/JSON;charset=UTF-8",
        "application/vnd.operaton+json",
        "application/merge-patch+json; charset=utf-8",
    ],
)
def test_a_json_operation_accepts_a_json_content_type_for_the_call(
    stub: Stub, content_type: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    _assign(client, _headers={"Content-Type": content_type})
    assert stub.last.json() == {"userId": "u"} and stub.last.headers["content-type"] == content_type
    _assign(client, _content_type=content_type)
    assert stub.last.json() == {"userId": "u"} and stub.last.headers["content-type"] == content_type


@pytest.mark.parametrize(
    "wrong", ["application/x-www-form-urlencoded", "text/plain", "multipart/form-data", "x/y"]
)
def test_a_json_operation_with_a_content_type_of_another_kind_for_the_call_is_refused_by_name(
    stub: Stub, wrong: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    for call in ({"_headers": {"Content-Type": wrong}}, {"_content_type": wrong}):
        with pytest.raises(ApiValueError, match="Content-Type"):
            _assign(client, **call)
    assert stub.received == []


def test_the_message_names_the_header_and_not_its_value(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    with pytest.raises(ApiValueError) as error:
        _assign(client, _headers={"Content-Type": "text/secret-value"})
    assert "secret-value" not in str(error.value)
