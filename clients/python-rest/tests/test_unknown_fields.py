# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""An unknown field in a request model (a misspelled filter) is refused before anything is sent;
answers stay tolerant of fields this client does not know."""

from __future__ import annotations

import inspect
import typing
from typing import Any

import pydantic
import pytest

import operaton_rest_client as sdk
from operaton_rest_client import generated
from operaton_rest_client.generated import HistoricProcessInstanceApi, TaskApi, models

from .conftest import Stub

MODELS = [
    cls
    for _, cls in inspect.getmembers(models, inspect.isclass)
    if issubclass(cls, pydantic.BaseModel) and cls.__module__.startswith(models.__name__)
]
UNKNOWN = "zzzUnknownField"


def _model_in(hint: Any) -> type[pydantic.BaseModel] | None:
    """The model a parameter takes, whatever wraps it (Optional, Annotated, a list)."""
    if inspect.isclass(hint) and issubclass(hint, pydantic.BaseModel):
        return hint
    for argument in typing.get_args(hint):
        found = _model_in(argument)
        if found is not None:
            return found
    return None


def test_the_table_covers_every_model() -> None:
    assert len(MODELS) == 209


@pytest.mark.parametrize("model", MODELS, ids=lambda m: m.__name__)
def test_every_model_refuses_an_unknown_field_it_is_built_with(
    model: type[pydantic.BaseModel],
) -> None:
    with pytest.raises(pydantic.ValidationError) as error:
        model.model_validate({UNKNOWN: "secret-value"})
    assert UNKNOWN in str(error.value) and "secret-value" not in str(error.value)
    with pytest.raises(pydantic.ValidationError):
        model(**{UNKNOWN: 1})


@pytest.mark.parametrize("model", MODELS, ids=lambda m: m.__name__)
def test_every_model_reads_an_answer_with_an_unknown_field(
    model: type[pydantic.BaseModel],
) -> None:
    required = {
        f.alias or n: _argument(f.annotation)
        for n, f in model.model_fields.items()
        if f.is_required()
    }
    read = model.from_dict({**required, UNKNOWN: 1})  # type: ignore[attr-defined]
    assert read is not None and not hasattr(read, UNKNOWN)


@pytest.mark.parametrize("model", MODELS, ids=lambda m: m.__name__)
def test_every_model_refuses_an_unknown_field_in_a_model_inside_it(
    model: type[pydantic.BaseModel],
) -> None:
    for name, field in model.model_fields.items():
        inner = _model_in(field.annotation)
        if inner is None:
            continue
        alias = field.alias or name
        shape: Any = [{UNKNOWN: 1}] if "List" in str(field.annotation) else {UNKNOWN: 1}
        if "Dict[" in str(field.annotation):
            shape = {"k": {UNKNOWN: 1}}
        with pytest.raises(pydantic.ValidationError, match=UNKNOWN):
            model.model_validate({alias: shape})


def test_the_table_finds_nested_models() -> None:
    nested = [
        (m, n)
        for m in MODELS
        for n, f in m.model_fields.items()
        if _model_in(f.annotation) is not None
    ]
    assert len(nested) > 100


def _argument(hint: Any) -> Any:
    """A value that satisfies the declared type of a parameter."""
    if _model_in(hint) is not None:
        return {}
    args = typing.get_args(hint)
    if type(None) in args:  # Optional[X]
        return _argument(next(a for a in args if a is not type(None)))
    if typing.get_origin(hint) is typing.Annotated or (args and hint not in (list, dict)):
        origin = typing.get_origin(hint)
        if origin in (list, typing.List):  # noqa: UP006
            return []
        if origin is typing.Annotated:
            return _argument(args[0])
    text = str(hint)
    if hint is bool or "StrictBool" in text or "[bool," in text:
        return False
    if hint is int or "StrictInt" in text or "[int," in text:
        return 1
    if hint is float or "StrictFloat" in text or "[float," in text:
        return 1.0
    if "List[" in text or "list[" in text:
        return []
    return "x"


def test_every_operation_that_takes_a_model_refuses_an_unknown_field_before_sending(
    stub: Stub,
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    checked = 0
    problems: list[str] = []
    for api_name in sorted(dir(generated)):
        api = getattr(generated, api_name)
        if not (api_name.endswith("Api") and inspect.isclass(api)):
            continue
        for name, function in inspect.getmembers(api, inspect.isfunction):
            if name.startswith("_") or name.endswith(
                ("_with_http_info", "_without_preload_content")
            ):
                continue
            hints = typing.get_type_hints(function)
            for parameter, hint in hints.items():
                if parameter in ("return", "self") or parameter.startswith("_"):
                    continue
                if _model_in(hint) is None or "List[" in str(hint):
                    continue
                arguments = {
                    p: _argument(hints[p])
                    for p, v in inspect.signature(function).parameters.items()
                    if p in hints
                    and p != "return"
                    and not p.startswith("_")
                    and v.default is inspect.Parameter.empty
                }
                arguments[parameter] = {UNKNOWN: 1}
                before = len(stub.received)
                try:
                    getattr(api(client), name)(**arguments)
                except ValueError as error:
                    if UNKNOWN not in str(error) or len(stub.received) != before:
                        problems.append(f"{api_name}.{name}({parameter})")
                else:
                    problems.append(f"{api_name}.{name}({parameter}): accepted")
                checked += 1
    assert problems == [] and checked > 120


def test_a_misspelled_filter_of_a_bulk_delete_is_refused_and_nothing_is_sent(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    with pytest.raises(ValueError, match="procesDefinitionKey"):
        HistoricProcessInstanceApi(client).delete_historic_process_instances_async(
            {"historicProcessInstanceQuery": {"procesDefinitionKey": "x"}}  # type: ignore[arg-type]
        )
    assert stub.received == []


def test_a_known_field_in_a_dict_body_is_sent(stub: Stub) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    TaskApi(client).set_assignee("t", {"userId": "u"})  # type: ignore[arg-type]
    assert stub.last.json() == {"userId": "u"}


def test_an_answer_with_an_unknown_field_in_a_nested_model_is_read(
    stub: Stub,
) -> None:
    client = sdk.ApiClient(sdk.configuration(stub.url))
    stub.reply(
        [{"id": "t1", "aFieldOfANewerEngine": {"x": 1}, "name": "n"}],
    )
    (task,) = TaskApi(client).get_tasks()
    assert task.id == "t1" and task.name == "n"
    stub.reply(
        {"processInstanceId": "p", "variables": {"a": {"value": 1, "type": "Integer", "newer": 1}}}
    )


def test_a_request_model_is_built_from_an_answer_with_from_dict_not_with_model_validate() -> None:
    """The documented way to update a task from the one that was read."""
    from operaton_rest_client.generated import TaskDto, TaskWithAttachmentAndCommentDto

    read = TaskWithAttachmentAndCommentDto.from_dict({"id": "t", "name": "n", "assignee": "u"})
    assert read is not None
    update = TaskDto.from_dict(read.to_dict())
    assert update is not None and update.assignee == "u" and update.name == "n"
    with pytest.raises(pydantic.ValidationError, match="attachment"):
        TaskDto.model_validate(read.to_dict())
