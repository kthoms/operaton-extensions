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
"""End-to-end test of the example (``example/``) against a real engine."""

from __future__ import annotations

import contextlib
import importlib.util
import sys
from pathlib import Path
from types import ModuleType

import pytest

from operaton_rest_client.generated import (
    DeploymentApi,
    HistoricActivityInstanceApi,
    ProcessDefinitionApi,
    TaskApi,
)
from operaton_rest_client.generated.exceptions import NotFoundException
from tests.support import new_client, required

pytestmark = pytest.mark.integration

EXAMPLE = Path(__file__).resolve().parents[1] / "example"


def load(name: str) -> ModuleType:
    spec = importlib.util.spec_from_file_location(f"example_{name}", EXAMPLE / f"{name}.py")
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def test_invoice_approval_example_end_to_end(capsys: pytest.CaptureFixture[str]) -> None:
    example = load("invoice_approval")
    client = new_client()
    deployment_id = example.deploy(client)
    try:
        approved_id = example.start(client, "INV-T1", 1820.5)
        rejected_id = example.start(client, "INV-T2", 25000.0)
        assert [t.name for t in TaskApi(client).get_tasks(process_instance_id=approved_id)] == [
            "Approve invoice"
        ]

        due = example.approve(client, approved_id, approved=True)
        example.approve(client, rejected_id, approved=False)
        assert due.utcoffset() is not None and due.microsecond % 1000 == 0

        state, variables = example.history(client, approved_id)
        assert state == "COMPLETED"
        assert variables["approved"] is True
        assert variables["amount"] == 1820.5
        assert variables["invoiceNumber"] == "INV-T1"
        assert example.history(client, rejected_id)[1]["approved"] is False

        def ended(instance_id: str) -> set[str]:
            activities = HistoricActivityInstanceApi(client).get_historic_activity_instances(
                process_instance_id=instance_id
            )
            return {required(a.activity_id, "activity id") for a in activities}

        assert "invoiceApproved" in ended(approved_id)
        assert "invoiceRejected" in ended(rejected_id)
        assert (
            ProcessDefinitionApi(client).get_process_definition_by_key(example.PROCESS_KEY).key
            == example.PROCESS_KEY
        )

        example.main()
        output = capsys.readouterr().out
        assert "INV-1001 was due " in output
        assert "the engine answered 404 " in output
        assert "No matching task with id no-such-task" in output
    finally:
        with contextlib.suppress(NotFoundException):
            DeploymentApi(client).delete_deployment(deployment_id, cascade=True)
