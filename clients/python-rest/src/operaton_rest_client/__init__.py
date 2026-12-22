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

"""Python client for the Operaton REST API, generated from its OpenAPI document.

The generated code is in :mod:`operaton_rest_client.generated` (``ApiClient``, one ``*Api`` class
per resource and the models). This module adds what is written by hand: the compatibility
constants, :func:`configuration` and :func:`format_datetime`.
"""

from __future__ import annotations

from operaton_rest_client.dates import OperatonDateTime, format_datetime, parse_datetime
from operaton_rest_client.generated import ApiClient, ApiException, Configuration
from operaton_rest_client.safety import (
    check_base_url,
    check_basic_credentials,
    check_timeout,
    check_token,
)

__all__ = [
    "COMPATIBLE_OPERATON_MINORS",
    "DEFAULT_HOST",
    "DEFAULT_TIMEOUT",
    "REST_API_VERSION",
    "ApiClient",
    "ApiException",
    "Configuration",
    "OperatonDateTime",
    "configuration",
    "format_datetime",
    "parse_datetime",
]

REST_API_VERSION = "2.2.3"
"""The Operaton release whose REST API document the code is generated from."""

COMPATIBLE_OPERATON_MINORS = ("1.0", "1.1", "2.0", "2.1", "2.2")
"""The Operaton minors the integration tests pass on, each at its latest patch."""

DEFAULT_HOST = "http://localhost:8080/engine-rest"
"""The REST root of an engine started from the ``operaton/operaton`` image."""

DEFAULT_TIMEOUT = 30.0
"""Seconds; the timeout of a request unless :func:`configuration` is given another."""


def configuration(
    host: str = DEFAULT_HOST,
    *,
    username: str | None = None,
    password: str | None = None,
    access_token: str | None = None,
    timeout: float | tuple[float, float] | None = DEFAULT_TIMEOUT,
) -> Configuration:
    """Build the :class:`Configuration` of an :class:`ApiClient`.

    :param host: the REST root of the engine, for example ``https://engine.example.com/engine-rest``
        (a named engine: ``.../engine-rest/engine/<name>``).
    :param username: user of HTTP basic authentication; needs ``password``.
    :param password: password of HTTP basic authentication.
    :param access_token: bearer token, sent as ``Authorization: Bearer <token>``. Not together with
        ``username``.
    :param timeout: seconds for one request; a number is the limit of connecting and of every wait
        for data, a pair is ``(connect, read)``. ``None`` waits without limit.
    :raises ValueError: for a host that is not an http(s) URL, a half basic authentication,
        basic and bearer together, user info, a query or a fragment in the host, a credential with
        a line break, or a timeout that is not positive, finite and representable.
    """
    # no message of these checks holds a value of the arguments
    check_base_url(host)
    check_basic_credentials(username, password)
    check_token(access_token)
    if username is not None and access_token is not None:
        raise ValueError("use either basic authentication or a bearer token, not both")
    check_timeout(timeout)
    return Configuration(
        host=host.rstrip("/"),
        username=username,
        password=password,
        access_token=access_token,
        timeout=timeout,
    )
