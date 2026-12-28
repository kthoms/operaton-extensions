# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""An operation that may answer 204 next to a typed 200 says so in its result type, and answers
`None` for the 204: the 15 whose document lists both and the 3 text operations that answer 204
although the document names only 200."""

from __future__ import annotations

import inspect
import re
import typing
from pathlib import Path
from typing import Any

import pytest

import operaton_rest_client as sdk
from operaton_rest_client import generated

from .conftest import Stub
from .test_unknown_fields import _argument

API = Path(generated.__file__).parent / "api"
MAP = re.compile(
    r"_response_types_map: Dict\[str, Optional\[str\]\] = \{\s*'200': \"([^\"]+)\",\s*'204': None"
)


def _operations() -> list[tuple[str, str, str]]:
    """(api class, method, type of the 200) of every operation with a typed 200 and a 204."""
    found = []
    for path in sorted(API.glob("*.py")):
        text = path.read_text()
        for match in re.finditer(r"\n    def (\w+)\(\n(.*?)(?=\n    def |\Z)", text, re.S):
            name, body = match.groups()
            if name.startswith("_") or name.endswith(
                ("_with_http_info", "_without_preload_content")
            ):
                continue
            result = MAP.search(body)
            if result:
                cls = re.search(r"\nclass (\w+Api)\b", text)
                assert cls is not None
                found.append((cls.group(1), name, result.group(1)))
    return found


OPERATIONS = _operations()


def test_there_are_18_such_operations_the_15_of_the_document_and_the_3_texts() -> None:
    names = {name for _, name, _ in OPERATIONS}
    assert len(OPERATIONS) == 18, sorted(names)
    assert {"get_stacktrace", "get_stacktrace_historic_job_log"} <= names
    assert {"complete", "submit", "deliver_message", "execute_filter_single_result"} <= names
    assert sum("diagram" in n for n in names) == 9


@pytest.mark.parametrize("api,name,result", OPERATIONS)
def test_the_declared_result_says_that_there_may_be_none(api: str, name: str, result: str) -> None:
    cls = getattr(generated, api)
    hints = typing.get_type_hints(getattr(cls, name))
    assert type(None) in typing.get_args(hints["return"]), (name, hints["return"])
    info = typing.get_type_hints(getattr(cls, name + "_with_http_info"))["return"]
    assert "NoneType" in repr(info) or "Optional" in repr(info), (name, info)


@pytest.mark.parametrize("api,name,result", OPERATIONS)
def test_a_204_is_none_for_the_operation_and_its_http_info(
    stub: Stub, api: str, name: str, result: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    function = getattr(getattr(generated, api), name)
    hints = typing.get_type_hints(function)
    arguments: dict[str, Any] = {
        p: _argument(hints[p])
        for p, v in inspect.signature(function).parameters.items()
        if p in hints and not p.startswith("_") and v.default is inspect.Parameter.empty
    }
    stub.reply(None, status=204, content_type=None)
    assert getattr(getattr(generated, api)(client), name)(**arguments) is None
    stub.reply(None, status=204, content_type=None)
    answer = getattr(getattr(generated, api)(client), name + "_with_http_info")(**arguments)
    assert answer.status_code == 204 and answer.data is None
