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

import * as sdk from "../../src/index.js";
import { OperatonApiError } from "../../src/index.js";
import {
  OPERATON_VERSION,
  PNG,
  configuration,
  messageProcess,
  orderProcess,
  unique,
} from "./engine.js";

/**
 * Calls every GET operation of the generated client that has no required parameter and reads the
 * answer, with data in the engine. The operations come from the generated code (every `*Api` class of
 * the package and its `<operation>RequestOpts` method, which refuses a call without its required
 * parameters), not from a list written here.
 */

type Operation = { api: string; name: string; path: string };
type Api = Record<string, (...args: unknown[]) => Promise<unknown>>;

type ApiClass = new (configuration: sdk.Configuration) => Api;

const apiClasses = Object.entries(sdk as Record<string, unknown>).filter(
  (entry): entry is [string, ApiClass] =>
    /Api$/.test(entry[0]) &&
    typeof entry[1] === "function" &&
    (entry[1].prototype as unknown) instanceof sdk.BaseAPI,
);

async function findOperations(): Promise<Operation[]> {
  const found: Operation[] = [];
  for (const [api, Class] of apiClasses) {
    const instance = new Class(configuration);
    const names = Object.getOwnPropertyNames(Class.prototype).filter((n) =>
      n.endsWith("RequestOpts"),
    );
    for (const requestOpts of names) {
      let options: sdk.RequestOpts;
      try {
        options = (await instance[requestOpts]!({})) as sdk.RequestOpts;
      } catch (error) {
        if (error instanceof sdk.RequiredError) continue; // has a required parameter
        throw error;
      }
      if (options.method === "GET") {
        found.push({ api, name: requestOpts.slice(0, -"RequestOpts".length), path: options.path });
      }
    }
  }
  return found;
}

const operations = await findOperations();

/**
 * GET operations without required parameters that the engine answers with an error, by design, on
 * an engine in this state: the exact status, and why. Checked on every pin.
 */
const ERRORS_BY_DESIGN: Record<string, { status: number; why: string }> = {
  "HistoricTaskInstanceApi.getHistoricTaskInstanceReport": {
    status: 400,
    why: "the engine requires reportType, which the document does not mark as required: 'Parameter reportType is not set'",
  },
  "HistoryCleanupApi.findCleanupJob": {
    status: 404,
    why: "no history cleanup job exists until a cleanup was scheduled: 'History cleanup jobs are empty'",
  },
  "HistoryCleanupApi.findCleanupJobs": {
    status: 404,
    why: "no history cleanup job exists until a cleanup was scheduled: 'History cleanup jobs are empty'",
  },
  "IdentityApi.getPasswordPolicy": {
    status: 404,
    why: "the image configures no password policy, and answers with the 404 of its web layer, not an engine error",
  },
};

const deploymentIds: string[] = [];

beforeAll(async () => {
  const key = unique("sdk-sweep");
  const topic = unique("sweep");
  const deployment = await new sdk.DeploymentApi(configuration).createDeployment(
    {
      deploymentName: unique("sdk-sweep"),
      data: new File([orderProcess(key, topic)], `${key}.bpmn`),
    },
    sdk.withDeploymentFiles(new File([PNG], `${key}.png`), {
      name: "sweep-message.bpmn",
      content: messageProcess(unique("sdk-sweep-message"), unique("sweep-message")),
    }),
  );
  deploymentIds.push(deployment.id!);
  const definitions = new sdk.ProcessDefinitionApi(configuration);
  const tasks = new sdk.TaskApi(configuration);
  // a running instance at a user task, a finished one, and one with a failed external task (an incident)
  await definitions.startProcessInstanceByKey({
    key,
    startProcessInstanceDto: {
      businessKey: "sweep-1",
      variables: { v: { value: "x", type: "String" } },
    },
  });
  const second = await definitions.startProcessInstanceByKey({
    key,
    startProcessInstanceDto: { businessKey: "sweep-2" },
  });
  const [task] = await tasks.getTasks({ processInstanceId: second.id! });
  await tasks.complete({ id: task!.id!, completeTaskDto: {} });
  const workerId = unique("worker");
  const [locked] = await new sdk.ExternalTaskApi(configuration).fetchAndLock({
    fetchExternalTasksDto: {
      workerId,
      maxTasks: 1,
      topics: [{ topicName: topic, lockDuration: 60_000 }],
    },
  });
  await new sdk.ExternalTaskApi(configuration).handleFailure({
    id: locked!.id!,
    externalTaskFailureDto: {
      workerId,
      errorMessage: "sweep failure",
      errorDetails: "details",
      retries: 0,
      retryTimeout: 0,
    },
  });
});

afterAll(async () => {
  for (const id of deploymentIds) {
    await new sdk.DeploymentApi(configuration).deleteDeployment({ id, cascade: true });
  }
});

describe(`GET operations without required parameters, on Operaton ${OPERATON_VERSION}`, () => {
  it("finds the operations in the generated code", () => {
    expect(apiClasses.length).toBeGreaterThan(40);
    expect(operations.length).toBeGreaterThan(80);
  });

  it.each(operations.map((op) => [`${op.api}.${op.name} GET ${op.path}`, op] as const))(
    "%s",
    async (_title, op) => {
      const Class = apiClasses.find(([name]) => name === op.api)![1];
      const api = new Class(configuration);
      const expected = ERRORS_BY_DESIGN[`${op.api}.${op.name}`];
      if (expected === undefined) {
        // the answer is read by the client: JSON, text or bytes; a failure of any kind fails the test
        await api[op.name]!({});
        return;
      }
      const error = await api[op.name]!({}).then(
        () => undefined,
        (e: unknown) => e,
      );
      expect(error, `should answer ${expected.status}: ${expected.why}`).toBeInstanceOf(
        OperatonApiError,
      );
      expect((error as OperatonApiError).status).toBe(expected.status);
    },
  );

  it("has no stale entry in the table of errors by design", () => {
    const known = new Set(operations.map((op) => `${op.api}.${op.name}`));
    for (const key of Object.keys(ERRORS_BY_DESIGN)) {
      expect(known.has(key), `${key} is no GET operation without required parameters`).toBe(true);
    }
  });
});
