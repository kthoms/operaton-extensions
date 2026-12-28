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

"""What the integration tests share: the engine under test, polling, and small process models."""

from __future__ import annotations

import os
import struct
import time
import uuid
import zlib
from collections.abc import Callable
from typing import TypeVar

import operaton_rest_client as sdk
from operaton_rest_client.generated import DeploymentApi, DeploymentWithDefinitionsDto

URL = os.environ.get("OPERATON_URL", "http://localhost:8080/engine-rest").rstrip("/")
VERSION = os.environ.get("OPERATON_VERSION")

T = TypeVar("T")


def required(value: T | None, what: str) -> T:
    """A field the engine always answers; a missing one fails the test with its name."""
    if value is None:
        raise AssertionError(f"the engine answered no {what}")
    return value


def new_client() -> sdk.ApiClient:
    return sdk.ApiClient(sdk.configuration(URL, timeout=60))


def wait_for(probe: Callable[[], T | None], what: str, timeout: float = 30.0) -> T:
    """Poll until the probe returns something that is not None or False; no fixed sleeps."""
    deadline = time.monotonic() + timeout
    while True:
        result = probe()
        if result:
            return result
        if time.monotonic() > deadline:
            raise AssertionError(f"timed out after {timeout}s waiting for {what}")
        time.sleep(0.1)


def unique(prefix: str) -> str:
    return f"{prefix}-{uuid.uuid4().hex[:10]}"


HEAD = """<?xml version="1.0" encoding="UTF-8"?>
<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
    xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
    targetNamespace="http://operaton.org/examples/rest-client-tests">
"""


def user_task_process(key: str) -> str:
    return (
        HEAD
        + f"""  <process id="{key}" name="{key}" isExecutable="true"
      operaton:historyTimeToLive="P1D">
    <startEvent id="start"/>
    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
    <userTask id="review" name="Review request"/>
    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
    <endEvent id="end"/>
  </process>
</definitions>
"""
    )


def message_process(key: str, message: str) -> str:
    return (
        HEAD
        + f"""  <message id="msg" name="{message}"/>
  <process id="{key}" name="{key}" isExecutable="true"
      operaton:historyTimeToLive="P1D">
    <startEvent id="start"/>
    <sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
    <intermediateCatchEvent id="wait" name="Wait for answer">
      <messageEventDefinition messageRef="msg"/>
    </intermediateCatchEvent>
    <sequenceFlow id="f2" sourceRef="wait" targetRef="end"/>
    <endEvent id="end"/>
  </process>
</definitions>
"""
    )


def external_task_process(key: str, topic: str) -> str:
    return (
        HEAD
        + f"""  <process id="{key}" name="{key}" isExecutable="true"
      operaton:historyTimeToLive="P1D">
    <startEvent id="start"/>
    <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
    <serviceTask id="work" name="Do work" operaton:type="external" operaton:topic="{topic}"/>
    <sequenceFlow id="f2" sourceRef="work" targetRef="end"/>
    <endEvent id="end"/>
  </process>
</definitions>
"""
    )


def timer_process(key: str) -> str:
    """A process that waits one hour on a timer: it has a job without a failure."""
    return (
        HEAD
        + f"""  <process id="{key}" name="{key}" isExecutable="true"
      operaton:historyTimeToLive="P1D">
    <startEvent id="start"/>
    <sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
    <intermediateCatchEvent id="wait">
      <timerEventDefinition><timeDuration>PT1H</timeDuration></timerEventDefinition>
    </intermediateCatchEvent>
    <sequenceFlow id="f2" sourceRef="wait" targetRef="end"/>
    <endEvent id="end"/>
  </process>
</definitions>
"""
    )


def failing_job_process(key: str) -> str:
    """A process whose first activity is an asynchronous service task with a class that does not
    exist: its job fails with an exception."""
    return (
        HEAD
        + f"""  <process id="{key}" name="{key}" isExecutable="true"
      operaton:historyTimeToLive="P1D">
    <startEvent id="start"/>
    <sequenceFlow id="f1" sourceRef="start" targetRef="boom"/>
    <serviceTask id="boom" operaton:asyncBefore="true"
        operaton:class="io.github.kthoms.DoesNotExist"/>
    <sequenceFlow id="f2" sourceRef="boom" targetRef="end"/>
    <endEvent id="end"/>
  </process>
</definitions>
"""
    )


def form_process(key: str, form: str) -> str:
    """A process whose start form and user task refer to the deployed form file `form`."""
    return (
        HEAD
        + f"""  <process id="{key}" name="{key}" isExecutable="true"
      operaton:historyTimeToLive="P1D">
    <startEvent id="start" operaton:formRef="{form}" operaton:formRefBinding="deployment"/>
    <sequenceFlow id="f1" sourceRef="start" targetRef="review"/>
    <userTask id="review" name="Review request"
        operaton:formRef="{form}" operaton:formRefBinding="deployment"/>
    <sequenceFlow id="f2" sourceRef="review" targetRef="end"/>
    <endEvent id="end"/>
  </process>
</definitions>
"""
    )


def png(width: int = 48, height: int = 48) -> bytes:
    """A real PNG whose bytes cover every value, so that a text decoding or a line-ending
    conversion on the way would show."""

    def chunk(kind: bytes, data: bytes) -> bytes:
        body = kind + data
        return (
            struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)
        )

    rows = b"".join(
        b"\x00" + bytes((x * 5 + y * 3 + c * 85) % 256 for x in range(width) for c in range(3))
        for y in range(height)
    )
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", header)
        + chunk(b"IDAT", zlib.compress(rows))
        + chunk(b"IEND", b"")
    )


def deploy(
    client: sdk.ApiClient, name: str, content: bytes, *, file_name: str | None = None
) -> DeploymentWithDefinitionsDto:
    """Deploy one file: the document has one `data` part per call."""
    return DeploymentApi(client).create_deployment(
        deployment_name=name, data=(file_name or f"{name}.bpmn", content)
    )


def deploy_resources(
    client: sdk.ApiClient, name: str, resources: dict[str, bytes]
) -> DeploymentWithDefinitionsDto:
    """Deploy several files in one deployment (a BPMN model and its diagram image).

    The document has one `data` part per call, so `create_deployment` takes one file. The engine
    reads any number of file parts with different names: this builds that request from the
    generated client's own parts (the snippet of the README, section Limitations).
    """
    request = client.param_serialize(
        method="POST",
        resource_path="/deployment/create",
        header_params={"Accept": "application/json", "Content-Type": "multipart/form-data"},
        post_params=[("deployment-name", name)],
        files={
            f"resource-{i}": (file, content) for i, (file, content) in enumerate(resources.items())
        },
        auth_settings=["basicAuth"],
    )
    response = client.call_api(*request)
    response.read()
    return client.response_deserialize(response, {"200": "DeploymentWithDefinitionsDto"}).data  # type: ignore[no-any-return]
