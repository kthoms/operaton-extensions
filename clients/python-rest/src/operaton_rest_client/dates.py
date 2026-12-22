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

"""The one date-time codec of the client.

The engine reads only ``yyyy-MM-dd'T'HH:mm:ss.SSSZ`` (``2030-01-23T13:42:42.000+0200``). It answers
400 to ``Z``, to ``+02:00`` and to missing milliseconds, and takes microseconds for milliseconds,
which silently shifts the time. Every date-time that leaves the client (request body, query
parameter, form field, ``to_json()`` of a model) goes through :func:`format_datetime`; every one
that is read from an answer goes through :func:`parse_datetime`.
"""

from __future__ import annotations

import re
from datetime import datetime, timedelta, timezone
from typing import Annotated, Any

from pydantic import AfterValidator, BeforeValidator, PlainSerializer
from pydantic_core import to_jsonable_python as _pydantic_to_jsonable_python

__all__ = ["OperatonDateTime", "format_datetime", "parse_datetime", "to_jsonable_python"]

_PARSE = re.compile(
    r"(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?"
    r"(?:(Z)|([+-])(\d{2}):?(\d{2}))",
    re.ASCII,
)


def _require_aware(value: datetime) -> datetime:
    if value.tzinfo is None or value.utcoffset() is None:
        raise ValueError(
            f"the date-time {value.isoformat()} has no time zone, but the engine needs an offset. "
            "Attach one, for example value.replace(tzinfo=timezone.utc) or "
            "datetime.now(timezone.utc)"
        )
    return value


def format_datetime(value: datetime) -> str:
    """Format a date-time in the engine's one form, ``2030-01-23T13:42:42.000+0200``.

    Exactly three fraction digits: finer ones are cut off towards the past, not rounded. The offset
    is written without a colon. A value without a time zone is refused with a ``ValueError``.
    An offset that is not a whole number of minutes (the engine cannot write one) is
    converted to UTC; the instant stays the same.
    """
    if not isinstance(value, datetime):
        raise ValueError(f"expected a datetime, got {type(value).__name__}: {value!r}")
    _require_aware(value)
    offset = value.utcoffset()
    assert offset is not None  # _require_aware
    if offset % timedelta(minutes=1):
        value = value.astimezone(timezone.utc)
        offset = timedelta(0)
    minutes = offset // timedelta(minutes=1)
    sign = "-" if minutes < 0 else "+"
    hours, minutes = divmod(abs(minutes), 60)
    return (
        f"{value.year:04d}-{value.month:02d}-{value.day:02d}"
        f"T{value.hour:02d}:{value.minute:02d}:{value.second:02d}"
        f".{value.microsecond // 1000:03d}{sign}{hours:02d}{minutes:02d}"
    )


def parse_datetime(text: str) -> datetime:
    """Read a date-time as the engine writes it, and as other servers do.

    Accepts the offsets ``+0200``, ``+02:00`` and ``Z`` and zero to nine fraction digits (digits
    beyond microseconds are cut off). The result always has a time zone: a text without an offset,
    and any other text, raises ``ValueError``.
    """
    if not isinstance(text, str):
        raise ValueError(f"expected a date-time string, got {type(text).__name__}: {text!r}")
    match = _PARSE.fullmatch(text)
    if match is None:
        raise ValueError(
            f"{text!r} is not a date-time with an offset, as in 2030-01-23T13:42:42.000+0200"
        )
    year, month, day, hour, minute, second, fraction, zulu, sign, off_h, off_m = match.groups()
    microsecond = int((fraction or "").ljust(6, "0")[:6])
    try:
        if zulu:
            zone = timezone.utc
        else:
            delta = timedelta(hours=int(off_h), minutes=int(off_m))
            zone = timezone(-delta if sign == "-" else delta)
        return datetime(
            int(year), int(month), int(day), int(hour), int(minute), int(second), microsecond, zone
        )
    except ValueError as error:
        raise ValueError(f"{text!r} is not a valid date-time: {error}") from error


def _read(value: Any) -> datetime:
    if isinstance(value, datetime):
        return value
    if isinstance(value, str):
        return parse_datetime(value)
    raise ValueError(f"expected a datetime or a date-time string, got {type(value).__name__}")


OperatonDateTime = Annotated[
    datetime,
    BeforeValidator(_read),
    AfterValidator(_require_aware),
    PlainSerializer(format_datetime, return_type=str, when_used="always"),
]
"""The type of every date-time of the generated models and parameters: aware, written and read by
this module."""


def _encode(value: Any) -> Any:
    if isinstance(value, datetime):
        return format_datetime(value)
    if isinstance(value, dict):
        return {key: _encode(item) for key, item in value.items()}
    if isinstance(value, (list, tuple)):
        return [_encode(item) for item in value]
    return value


def to_jsonable_python(value: Any) -> Any:
    """``pydantic_core.to_jsonable_python`` for the models' ``to_json()``: date-times anywhere in
    the value (a variable value holds any object) are written by :func:`format_datetime`."""
    return _pydantic_to_jsonable_python(_encode(value))
