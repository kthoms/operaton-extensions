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
import { afterAll, beforeAll, describe, expect, it } from "vitest";

import {
  DeploymentApi,
  ExternalTaskApi,
  HistoricProcessInstanceApi,
  HistoricVariableInstanceApi,
  JobApi,
  MessageApi,
  OperatonApiError,
  ProcessDefinitionApi,
  ProcessInstanceApi,
  TaskApi,
  VersionApi,
  formatDate,
  parseEngineDate,
  withDeploymentFiles,
  type DeploymentWithDefinitionsDto,
} from "../../src/index.js";
import {
  BINARY,
  OPERATON_VERSION,
  PNG,
  configuration,
  messageProcess,
  orderProcess,
  unique,
  until,
} from "./engine.js";

const deployments = new DeploymentApi(configuration);
const definitions = new ProcessDefinitionApi(configuration);
const instances = new ProcessInstanceApi(configuration);
const tasks = new TaskApi(configuration);
const externalTasks = new ExternalTaskApi(configuration);
const history = new HistoricProcessInstanceApi(configuration);
const historyVariables = new HistoricVariableInstanceApi(configuration);

const key = unique("sdk-it-order");
const topic = unique("ship");
const messageKey = unique("sdk-it-message");
const messageName = unique("payment");
const orderXml = orderProcess(key, topic);
const deploymentIds: string[] = [];
let deployment: DeploymentWithDefinitionsDto;

async function startOrder(
  variables: Record<string, { value: unknown; type?: string }> = {},
): Promise<string> {
  const started = await definitions.startProcessInstanceByKey({
    key,
    startProcessInstanceDto: { businessKey: unique("order"), variables },
  });
  return started.id!;
}

async function onlyTask(processInstanceId: string) {
  const [task, ...rest] = await tasks.getTasks({ processInstanceId });
  expect(rest).toHaveLength(0);
  return task!;
}

beforeAll(async () => {
  // the document has one file per call: withDeploymentFiles adds the others, so that the deployment gets a diagram
  deployment = await deployments.createDeployment(
    {
      deploymentName: unique("sdk-it"),
      enableDuplicateFiltering: false,
      data: new File([orderXml], `${key}.bpmn`),
    },
    withDeploymentFiles(new File([PNG], `${key}.png`), {
      name: `${messageKey}.bpmn`,
      content: messageProcess(messageKey, messageName),
    }),
  );
  deploymentIds.push(deployment.id!);
});

afterAll(async () => {
  for (const id of deploymentIds) {
    await deployments.deleteDeployment({ id, cascade: true });
  }
});

