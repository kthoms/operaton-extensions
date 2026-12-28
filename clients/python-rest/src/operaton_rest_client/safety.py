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

"""Checks made before a request is sent, at the one place each value enters the request.

None of the messages repeats the value it refuses: a base URL may carry a password, and a token
may be refused for a line break.
"""

from __future__ import annotations

import base64
import functools
import math
import re
import socket
from typing import Any
from urllib.parse import urlsplit

_LINE_BREAKS = ("\r", "\n", "\x00")


def check_path_segment(name: str, value: Any) -> None:
    """Refuse the values that would not stay one segment of the path.

    An empty value, ``.`` and ``..`` are dropped or resolved by the URL handling of the HTTP
    library (and of every proxy): ``DELETE /process-instance/{id}/variables/..`` is normalised to
    ``DELETE /process-instance/{id}/``, which deletes the whole process instance, and the answer is
    a success. Every other character is percent-encoded by the caller and stays in its segment.
    """
    text = str(value)
    check_text(text, f"the path parameter {name!r}")
    if text in ("", ".", ".."):
        shown = {"": "empty", ".": "'.'", "..": "'..'"}[text]
        raise ValueError(
            f"the path parameter {name!r} is {shown}: it would not stay one segment of the URL "
            "and the request would reach another resource"
        )


_LONE_SURROGATE = re.compile("[\ud800-\udfff]")


def check_text(value: Any, where: str) -> None:
    """Refuse a lone surrogate (``"a\\ud800"``) in a text that goes to the engine: a path, a query,
    a form field or a body, at any depth and in keys: it is no text, and it would be sent as U+FFFD,
    another name or value (a variable name with a lone surrogate would name another variable).
    The message says where it is, never what it is."""
    pending = [value]
    while pending:
        item = pending.pop()
        if isinstance(item, str):
            if _LONE_SURROGATE.search(item):
                raise ValueError(f"{where} contains a lone surrogate, which is not valid text")
        elif isinstance(item, dict):
            pending.extend(item.keys())
            pending.extend(item.values())
        elif isinstance(item, (list, tuple, set, frozenset)):
            pending.extend(item)


def check_base_url(host: str) -> None:
    """Refuse a base URL that is not http(s), has user info, a query or a fragment."""
    if not isinstance(host, str):
        raise ValueError("the base URL must be a str")
    try:
        parts = urlsplit(host)
        _ = parts.port  # raises ValueError for a port that is not a number
    except ValueError:
        raise ValueError("the base URL is not a valid URL") from None
    if parts.scheme not in ("http", "https") or not parts.hostname:
        raise ValueError(
            "the base URL must be an http(s) URL such as http://localhost:8080/engine-rest"
        )
    if parts.username is not None or parts.password is not None or "@" in parts.netloc:
        raise ValueError(
            "the base URL has user info (user:password@host): pass username and password, or "
            "access_token, to the configuration instead"
        )
    if parts.query or parts.fragment or "?" in host or "#" in host:
        raise ValueError("the base URL must not have a query or a fragment")


def redact_url(url: str) -> str:
    """The URL without user info, query and fragment, for a representation that is logged."""
    try:
        parts = urlsplit(url)
        host = parts.hostname or ""
        port = f":{parts.port}" if parts.port else ""
    except ValueError:
        return "<not a valid URL>"
    return f"{parts.scheme}://{host}{port}{parts.path}"


def check_header_value(name: str, value: str) -> None:
    """Refuse a credential that cannot be a header value: a line break would split the header."""
    if any(c in value for c in _LINE_BREAKS):
        raise ValueError(f"{name} contains a line break or a NUL character")


def check_basic_credentials(username: str | None, password: str | None) -> None:
    if username is None and password is None:
        return
    if username is None or password is None:
        raise ValueError("basic authentication needs both username and password")
    if not isinstance(username, str) or not isinstance(password, str):
        raise ValueError("username and password must be str")
    if not username:
        raise ValueError("the username of basic authentication is empty")
    if ":" in username:
        raise ValueError("the username of basic authentication must not contain a colon")
    check_header_value("username", username)
    check_header_value("password", password)
    basic_authorization(username, password)  # refuses what cannot be encoded


def basic_authorization(username: str, password: str) -> str:
    """The value of the Authorization header for HTTP basic authentication.

    The engine decodes the credentials with the default charset of its JVM, UTF-8 since JDK 18: they
    are encoded as UTF-8, not as latin-1. A string that cannot be encoded (a lone surrogate) is
    refused without the credential in the message or in the cause.
    """
    try:
        raw = f"{username}:{password}".encode()
    except UnicodeEncodeError:
        raise ValueError("the credentials of basic authentication are not valid text") from None
    return "Basic " + base64.b64encode(raw).decode("ascii")


def check_token(token: str | None) -> None:
    if token is None:
        return
    if not isinstance(token, str):
        raise ValueError("access_token must be a str")
    if not token.strip():
        raise ValueError("access_token is empty")
    check_header_value("access_token", token)
    if not (token.isascii() and token.isprintable()):
        raise ValueError("access_token must be printable ASCII")


def check_header(name: object, value: object) -> None:
    """Refuse a header that cannot be sent, naming the header and never its value."""
    if not isinstance(name, str) or not re.fullmatch(r"[!#$%&'*+\-.^_`|~0-9A-Za-z]+", name):
        raise ValueError("a header name is not a valid token")
    if not isinstance(value, str):
        raise ValueError(f"the value of the header {name!r} is not a str")
    if any(c in value for c in _LINE_BREAKS):
        raise ValueError(f"the value of the header {name!r} has a line break")
    try:
        value.encode("latin-1")
    except UnicodeEncodeError:
        raise ValueError(f"the value of the header {name!r} is not latin-1 text") from None


