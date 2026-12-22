# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
"""Every header setting is checked before a byte is sent (against a raw socket server that records
what arrives), and an engine message that looks like a date stays text."""

from __future__ import annotations

import socket
import threading
from collections.abc import Iterator

import pytest
import urllib3

import operaton_rest_client as sdk
from operaton_rest_client.generated import TaskApi, VersionApi
from operaton_rest_client.generated.exceptions import ApiException

from .conftest import Stub


class RawServer:
    """Accepts connections and records every byte; answers nothing."""

    def __init__(self) -> None:
        self.socket = socket.socket()
        self.socket.bind(("127.0.0.1", 0))
        self.socket.listen(8)
        self.socket.settimeout(0.05)
        self.connections = 0
        self.data = b""
        self.stopped = threading.Event()
        self.thread = threading.Thread(target=self._run, daemon=True)
        self.thread.start()

    @property
    def url(self) -> str:
        return f"http://127.0.0.1:{self.socket.getsockname()[1]}/engine-rest"

    def _run(self) -> None:
        while not self.stopped.is_set():
            try:
                conn, _ = self.socket.accept()
            except TimeoutError:
                continue
            self.connections += 1
            conn.settimeout(0.3)
            try:
                self.data += conn.recv(65536)
            except OSError:
                pass
            finally:
                conn.close()

    def close(self) -> None:
        self.stopped.set()
        self.thread.join(2)
        self.socket.close()


@pytest.fixture
def raw() -> Iterator[RawServer]:
    server = RawServer()
    yield server
    server.close()


BAD_NAMES = ["X Bad", "X:A", "", "X\nA", "X\u00e4"]
BAD_VALUES = ["a\nb", "a\r\nX: y", "a\x00b", "\u20ac", "a\u2028b"]


def _call_is_refused(raw: RawServer, client: sdk.ApiClient, secret: str, **call: object) -> None:
    with pytest.raises(ValueError) as error:
        VersionApi(client).get_rest_api_version(**call)  # type: ignore[arg-type]
    assert secret not in str(error.value)
    assert raw.connections == 0 and raw.data == b""


@pytest.mark.parametrize("name", BAD_NAMES)
def test_a_default_header_with_a_name_that_is_no_token_is_refused_before_anything_is_sent(
    raw: RawServer, name: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(raw.url))
    client.set_default_header(name, "value-1234")
    _call_is_refused(raw, client, "value-1234")


@pytest.mark.parametrize("value", BAD_VALUES)
def test_a_default_header_value_that_cannot_be_sent_is_refused_by_name(
    raw: RawServer, value: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(raw.url))
    client.set_default_header("X-Probe", value)
    with pytest.raises(ValueError, match="X-Probe"):
        VersionApi(client).get_rest_api_version()
    assert raw.connections == 0 and raw.data == b""


@pytest.mark.parametrize("value", BAD_VALUES)
def test_a_user_agent_that_cannot_be_sent_is_refused_by_name(raw: RawServer, value: str) -> None:
    client = sdk.ApiClient(sdk.configuration(raw.url))
    client.user_agent = value
    with pytest.raises(ValueError, match="User-Agent"):
        VersionApi(client).get_rest_api_version()
    assert raw.connections == 0 and raw.data == b""


def test_a_user_agent_that_is_not_text_is_refused(raw: RawServer) -> None:
    client = sdk.ApiClient(sdk.configuration(raw.url))
    client.user_agent = 7  # type: ignore[assignment]
    with pytest.raises(ValueError, match="User-Agent"):
        VersionApi(client).get_rest_api_version()
    assert raw.connections == 0


@pytest.mark.parametrize("value", BAD_VALUES)
def test_a_per_call_header_value_that_cannot_be_sent_is_refused_by_name(
    raw: RawServer, value: str
) -> None:
    client = sdk.ApiClient(sdk.configuration(raw.url))
    with pytest.raises(ValueError, match="X-Probe"):
        VersionApi(client).get_rest_api_version(_headers={"X-Probe": value})
    assert raw.connections == 0 and raw.data == b""


def test_a_valid_user_agent_and_default_header_arrive_as_set(raw: RawServer) -> None:
    client = sdk.ApiClient(sdk.configuration(raw.url, timeout=1))
    client.user_agent = "my-tool/1.0"
    client.set_default_header("X-Trace", "caf\u00e9")
    with pytest.raises(urllib3.exceptions.HTTPError):  # the raw server never answers
        VersionApi(client).get_rest_api_version()
    wire = raw.data.decode("latin-1").lower()
    assert "user-agent: my-tool/1.0" in wire and "x-trace: caf\u00e9" in wire


# ------------------------------------------------------------ a message that looks like a date


@pytest.mark.parametrize(
    "message",
    ["2030-01-23T13:42:42.000+0200", "2030-01-23", "2030-01-23T13:42:42Z", "1737636162000"],
)
def test_an_engine_message_that_looks_like_a_date_stays_text(
    stub: Stub, client: sdk.ApiClient, message: str
) -> None:
    stub.reply({"type": "InvalidRequestException", "message": message, "code": None}, status=404)
    with pytest.raises(ApiException) as error:
        TaskApi(client).get_task("t1")
    data = error.value.data
    assert data is not None and data.message == message and isinstance(data.message, str)
    assert message in str(error.value)


def test_a_header_that_works_is_not_refused_connection_close_arrives(raw: RawServer) -> None:
    client = sdk.ApiClient(sdk.configuration(raw.url, timeout=1))
    with pytest.raises(urllib3.exceptions.HTTPError):  # the raw server never answers
        VersionApi(client).get_rest_api_version(_headers={"Connection": "close"})
    assert "connection: close" in raw.data.decode("latin-1").lower()
