/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";

import {
  DeploymentApi,
  HistoricActivityInstanceApi,
  HistoricProcessInstanceApi,
  HistoricVariableInstanceApi,
  OperatonApiError,
  ProcessDefinitionApi,
  TaskApi,
  createConfiguration,
  formatDate,
} from "@kthoms/operaton-rest-client";

/** One expense after its decision, as the history of the engine tells it. */
export interface ExpenseResult {
  businessKey: string;
  state: string | null | undefined;
  /** The end event the instance ended in. */
  endedIn: string | null | undefined;
  variables: Record<string, unknown>;
}

export interface ExampleResult {
  deploymentId: string;
  /** The business keys of the tasks found due within 36 hours. */
  dueSoon: (string | null | undefined)[];
  expenses: ExpenseResult[];
  /** What the engine answered when the first task was completed a second time. */
  error: { status: number; type: string | undefined; message: string | undefined };
}

const DAY = 24 * 60 * 60 * 1000;

/**
 * Deploys the expense approval process, submits two expenses, sets a due date on each approval
 * task, finds the ones due soon, decides both, reads the history, and shows what a failed call is.
 */
export async function runExpenseApproval(baseUrl: string): Promise<ExampleResult> {
  const user = process.env.OPERATON_USER;
  const password = process.env.OPERATON_PASSWORD;
  if (user !== undefined && password === undefined) {
    throw new Error(
      "OPERATON_USER is set but OPERATON_PASSWORD is not: set both for an engine with basic authentication, or neither",
    );
  }
  if (user === undefined && password !== undefined) {
    throw new Error(
      "OPERATON_PASSWORD is set but OPERATON_USER is not: set both for an engine with basic authentication, or neither",
    );
  }
  const configuration = createConfiguration({
    baseUrl,
    // the demo image needs no credentials; with authentication enabled, set OPERATON_USER and OPERATON_PASSWORD
    ...(user === undefined || password === undefined
      ? {}
      : { basic: { username: user, password } }),
  });
  const deployments = new DeploymentApi(configuration);
  const definitions = new ProcessDefinitionApi(configuration);
  const tasks = new TaskApi(configuration);

  // 1. deploy: a File keeps its name, which the engine stores as the name of the resource
  const bpmn = await readFile(new URL("../expense-approval.bpmn", import.meta.url));
  const deployment = await deployments.createDeployment({
    deploymentName: "expense-approval",
    data: new File([bpmn], "expense-approval.bpmn", { type: "text/xml" }),
  });
  console.log(
    `deployed ${deployment.name} (${deployment.id}) at ${deployment.deploymentTime?.toISOString()}`,
  );

  // 2. start two instances with typed variables: the type decides how the engine stores the value
  const submitted = [
    { businessKey: "EXP-1001", employee: "Alice", amount: 89.9, approve: true },
    { businessKey: "EXP-1002", employee: "Bob", amount: 12_400, approve: false },
  ];
  const instanceIds = new Map<string, string>();
  for (const expense of submitted) {
    const instance = await definitions.startProcessInstanceByKey({
      key: "expense-approval",
      startProcessInstanceDto: {
        businessKey: expense.businessKey,
        variables: {
          employee: { value: expense.employee, type: "String" },
          amount: { value: expense.amount, type: "Double" },
        },
      },
    });
    instanceIds.set(expense.businessKey, instance.id!);
  }

  // 3. query the approval tasks and set a due date on each: dates are Date objects
  const approvals = await tasks.getTasks({
    processInstanceIdIn: [...instanceIds.values()].join(","),
  });
  const taskOf = new Map(approvals.map((task) => [task.processInstanceId, task]));
  for (const [index, expense] of submitted.entries()) {
    const task = taskOf.get(instanceIds.get(expense.businessKey))!;
    // PUT /task/{id} replaces the whole task: every field that is not sent is cleared (assignee, owner,
    // description, follow-up date, priority). Start from the task that was read, change what you mean to
    await tasks.updateTask({
      id: task.id!,
      taskDto: { ...task, due: new Date(Date.now() + (index + 1) * DAY) },
    });
  }
  // the date filters of GET /task are plain strings in the OpenAPI document: formatDate writes the engine's form
  const dueSoon = await tasks.getTasks({
    processInstanceIdIn: [...instanceIds.values()].join(","),
    dueBefore: formatDate(new Date(Date.now() + DAY + DAY / 2)),
  });
  const keyOf = new Map([...instanceIds].map(([businessKey, id]) => [id, businessKey]));
  console.log(
    `due within 36 hours: ${dueSoon.map((t) => keyOf.get(t.processInstanceId!)).join(", ")}`,
  );

  // 4. decide: complete each task with the decision as a Boolean variable
  for (const expense of submitted) {
    const task = taskOf.get(instanceIds.get(expense.businessKey))!;
    await tasks.complete({
      id: task.id!,
      completeTaskDto: { variables: { approved: { value: expense.approve, type: "Boolean" } } },
    });
  }

  // 5. read the history: how each instance ended, and the variables it holds
  const history = new HistoricProcessInstanceApi(configuration);
  const activities = new HistoricActivityInstanceApi(configuration);
  const variables = new HistoricVariableInstanceApi(configuration);
  const expenses: ExpenseResult[] = [];
  for (const expense of submitted) {
    const processInstanceId = instanceIds.get(expense.businessKey)!;
    const [instance] = await history.getHistoricProcessInstances({ processInstanceId });
    const ended = await activities.getHistoricActivityInstances({
      processInstanceId,
      activityType: "noneEndEvent",
    });
    const held = await variables.getHistoricVariableInstances({ processInstanceId });
    expenses.push({
      businessKey: expense.businessKey,
      state: instance?.state,
      endedIn: ended[0]?.activityName,
      variables: Object.fromEntries(held.map((v) => [v.name, v.value])),
    });
  }
  console.log(expenses.map((e) => `${e.businessKey}: ${e.endedIn}`).join("; "));

  // 6. an error: the task is gone, and the engine says so; OperatonApiError carries what it answered
  const firstTask = taskOf.get(instanceIds.get(submitted[0]!.businessKey))!;
  let error: ExampleResult["error"];
  try {
    await tasks.complete({ id: firstTask.id!, completeTaskDto: {} });
    throw new Error(`completing task ${firstTask.id} a second time should have failed`);
  } catch (caught) {
    if (!(caught instanceof OperatonApiError)) throw caught;
    error = { status: caught.status, type: caught.type, message: caught.engineMessage };
    console.log(`completing it again: ${caught.status} ${caught.type}: ${caught.engineMessage}`);
  }

  return {
    deploymentId: deployment.id!,
    dueSoon: dueSoon.map((t) => keyOf.get(t.processInstanceId!)),
    expenses,
    error,
  };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  runExpenseApproval(process.env.OPERATON_URL ?? "http://localhost:8080/engine-rest").catch(
    (error: unknown) => {
      console.error(error);
      process.exitCode = 1;
    },
  );
}