def _charset(content_type: str | None) -> str | None:
    match = re.search(r"charset=\"?([A-Za-z0-9_.:+\-]+)", content_type or "", re.IGNORECASE)
    return match.group(1) if match else None


def decode_body(data: bytes | None, content_type: str | None) -> str:
    """The text of an answer's body for an error: the answer's charset, else UTF-8, with replacement
    characters for what does not decode. The body of an error is never dropped, and the status never
    lost to a charset: one that is unknown, or is no text encoding (``hex``), is UTF-8."""
    if not data:
        return ""
    charset = _charset(content_type)
    if charset:
        try:
            text = data.decode(charset, errors="replace")
        except (LookupError, ValueError):
            pass  # not a text encoding: the body is read as UTF-8 below
        else:
            if text:  # a codec that is no charset (punycode) can turn bytes into nothing
                return text
    return data.decode("utf-8", errors="replace")


def decode_strict(data: bytes, content_type: str | None) -> str:
    """The text of a 2xx answer's body; a charset the platform does not know, or bytes that are not
    that charset, are a ValueError (the answer cannot be read)."""
    charset = _charset(content_type) or "utf-8"
    try:
        return data.decode(charset)
    except LookupError:
        raise ValueError(f"unknown charset {charset!r}") from None


def without_secrets(model: Any) -> Any:
    """The dict form of a model for its text form: every field declared ``repr=False`` (a password)
    is left out, in this model and in every model nested in it, directly, in a list or in a map."""
    from pydantic import BaseModel

    if isinstance(model, BaseModel):
        shown = {}
        for name, info in type(model).model_fields.items():
            if info.repr is False:
                continue
            shown[info.alias or name] = without_secrets(getattr(model, name))
        return shown
    if isinstance(model, list):
        return [without_secrets(item) for item in model]
    if isinstance(model, dict):
        return {key: without_secrets(item) for key, item in model.items()}
    return model


def check_variable_value(value: Any) -> Any:
    """Refuse what the engine cannot take as the untyped value of a variable, at any depth.

    A ``date`` (not a ``datetime``) has no form the engine reads as a date, ``bytes`` and sets are
    not JSON: send bytes with the ``*_binary`` operations. A ``datetime`` needs a time zone.
    ``Decimal`` is sent as a string.
    """
    import datetime as _dt

    if isinstance(value, (bytes, bytearray, memoryview)):
        raise ValueError(
            "a bytes value cannot be a variable value: use the binary variable operations"
        )
    if isinstance(value, (set, frozenset)):
        raise ValueError("a set cannot be a variable value: pass a list")
    if isinstance(value, _dt.date) and not isinstance(value, _dt.datetime):
        raise ValueError("a date has no date form the engine reads: pass an aware datetime")
    if isinstance(value, _dt.datetime):
        from operaton_rest_client.dates import _require_aware

        _require_aware(value)  # a datetime without a time zone is refused when the model is built
    if isinstance(value, dict):
        for item in value.values():
            check_variable_value(item)
    elif isinstance(value, (list, tuple)):
        for item in value:
            check_variable_value(item)
    return value


def check_timeout(timeout: Any) -> Any:
    """Return the timeout when the platform can wait that long; None means no limit."""
    if timeout is None:
        return None
    limits = timeout if isinstance(timeout, tuple) else (timeout,)
    if isinstance(timeout, tuple) and len(timeout) != 2:
        raise ValueError("a timeout pair is (connect, read)")
    for limit in limits:
        if isinstance(limit, bool) or not isinstance(limit, (int, float)):
            raise ValueError(f"a timeout is a number of seconds, not {type(limit).__name__}")
        if math.isnan(limit) or limit <= 0:
            raise ValueError("a timeout must be positive seconds, or None for no limit")
        if math.isinf(limit):
            raise ValueError("a timeout must be finite: pass None for no limit")
        if not _representable(float(limit)):
            raise ValueError("the timeout is longer than the platform can wait")
    return timeout


@functools.lru_cache(maxsize=256)
def _representable(limit: float) -> bool:
    probe = socket.socket()
    try:
        probe.settimeout(limit)
    except OverflowError:
        return False
    finally:
        probe.close()
    return True


# an RFC 2047 encoded word the engine may decode: it starts the name or follows ASCII white space
# and ends at the first `?=` (a `?` inside is decoded too). Whatever the charset: Java knows
# charsets that this platform does not, so none is looked up. White space is ASCII only (the
# engine decodes `=?UTF-8?Q?a<U+00A0>b?=`), so neither `\s` nor `\S` (Unicode in Python) is used.
_ENCODED_WORD = re.compile(
    r"(?:^|(?<=[ \t\n\r\f\v]))=\?[^? \t\n\r\f\v]+\?[QqBb]\?[^ \t\n\r\f\v]*?\?="
)


def check_upload_file_name(part: str, name: str) -> None:
    """Refuse a file name that would not arrive as given: a control character, a double quote (the
    multipart encoding turns it into %22), a lone surrogate, a leading or trailing space or a blank
    name (the engine cuts it off), an encoded word that the engine decodes."""
    try:
        name.encode()
    except UnicodeEncodeError:
        raise ValueError(f"upload part {part!r}: the file name is not valid text") from None
    if any(ord(c) < 32 or ord(c) == 127 or c == '"' for c in name):
        raise ValueError(
            f"upload part {part!r}: the file name has a control character or a double quote"
        )
    if name != name.strip(" ") or not name.strip(" ") or _ENCODED_WORD.search(name):
        raise ValueError(
            f"upload part {part!r}: the engine would store another file name (a leading or "
            "trailing space is cut off, a blank name becomes empty, an encoded word such as "
            "=?UTF-8?Q?a=20b?= is decoded)"
        )
