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

"""The date codec: the engine's one form on the way out, the contract's forms on the way in."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone

import pytest
from pydantic import ValidationError

import operaton_rest_client as sdk
from operaton_rest_client.dates import parse_datetime
from operaton_rest_client.generated import TaskDto
from operaton_rest_client.generated import api as apis  # noqa: F401  (the whole package imports)

UTC = timezone.utc
IST = timezone(timedelta(hours=5, minutes=30))
NEG = timezone(timedelta(hours=-3, minutes=-30))

FORMATS = [
    # (value, what the engine reads)
    (datetime(2030, 1, 23, 13, 42, 42, 0, UTC), "2030-01-23T13:42:42.000+0000"),
    (
        datetime(2030, 1, 23, 13, 42, 42, 0, timezone(timedelta(hours=2))),
        "2030-01-23T13:42:42.000+0200",
    ),
    (datetime(2030, 1, 23, 13, 42, 42, 123000, IST), "2030-01-23T13:42:42.123+0530"),
    (datetime(2030, 1, 23, 13, 42, 42, 123000, NEG), "2030-01-23T13:42:42.123-0330"),
    # finer than milliseconds is cut off towards the past, never rounded
    (datetime(2030, 1, 23, 13, 42, 42, 123456, UTC), "2030-01-23T13:42:42.123+0000"),
    (datetime(2030, 1, 23, 13, 42, 42, 999999, UTC), "2030-01-23T13:42:42.999+0000"),
    (datetime(2030, 1, 23, 13, 42, 42, 999, UTC), "2030-01-23T13:42:42.000+0000"),
    (datetime(2030, 1, 23, 13, 42, 42, 1000, UTC), "2030-01-23T13:42:42.001+0000"),
    # before 1970: towards the past is still down in the fraction
    (datetime(1969, 12, 31, 23, 59, 59, 999999, UTC), "1969-12-31T23:59:59.999+0000"),
    (datetime(1969, 12, 31, 23, 59, 59, 500000, UTC), "1969-12-31T23:59:59.500+0000"),
    (datetime(1900, 2, 3, 4, 5, 6, 7000, IST), "1900-02-03T04:05:06.007+0530"),
    (datetime(999, 1, 1, 0, 0, 0, 0, UTC), "0999-01-01T00:00:00.000+0000"),
]


@pytest.mark.parametrize(("value", "text"), FORMATS)
def test_format_datetime(value: datetime, text: str) -> None:
    assert sdk.format_datetime(value) == text


def test_an_offset_that_is_not_whole_minutes_is_converted_to_utc() -> None:
    odd = timezone(timedelta(hours=1, seconds=30))
    value = datetime(2030, 1, 23, 13, 42, 42, 5000, odd)
    assert sdk.format_datetime(value) == "2030-01-23T12:42:12.005+0000"


@pytest.mark.parametrize(("value", "text"), FORMATS)
def test_formatted_dates_read_back_as_the_same_instant_up_to_the_millisecond(
    value: datetime, text: str
) -> None:
    back = parse_datetime(text)
    assert back == value - timedelta(microseconds=value.microsecond % 1000)
    assert back.utcoffset() == value.utcoffset()


@pytest.mark.parametrize(
    ("text", "expected"),
    [
        ("2030-01-23T13:42:42.000+0200", datetime(2030, 1, 23, 11, 42, 42, tzinfo=UTC)),
        ("2030-01-23T13:42:42.000+02:00", datetime(2030, 1, 23, 11, 42, 42, tzinfo=UTC)),
        ("2030-01-23T13:42:42.000Z", datetime(2030, 1, 23, 13, 42, 42, tzinfo=UTC)),
        ("2030-01-23T13:42:42Z", datetime(2030, 1, 23, 13, 42, 42, tzinfo=UTC)),
        ("2030-01-23T13:42:42+0000", datetime(2030, 1, 23, 13, 42, 42, tzinfo=UTC)),
        ("2030-01-23T13:42:42.5Z", datetime(2030, 1, 23, 13, 42, 42, 500000, tzinfo=UTC)),
        ("2030-01-23T13:42:42.12Z", datetime(2030, 1, 23, 13, 42, 42, 120000, tzinfo=UTC)),
        ("2030-01-23T13:42:42.123Z", datetime(2030, 1, 23, 13, 42, 42, 123000, tzinfo=UTC)),
        ("2030-01-23T13:42:42.123456Z", datetime(2030, 1, 23, 13, 42, 42, 123456, tzinfo=UTC)),
        ("2030-01-23T13:42:42.123456789Z", datetime(2030, 1, 23, 13, 42, 42, 123456, tzinfo=UTC)),
        ("2030-01-23T13:42:42.999999999Z", datetime(2030, 1, 23, 13, 42, 42, 999999, tzinfo=UTC)),
        ("2030-01-23T13:42:42.000000001Z", datetime(2030, 1, 23, 13, 42, 42, 0, tzinfo=UTC)),
        ("2030-01-23T13:42:42.000-03:30", datetime(2030, 1, 23, 17, 12, 42, tzinfo=UTC)),
        ("1969-12-31T23:59:59.999+0000", datetime(1969, 12, 31, 23, 59, 59, 999000, tzinfo=UTC)),
    ],
)
def test_parse_datetime_reads_every_form_of_the_contract(text: str, expected: datetime) -> None:
    parsed = parse_datetime(text)
    assert parsed == expected
    assert parsed.tzinfo is not None


@pytest.mark.parametrize(
    "text",
    [
        "2030-01-23T13:42:42.000",  # no offset
        "2030-01-23T13:42:42",
        "2030-01-23",
        "2030-01-23 13:42:42.000+0200",
        "2030-01-23T13:42:42.0000000000Z",  # ten fraction digits
        "2030-01-23T13:42:42.Z",
        "2030-13-23T13:42:42.000Z",
        "2030-01-23T13:42:60.000Z",
        "now",
        "",
    ],
)
def test_parse_datetime_refuses_what_is_no_date_time_with_an_offset(text: str) -> None:
    with pytest.raises(ValueError, match="date-time"):
        parse_datetime(text)


def test_format_datetime_refuses_a_naive_value_with_a_clear_message() -> None:
    with pytest.raises(ValueError, match="no time zone") as error:
        sdk.format_datetime(datetime(2030, 1, 23, 13, 42, 42))
    assert "tzinfo=timezone.utc" in str(error.value)


def test_format_datetime_refuses_what_is_not_a_datetime() -> None:
    with pytest.raises(ValueError, match="expected a datetime"):
        sdk.format_datetime("2030-01-23T13:42:42.000+0200")  # type: ignore[arg-type]


def test_a_model_refuses_a_naive_value_when_built_and_when_assigned() -> None:
    with pytest.raises(ValidationError, match="no time zone"):
        TaskDto(due=datetime(2030, 1, 23, 13, 42, 42))
    task = TaskDto()
    with pytest.raises(ValueError, match="no time zone"):
        task.due = datetime(2030, 1, 23, 13, 42, 42)


def test_a_model_refuses_a_text_without_an_offset() -> None:
    with pytest.raises(ValueError, match="not a date-time with an offset"):
        TaskDto.from_dict({"due": "2030-01-23T13:42:42.000"})


def test_a_model_that_skipped_validation_still_cannot_write_a_naive_value() -> None:
    task = TaskDto.model_construct(due=datetime(2030, 1, 23, 13, 42, 42))
    with pytest.raises(ValueError, match="no time zone"):
        task.to_dict()
    with pytest.raises(ValueError, match="no time zone"):
        task.to_json()


@pytest.mark.parametrize(("value", "text"), FORMATS)
def test_models_write_the_engines_form_in_to_dict_and_to_json(value: datetime, text: str) -> None:
    task = TaskDto(due=value)
    assert task.to_dict()["due"] == text
    assert f'"due": "{text}"' in task.to_json()
    assert task.model_dump(mode="json")["due"] == text


def test_models_read_every_form_and_keep_the_offset() -> None:
    task = TaskDto.from_dict({"due": "2030-01-23T13:42:42.123456789+02:00"})
    assert task.due == datetime(2030, 1, 23, 13, 42, 42, 123456, timezone(timedelta(hours=2)))


# ------------------------------------------------------------ a naive datetime as an untyped value


def test_a_datetime_without_a_time_zone_is_refused_when_a_variable_value_is_built() -> None:
    from operaton_rest_client.generated import VariableValueDto

    naive = datetime(2030, 1, 23, 13, 42, 42)
    with pytest.raises(ValueError, match="no time zone"):
        VariableValueDto(value=naive)
    with pytest.raises(ValueError, match="no time zone"):
        VariableValueDto(value={"nested": [naive]})
    legal = VariableValueDto(value=1)
    with pytest.raises(ValueError, match="no time zone"):
        legal.value = naive  # assignment is validated too


def test_an_aware_datetime_as_an_untyped_value_is_still_sent_in_the_engine_form() -> None:
    from operaton_rest_client.generated import VariableValueDto

    moment = datetime(2030, 1, 23, 13, 42, 42, 123456, UTC)
    import json

    assert json.loads(VariableValueDto(value=moment).to_json())["value"] == (
        "2030-01-23T13:42:42.123+0000"
    )
    assert json.loads(VariableValueDto(value=[moment]).to_json())["value"] == [
        "2030-01-23T13:42:42.123+0000"
    ]
