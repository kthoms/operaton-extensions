# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""A required parameter that is left out (None, or an empty value) is an error before anything is
sent: never the empty string or zero in its place."""

from __future__ import annotations

import inspect
import re
import typing
from typing import Any

import pytest

import operaton_rest_client.generated as generated
from operaton_rest_client.generated.api_client import ApiClient

from .conftest import Stub
from .test_unknown_fields import _argument

OPERATIONS = [
    (api, name)
    for api_name in sorted(dir(generated))
    if api_name.endswith("Api")
    for api in [getattr(generated, api_name)]
    if inspect.isclass(api)
    for name, member in inspect.getmembers(api, inspect.isfunction)
    if not name.startswith("_")
    and not name.endswith(("_with_http_info", "_without_preload_content"))
]


def _required(api: type, name: str) -> list[str]:
    parameters = inspect.signature(getattr(api, name)).parameters
    return [
        p.name
        for p in parameters.values()
        if p.name != "self"
        and p.default is inspect.Parameter.empty
        and p.kind == p.POSITIONAL_OR_KEYWORD
    ]


def test_the_table_covers_every_operation_with_a_required_parameter() -> None:
    with_required = [(a, n) for a, n in OPERATIONS if _required(a, n)]
    assert len(OPERATIONS) > 300 and len(with_required) > 150


def test_a_required_parameter_that_is_none_is_refused_for_every_operation(
    stub: Stub, client: ApiClient
) -> None:
    offenders: list[str] = []
    checked = 0
    for api, name in OPERATIONS:
        required = _required(api, name)
        for missing in required:
            hints = typing.get_type_hints(getattr(api, name))
            args: dict[str, Any] = {r: _argument(hints[r]) for r in required}
            args[missing] = None
            before = len(stub.received)
            try:
                getattr(api(client), name)(**args)
            except (ValueError, TypeError) as error:
                checked += 1
                if len(stub.received) != before:
                    offenders.append(f"{api.__name__}.{name}({missing}=None): sent a request")
                elif missing not in str(error) or any(
                    re.search(rf"^{other}$", str(error), re.MULTILINE)
                    for other in required
                    if other != missing
                ):
                    # refused for another reason: this case proves nothing about `missing`
                    offenders.append(f"{api.__name__}.{name}({missing}=None): {error!s:.60}")
            else:
                offenders.append(f"{api.__name__}.{name}({missing}=None): accepted")
    assert offenders == [] and checked > 150


def test_a_required_path_parameter_that_is_empty_is_refused(stub: Stub, client: ApiClient) -> None:
    from operaton_rest_client.generated import TaskApi

    with pytest.raises(ValueError):
        TaskApi(client).get_task("")
    assert stub.received == []