describe("against a real engine", () => {
  it("answers the version of the image", async () => {
    expect((await new VersionApi(configuration).getRestAPIVersion()).version).toBe(
      OPERATON_VERSION,
    );
  });

  it("deploys several files in one call: both models and the diagram, deployment time read as a Date", async () => {
    expect(Object.keys(deployment.deployedProcessDefinitions ?? {})).toHaveLength(2);
    expect(deployment.deploymentTime).toBeInstanceOf(Date);
    expect(Math.abs(deployment.deploymentTime!.getTime() - Date.now())).toBeLessThan(10 * 60_000);
    const resources = await deployments.getDeploymentResources({ id: deployment.id! });
    expect(resources.map((r) => r.name).sort()).toEqual(
      [`${key}.bpmn`, `${key}.png`, `${messageKey}.bpmn`].sort(),
    );
  });

  it("deploys a File under its own name, and has the engine read the activation time to the millisecond", async () => {
    // a time of its own for each run, so that the job can be told from the jobs of other runs
    const activation = new Date(
      Date.UTC(2031, 5, 7, 8, 9, 10, 123) + Math.floor(Math.random() * 86_400_000),
    );
    const timerKey = unique("sdk-it-activation");
    const created = await deployments.createDeployment({
      deploymentName: unique("sdk-it-activation"),
      deploymentActivationTime: activation,
      data: new File([orderProcess(timerKey, unique("t"))], "activation.bpmn", {
        type: "text/xml",
      }),
    });
    deploymentIds.push(created.id!);
    const [resource] = await deployments.getDeploymentResources({ id: created.id! });
    expect(resource?.name).toBe("activation.bpmn");
    const [definition] = await definitions.getProcessDefinitions({ deploymentId: created.id! });
    expect(definition?.suspended).toBe(true); // it is activated at the given time
    const timers = await new JobApi(configuration).getJobs({ timers: true });
    const activationJob = timers.find((job) => job.dueDate?.getTime() === activation.getTime());
    expect(
      activationJob,
      "the job that activates the deployment, due at the activation time",
    ).toBeDefined();
  });

  it("starts with typed variables and reads them back with their types and values", async () => {
    const dateVariable = new Date(Date.UTC(2030, 0, 23, 11, 42, 42, 123));
    const id = await startOrder({
      text: { value: "hello äöü", type: "String" },
      count: { value: 42, type: "Integer" },
      big: { value: 2 ** 40, type: "Long" },
      ratio: { value: 0.1, type: "Double" },
      flag: { value: true, type: "Boolean" },
      nothing: { value: null, type: "Null" },
      json: { value: '{"a":[1,2,{"b":null}]}', type: "Json" },
      looksLikeDate: { value: "2030-01-23T13:42:42.000+0200", type: "String" },
      when: { value: formatDate(dateVariable), type: "Date" },
      // a Date object, as the README shows: only the type makes the engine store a Date
      whenObject: { value: dateVariable, type: "Date" },
      untypedDate: { value: dateVariable },
    });
    // deserializeValues=false: the engine answers the text of a Json variable instead of its parsed tree
    const variables = await instances.getProcessInstanceVariables({ id, deserializeValues: false });
    expect(variables.text).toMatchObject({ type: "String", value: "hello äöü" });
    expect(variables.count).toMatchObject({ type: "Integer", value: 42 });
    expect(variables.big).toMatchObject({ type: "Long", value: 2 ** 40 });
    expect(variables.ratio).toMatchObject({ type: "Double", value: 0.1 });
    expect(variables.flag).toMatchObject({ type: "Boolean", value: true });
    expect(variables.nothing).toMatchObject({ type: "Null", value: null });
    expect(variables.json).toMatchObject({ type: "Json", value: '{"a":[1,2,{"b":null}]}' });
    expect(variables.looksLikeDate).toMatchObject({
      type: "String",
      value: "2030-01-23T13:42:42.000+0200",
    });
    expect(variables.when!.type).toBe("Date");
    expect(parseEngineDate(variables.when!.value).getTime()).toBe(dateVariable.getTime());
    expect(variables.whenObject!.type).toBe("Date");
    expect(parseEngineDate(variables.whenObject!.value).getTime()).toBe(dateVariable.getTime());
    // without `type: "Date"` the engine stores the text it got as a String (documented in the README)
    expect(variables.untypedDate).toMatchObject({
      type: "String",
      value: formatDate(dateVariable),
    });
  });

  it("sets a due date, reads it back and finds the task by it, equal to the millisecond", async () => {
    const id = await startOrder();
    const task = await onlyTask(id);
    expect(task.name).toBe("Review order");
    expect(task.created).toBeInstanceOf(Date);
    // microseconds are cut off, not rounded and not read as milliseconds
    const due = parseEngineDate("2030-01-23T17:12:42.123456+05:30");
    expect(due.getTime()).toBe(Date.UTC(2030, 0, 23, 11, 42, 42, 123));
    await tasks.updateTask({ id: task.id!, taskDto: { ...task, due } });

    const back = await tasks.getTask({ id: task.id! });
    expect(back.due!.getTime()).toBe(due.getTime());

    const before = new Date(due.getTime() - 1);
    const after = new Date(due.getTime() + 1);
    const byFilter = await tasks.getTasks({
      processInstanceId: id,
      dueAfter: formatDate(before),
      dueBefore: formatDate(after),
    });
    expect(byFilter.map((t) => t.id)).toEqual([task.id]);
    const byDate = await tasks.getTasks({ processInstanceId: id, dueDate: formatDate(due) });
    expect(byDate.map((t) => t.id)).toEqual([task.id]);
    const byBody = await tasks.queryTasks({
      taskQueryDto: { processInstanceId: id, dueDate: due },
    });
    expect(byBody.map((t) => t.id)).toEqual([task.id]);
    const excluded = await tasks.getTasks({ processInstanceId: id, dueAfter: formatDate(due) });
    expect(excluded).toHaveLength(0);
    expect(
      await tasks.getTasksCount({ processInstanceId: id, dueBefore: formatDate(after) }),
    ).toEqual({ count: 1 });
  });

  it("completes the task, locks and completes the external task, and reads the history", async () => {
    const id = await startOrder({ orderNo: { value: "A-1", type: "String" } });
    const task = await onlyTask(id);
    await tasks.complete({
      id: task.id!,
      completeTaskDto: { variables: { approved: { value: true, type: "Boolean" } } },
    });

    const workerId = unique("worker");
    const locked = await until("the external task", async () => {
      const result = await externalTasks.fetchAndLock({
        fetchExternalTasksDto: {
          workerId,
          maxTasks: 5,
          topics: [{ topicName: topic, lockDuration: 60_000, variables: ["orderNo"] }],
        },
      });
      return result.find((t) => t.processInstanceId === id);
    });
    expect(locked.lockExpirationTime).toBeInstanceOf(Date);
    expect(locked.lockExpirationTime!.getTime()).toBeGreaterThan(Date.now() - 10 * 60_000);
    expect(locked.variables?.orderNo).toMatchObject({ type: "String", value: "A-1" });
    await externalTasks.completeExternalTaskResource({
      id: locked.id!,
      completeExternalTaskDto: { workerId, variables: { shipped: { value: 3, type: "Integer" } } },
    });

    const [instance] = await history.getHistoricProcessInstances({ processInstanceId: id });
    expect(instance?.state).toBe("COMPLETED");
    expect(instance?.startTime).toBeInstanceOf(Date);
    expect(instance!.endTime!.getTime()).toBeGreaterThanOrEqual(instance!.startTime!.getTime());
    const variables = await historyVariables.getHistoricVariableInstances({
      processInstanceId: id,
    });
    const byName = Object.fromEntries(variables.map((v) => [v.name, v]));
    expect(byName.orderNo).toMatchObject({ type: "String", value: "A-1" });
    expect(byName.approved).toMatchObject({ type: "Boolean", value: true });
    expect(byName.shipped).toMatchObject({ type: "Integer", value: 3 });

    const finished = await history.getHistoricProcessInstances({
      processInstanceId: id,
      finishedAfter: new Date(instance!.endTime!.getTime() - 1),
      finishedBefore: new Date(instance!.endTime!.getTime() + 1),
    });
    expect(finished.map((i) => i.id)).toEqual([id]);
  });

  it("reports a failure of an external task and reads its error details as text", async () => {
    const id = await startOrder();
    await tasks.complete({ id: (await onlyTask(id)).id!, completeTaskDto: {} });
    const workerId = unique("worker");
    const locked = await until("the external task", async () => {
      const result = await externalTasks.fetchAndLock({
        fetchExternalTasksDto: {
          workerId,
          maxTasks: 5,
          topics: [{ topicName: topic, lockDuration: 60_000 }],
        },
      });
      return result.find((t) => t.processInstanceId === id);
    });
    const details =
      "java.lang.IllegalStateException: no stock\n\tat org.example.Shop.ship(Shop.java:7)\nüñí";
    await externalTasks.handleFailure({
      id: locked.id!,
      externalTaskFailureDto: {
        workerId,
        errorMessage: "no stock",
        errorDetails: details,
        retries: 0,
        retryTimeout: 0,
      },
    });
    expect(await externalTasks.getExternalTaskErrorDetails({ id: locked.id! })).toBe(details);
    const [task] = await externalTasks.getExternalTasks({ processInstanceId: id });
    expect(task?.errorMessage).toBe("no stock");
    expect(task?.retries).toBe(0);
  });

  it("correlates a message", async () => {
    const started = await definitions.startProcessInstanceByKey({
      key: messageKey,
      startProcessInstanceDto: {},
    });
    const result = await new MessageApi(configuration).deliverMessage({
      correlationMessageDto: {
        messageName,
        processInstanceId: started.id!,
        processVariables: { paid: { value: 99.5, type: "Double" } },
      },
    });
    expect(result).toBeDefined();
    const [instance] = await history.getHistoricProcessInstances({
      processInstanceId: started.id!,
    });
    expect(instance?.state).toBe("COMPLETED");
    const variables = await historyVariables.getHistoricVariableInstances({
      processInstanceId: started.id!,
    });
    expect(variables.find((v) => v.name === "paid")).toMatchObject({ type: "Double", value: 99.5 });
  });

  it("returns the BPMN XML as deployed, the deployed resource and the diagram byte for byte", async () => {
    const xml = await definitions.getProcessDefinitionBpmn20XmlByKey({ key });
    expect(xml.bpmn20Xml).toBe(orderXml);

    const [definition] = await definitions.getProcessDefinitions({
      key,
      deploymentId: deployment.id!,
    });
    const resource = await deployments.getDeploymentResourceData({
      id: deployment.id!,
      resourceId: (await deployments.getDeploymentResources({ id: deployment.id! })).find(
        (r) => r.name === `${key}.bpmn`,
      )!.id!,
    });
    expect(new Uint8Array(await resource.arrayBuffer())).toEqual(
      new TextEncoder().encode(orderXml),
    );

    const diagram = await definitions.getProcessDefinitionDiagram({ id: definition!.id! });
    expect(diagram).not.toBeNull();
    expect(new Uint8Array(await diagram!.arrayBuffer())).toEqual(PNG);
    const byKey = await definitions.getProcessDefinitionDiagramByKey({ key });
    expect(new Uint8Array(await byKey!.arrayBuffer())).toEqual(PNG);
  });

  it("uploads a binary variable and reads it back byte for byte", async () => {
    const id = await startOrder();
    await instances.setProcessInstanceVariableBinary({
      id,
      varName: "attachment",
      data: { name: "data.bin", content: BINARY as BlobPart },
      valueType: "File",
    });
    const file = await instances.getProcessInstanceVariableBinary({ id, varName: "attachment" });
    expect(new Uint8Array(await file.arrayBuffer())).toEqual(BINARY);
    const variable = await instances.getProcessInstanceVariable({
      id,
      varName: "attachment",
      deserializeValue: false,
    });
    expect(variable).toMatchObject({ type: "File", valueInfo: { filename: "data.bin" } });
  });

  it("rejects a plain Blob before the engine sees it", async () => {
    const id = await startOrder();
    await expect(
      instances.setProcessInstanceVariableBinary({
        id,
        varName: "attachment",
        data: new Blob([BINARY]),
      }),
    ).rejects.toThrow(/without a file name/);
  });

  it("keeps the exact 64-bit value of a Long sent as a string, and reads it rounded: the limit of JavaScript numbers", async () => {
    const id = await startOrder({ big: { value: "9007199254740993", type: "Long" } });
    const [stored] = await historyVariables.getHistoricVariableInstances({
      processInstanceId: id,
      variableName: "big",
    });
    expect(stored?.type).toBe("Long");
    // the engine holds 2^53 + 1; the number that arrives is the nearest double
    expect(stored?.value).toBe(9007199254740992);
    const raw = await fetch(
      `${configuration.basePath}/history/variable-instance?processInstanceId=${id}&variableName=big`,
    );
    expect(await raw.text()).toContain('"value":9007199254740993');
  });

  it("returns the CSV form of a report on request", async () => {
    const response = await history.getHistoricProcessInstanceDurationReportRaw(
      { reportType: "duration", periodUnit: "month" },
      ({ init }) =>
        Promise.resolve({
          headers: { ...(init.headers as Record<string, string>), Accept: "text/csv" },
        }),
    );
    expect(response.raw.headers.get("content-type")).toMatch(/csv/);
    const csv = await response.raw.text();
    expect(csv.split(/\r?\n/)[0]).toContain(",");
  });

  it("raises OperatonApiError for 404 and for 400, with the engine's type and message", async () => {
    const missing = (await instances
      .getProcessInstance({ id: "does-not-exist" })
      .catch((e: unknown) => e)) as OperatonApiError;
    expect(missing).toBeInstanceOf(OperatonApiError);
    expect(missing.status).toBe(404);
    expect(missing.type).toBeTruthy();
    expect(missing.engineMessage).toContain("does-not-exist");
    expect(JSON.parse(missing.body)).toMatchObject({
      type: missing.type,
      message: missing.engineMessage,
    });

    // a date in a form the engine does not read: the string filters of GET /task take what the caller writes
    const invalid = (await tasks
      .getTasks({ dueAfter: "2030-01-23T13:42:42Z" })
      .catch((e: unknown) => e)) as OperatonApiError;
    expect(invalid.status).toBe(400);
    expect(invalid.type).toBe("InvalidRequestException");
    expect(invalid.engineMessage).toContain("dueAfter");

    const parse = (await deployments
      .createDeployment({ data: { name: "broken.bpmn", content: "<definitions>" } })
      .catch((e: unknown) => e)) as OperatonApiError;
    expect(parse.status).toBe(500); // the engine answers a model it cannot parse with 500, not 400
    expect(parse.type).toBe("ProcessEngineException");
    expect(parse.engineMessage).toContain("broken.bpmn");
  });

  it("sends a Date as the value of a Date variable in the engine's form, and reads it back to the millisecond", async () => {
    const instant = new Date(Date.UTC(2030, 0, 23, 11, 42, 42, 123));
    // no formatDate here: the Date goes through the one place that writes JSON bodies
    const id = await startOrder({ when: { value: instant, type: "Date" } });
    const variables = await instances.getProcessInstanceVariables({ id });
    expect(variables.when!.type).toBe("Date");
    expect(parseEngineDate(variables.when!.value).getTime()).toBe(instant.getTime());
  });

  it("refuses '..' as a variable name: it would have deleted the process instance", async () => {
    const id = await startOrder({ keep: { value: "me", type: "String" } });
    const error = await instances
      .deleteProcessInstanceVariable({ id, varName: ".." })
      .catch((e: unknown) => e);
    expect(error).toBeInstanceOf(RangeError);
    // the instance and its variable are still there
    expect((await instances.getProcessInstance({ id })).id).toBe(id);
    expect((await instances.getProcessInstanceVariables({ id })).keep).toMatchObject({
      value: "me",
    });
  });

  it("deletes the deployment, and then it is gone", async () => {
    const created = await deployments.createDeployment({
      data: { name: "gone.bpmn", content: orderProcess(unique("sdk-it-gone"), unique("t")) },
    });
    await deployments.deleteDeployment({ id: created.id!, cascade: true });
    const error = (await deployments
      .getDeployment({ id: created.id! })
      .catch((e: unknown) => e)) as OperatonApiError;
    expect(error.status).toBe(404);
  });
});
