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

"""A local HTTP stub for the unit tests: it records what the client sends and answers what the
test queued. No engine needed."""

from __future__ import annotations

import json
import os
import socket
import threading
import time
from collections import deque
from collections.abc import Iterator
from dataclasses import dataclass, field
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any
from urllib.parse import parse_qsl, urlsplit

import pytest

import operaton_rest_client as sdk


@dataclass
class Received:
    method: str
    target: str
    headers: dict[str, str]
    body: bytes
    header_lines: list[tuple[str, str]] = field(default_factory=list)  # every line, as sent

    @property
    def path(self) -> str:
        return urlsplit(self.target).path

    @property
    def query(self) -> list[tuple[str, str]]:
        return parse_qsl(urlsplit(self.target).query, keep_blank_values=True)

    def json(self) -> Any:
        return json.loads(self.body)


@dataclass
class Reply:
    status: int = 200
    body: bytes = b"{}"
    content_type: str | None = "application/json"
    delay: float = 0.0
    drop: bool = False  # close the connection without an answer
    headers: dict[str, str] = field(default_factory=dict)  # more headers of the answer
    declared_length: int | None = None  # a Content-Length larger than the body: it is cut short


@dataclass
class Stub:
    url: str = ""
    received: list[Received] = field(default_factory=list)
    replies: deque[Reply] = field(default_factory=deque)
    echo_task_id: bool = False  # answer `{"id": <last segment of the path>}` for GET /task/<id>

    def reply(
        self,
        body: Any = None,
        *,
        status: int = 200,
        content_type: str | None = "application/json",
        delay: float = 0.0,
        drop: bool = False,
        headers: dict[str, str] | None = None,
        declared_length: int | None = None,
    ) -> None:
        """Queue one answer; a value that is not bytes is sent as JSON. With nothing queued the
        stub answers 200 and `{}`."""
        if body is None:
            raw = b""
        elif isinstance(body, bytes):
            raw = body
        elif isinstance(body, str):
            raw = body.encode()
        else:
            raw = json.dumps(body).encode()
        self.replies.append(
            Reply(status, raw, content_type, delay, drop, headers or {}, declared_length)
        )

    @property
    def last(self) -> Received:
        return self.received[-1]


@pytest.fixture
def stub() -> Iterator[Stub]:
    state = Stub()

    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def _serve(self) -> None:
            length = int(self.headers.get("Content-Length") or 0)
            body = self.rfile.read(length) if length else b""
            state.received.append(
                Received(
                    self.command,
                    self.path,
                    {k.lower(): v for k, v in self.headers.items()},
                    body,
                    list(self.headers.items()),
                )
            )
            if state.echo_task_id:
                reply = Reply(200, json.dumps({"id": self.path.rsplit("/", 1)[-1]}).encode())
            else:
                reply = state.replies.popleft() if state.replies else Reply()
            if reply.delay:
                time.sleep(reply.delay)
            if reply.drop:
                self.connection.shutdown(socket.SHUT_RDWR)
                self.close_connection = True
                return
            self.send_response(reply.status)
            if reply.content_type:
                self.send_header("Content-Type", reply.content_type)
            for name, value in reply.headers.items():
                self.send_header(name, value)
            self.send_header("Content-Length", str(reply.declared_length or len(reply.body)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(reply.body)
            self.close_connection = True

        do_GET = do_POST = do_PUT = do_DELETE = do_PATCH = do_OPTIONS = _serve

        def log_message(self, *args: Any) -> None:
            pass

    # many threads connect at once in the thread test: the default backlog of 5 resets some
    ThreadingHTTPServer.request_queue_size = 128
    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    server.daemon_threads = True
    state.url = f"http://127.0.0.1:{server.server_address[1]}/engine-rest"
    thread = threading.Thread(
        target=server.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True
    )
    thread.start()
    try:
        yield state
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=5)


@pytest.fixture
def client(stub: Stub) -> Iterator[sdk.ApiClient]:
    yield sdk.ApiClient(sdk.configuration(stub.url, timeout=5))


# ------------------------------------------------------------------ the engine of integration runs


def pytest_collection_finish(session: pytest.Session) -> None:
    """An integration run names the engine version it runs against, or it does not start."""
    selected = any(item.get_closest_marker("integration") for item in session.items)
    if selected and not os.environ.get("OPERATON_VERSION"):
        raise pytest.UsageError(
            "OPERATON_VERSION is not set: integration tests need the image tag of the engine "
            "they run against (and OPERATON_URL when it is not http://localhost:8080/engine-rest)"
        )


SETTLE_SECONDS = 3.0
SETTLE_LIMIT = 180.0


@pytest.fixture(scope="session", autouse=True)
def engine_clock_is_settled(request: pytest.FixtureRequest) -> None:
    """The image's invoice demo moves the engine's clock back by days after the engine started and
    writes its history with those times. Wait once, bounded, until the historic `invoice` instances
    are there and their count no longer changes; no assertion of a test is loosened for it.

    ``OPERATON_WITHOUT_DEMO=1`` skips the wait, for an engine that has no demo data.
    """
    if not any(item.get_closest_marker("integration") for item in request.session.items):
        return
    if os.environ.get("OPERATON_WITHOUT_DEMO") == "1":
        return
    from operaton_rest_client.generated import HistoricProcessInstanceApi
    from tests.support import new_client

    api = HistoricProcessInstanceApi(new_client())
    deadline = time.monotonic() + SETTLE_LIMIT
    last, since = -1, time.monotonic()
    while True:
        count = api.get_historic_process_instances_count(process_definition_key="invoice").count
        now = time.monotonic()
        if count != last:
            last, since = count, now
        elif count and now - since >= SETTLE_SECONDS:
            return
        if now > deadline:
            raise RuntimeError(
                f"the engine's invoice demo data did not settle within {SETTLE_LIMIT:.0f} s "
                f"(historic `invoice` process instances: {count}). If the engine has no demo "
                "data, set OPERATON_WITHOUT_DEMO=1"
            )
        time.sleep(0.5)
