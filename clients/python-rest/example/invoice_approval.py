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
"""Invoice approval with the Operaton REST API client.

Deploys the invoice approval process, starts two invoices with variables, finds the approval task
of the first, sets its due date, completes it, reads the history, and shows how an error of the
engine is handled.

Usage: ``python invoice_approval.py`` (environment: ``OPERATON_URL``, default
``http://localhost:8080/engine-rest``; ``OPERATON_USER`` and ``OPERATON_PASSWORD`` when the REST
API is protected).
"""

from __future__ import annotations

import os
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import TypeVar

import operaton_rest_client as operaton
from operaton_rest_client.generated import (
    CompleteTaskDto,
    DeploymentApi,
    HistoricProcessInstanceApi,
    HistoricVariableInstanceApi,
    ProcessDefinitionApi,
    StartProcessInstanceDto,
    TaskApi,
    TaskDto,
    VariableValueDto,
)
from operaton_rest_client.generated.exceptions import NotFoundException

T = TypeVar("T")
HERE = Path(__file__).parent
PROCESS_KEY = "invoice-approval"


def build_client() -> operaton.ApiClient:
    """The client of the engine named by the environment."""
    return operaton.ApiClient(
        operaton.configuration(
            os.environ.get("OPERATON_URL", operaton.DEFAULT_HOST),
            username=os.environ.get("OPERATON_USER"),
            password=os.environ.get("OPERATON_PASSWORD"),
        )
    )


def required(value: T | None, what: str) -> T:
    """The engine always answers these fields; a missing one is an error, not an empty default."""
    if value is None:
        raise RuntimeError(f"the engine answered no {what}")
    return value


def deploy(client: operaton.ApiClient) -> str:
    """Deploy the model (the file part is its name and bytes); returns the deployment id."""
    bpmn = HERE / "invoice-approval.bpmn"
    deployment = DeploymentApi(client).create_deployment(
        deployment_name="invoice-approval",
        deploy_changed_only=True,
        data=(bpmn.name, bpmn.read_bytes()),
    )
    return required(deployment.id, "deployment id")


def start(client: operaton.ApiClient, invoice_number: str, amount: float) -> str:
    """Start an invoice with typed variables and return the process instance id."""
    instance = ProcessDefinitionApi(client).start_process_instance_by_key(
        PROCESS_KEY,
        StartProcessInstanceDto(
            business_key=invoice_number,
            variables={
                "invoiceNumber": VariableValueDto(value=invoice_number, type="String"),
                "amount": VariableValueDto(value=amount, type="Double"),
                "received": VariableValueDto(value=datetime.now(timezone.utc), type="Date"),
            },
        ),
    )
    return required(instance.id, "process instance id")


def approve(client: operaton.ApiClient, instance_id: str, approved: bool) -> datetime:
    """Set a due date three days ahead on the approval task and complete it; returns the due date
    as the engine stored it (milliseconds)."""
    tasks = TaskApi(client)
    (task,) = tasks.get_tasks(process_instance_id=instance_id, candidate_group="accounting")
    task_id = required(task.id, "task id")
    due = datetime.now(timezone.utc) + timedelta(days=3)
    # PUT /task/{id} replaces the whole task: start from the task that was read, so that the
    # assignee, owner, description, follow-up date and priority are kept (`from_dict` ignores the
    # fields of the answer that a TaskDto does not have; a request model refuses unknown fields)
    update = required(TaskDto.from_dict(task.to_dict()), "task")
    update.due = due
    tasks.update_task(task_id, task_dto=update)
    stored = required(tasks.get_task(task_id).due, "due date")
    tasks.complete(
        task_id,
        CompleteTaskDto(variables={"approved": VariableValueDto(value=approved, type="Boolean")}),
    )
    return stored


def history(client: operaton.ApiClient, instance_id: str) -> tuple[str, dict[str, object]]:
    """The final state of the instance and its variables, from the history."""
    instance = HistoricProcessInstanceApi(client).get_historic_process_instance(instance_id)
    variables = HistoricVariableInstanceApi(client).get_historic_variable_instances(
        process_instance_id=instance_id
    )
    return (
        required(instance.state, "state"),
        {required(v.name, "variable name"): v.value for v in variables},
    )


def main() -> None:
    client = build_client()
    deploy(client)
    approved_id = start(client, "INV-1001", 1820.5)
    rejected_id = start(client, "INV-1002", 25000.0)
    print(f"started {approved_id} and {rejected_id}")

    due = approve(client, approved_id, approved=True)
    approve(client, rejected_id, approved=False)
    print(f"INV-1001 was due {operaton.format_datetime(due)}")
    for instance_id in (approved_id, rejected_id):
        state, variables = history(client, instance_id)
        print(
            f"{instance_id}: {state}, approved={variables['approved']}, "
            f"amount={variables['amount']}"
        )

    try:
        TaskApi(client).get_task("no-such-task")
    except NotFoundException as error:
        print(f"the engine answered {error.status} {error.error_type}: {error.error_message}")


if __name__ == "__main__":
    main()
