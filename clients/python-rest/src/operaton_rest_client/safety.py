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

import math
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
    if text in ("", ".", ".."):
        shown = {"": "empty", ".": "'.'", "..": "'..'"}[text]
        raise ValueError(
            f"the path parameter {name!r} is {shown}: it would not stay one segment of the URL "
            "and the request would reach another resource"
        )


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
    if not username:
        raise ValueError("the username of basic authentication is empty")
    if ":" in username:
        raise ValueError("the username of basic authentication must not contain a colon")
    check_header_value("username", username)
    check_header_value("password", password)


def check_token(token: str | None) -> None:
    if token is None:
        return
    if not isinstance(token, str):
        raise ValueError("access_token must be a str")
    if not token.strip():
        raise ValueError("access_token is empty")
    check_header_value("access_token", token)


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
        probe = socket.socket()
        try:
            probe.settimeout(limit)
        except OverflowError:
            raise ValueError("the timeout is longer than the platform can wait") from None
        finally:
            probe.close()
    return timeout
