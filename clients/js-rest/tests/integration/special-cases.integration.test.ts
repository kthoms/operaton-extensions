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
import { afterAll, describe, expect, it } from "vitest";

import {
  DeploymentApi,
  ExternalTaskApi,
  HistoricExternalTaskLogApi,
  HistoricJobLogApi,
  JobApi,
  ProcessDefinitionApi,
  TaskApi,
} from "../../src/index.js";
import { configuration, orderProcess, unique, until } from "./engine.js";

const deployments = new DeploymentApi(configuration);
const jobs = new JobApi(configuration);
const jobLogs = new HistoricJobLogApi(configuration);
const taskLogs = new HistoricExternalTaskLogApi(configuration);
const deploymentIds: string[] = [];

afterAll(async () => {
  for (const id of deploymentIds) {
    await deployments.deleteDeployment({ id, cascade: true });
  }
});

describe("the three text operations that answer 204 although the document lists only 200", () => {
  it("return undefined for a job without a failure and for the creation entries of both logs", async () => {
    // a deployment with an activation time creates a timer job that has not failed
    const activation = new Date(
      Date.UTC(2031, 5, 7, 8, 9, 10, 123) + Math.floor(Math.random() * 86_400_000),
    );
    const created = await deployments.createDeployment({
      deploymentName: unique("sdk-it-204"),
      deploymentActivationTime: activation,
      data: new File([orderProcess(unique("sdk-it-204"), unique("t"))], "activation.bpmn"),
    });
    deploymentIds.push(created.id!);
    const job = (await jobs.getJobs({ timers: true })).find(
      (candidate) => candidate.dueDate?.getTime() === activation.getTime(),
    );
    expect(job, "the activation job").toBeDefined();

    const answer = await jobs.getStacktrace({ id: job!.id! });
    expect(answer).toBeUndefined(); // not "" and not an error
    const raw = await jobs.getStacktraceRaw({ id: job!.id! });
    expect(raw.raw.status).toBe(204);

    const [creation] = await jobLogs.getHistoricJobLogs({ jobId: job!.id!, creationLog: true });
    expect(creation, "the creation entry of the job log").toBeDefined();
    expect(await jobLogs.getStacktraceHistoricJobLog({ id: creation!.id! })).toBeUndefined();

    // an external task: its creation entry has no error details
    const key = unique("sdk-it-204-ext");
    const topic = unique("topic");
    const ext = await deployments.createDeployment({
      deploymentName: unique("sdk-it-204-ext"),
      data: new File([orderProcess(key, topic)], `${key}.bpmn`),
    });
    deploymentIds.push(ext.id!);
    const started = await new ProcessDefinitionApi(configuration).startProcessInstanceByKey({
      key,
      startProcessInstanceDto: {},
    });
    const tasks = new TaskApi(configuration);
    const [task] = await tasks.getTasks({ processInstanceId: started.id! });
    await tasks.complete({ id: task!.id!, completeTaskDto: {} });
    const log = await until("the creation entry of the external task log", async () => {
      const [entry] = await taskLogs.getHistoricExternalTaskLogs({
        processInstanceId: started.id!,
        creationLog: true,
      });
      return entry;
    });
    expect(await taskLogs.getErrorDetailsHistoricExternalTaskLog({ id: log.id! })).toBeUndefined();

    // a failure entry still has its text: the 200 case is not changed
    const workerId = unique("worker");
    const locked = await until("the external task", async () =>
      (
        await new ExternalTaskApi(configuration).fetchAndLock({
          fetchExternalTasksDto: {
            workerId,
            maxTasks: 5,
            topics: [{ topicName: topic, lockDuration: 60_000 }],
          },
        })
      ).find((t) => t.processInstanceId === started.id),
    );
    await new ExternalTaskApi(configuration).handleFailure({
      id: locked.id!,
      externalTaskFailureDto: {
        workerId,
        errorMessage: "no stock",
        errorDetails: "details of the failure",
        retries: 0,
        retryTimeout: 0,
      },
    });
    const [failure] = await taskLogs.getHistoricExternalTaskLogs({
      processInstanceId: started.id!,
      failureLog: true,
    });
    expect(failure).toBeDefined();
    expect(await taskLogs.getErrorDetailsHistoricExternalTaskLog({ id: failure!.id! })).toBe(
      "details of the failure",
    );
  });
});

describe("upload file names", () => {
  const names = [
    "plain.bpmn",
    "with space.bpmn",
    "umlauts äöü ß € ñ.bpmn",
    "it's.bpmn",
    "semi;colon,comma.bpmn",
    "back\\slash.bpmn",
    "percent %41 %22.bpmn",
    "日本語.bpmn",
  ];

  it.each(names)("arrives at the engine unchanged, or is refused: %s", async (name) => {
    const key = unique("sdk-it-name");
    let created;
    try {
      created = await deployments.createDeployment({
        deploymentName: unique("sdk-it-name"),
        data: new File([orderProcess(key, unique("t"))], name),
      });
    } catch (error) {
      // refused by the client before anything was sent is allowed; a refusal by the engine is not
      expect(error).toBeInstanceOf(Error);
      expect((error as Error).name).not.toBe("OperatonApiError");
      return;
    }
    deploymentIds.push(created.id!);
    const resources = await deployments.getDeploymentResources({ id: created.id! });
    expect(resources.map((resource) => resource.name)).toEqual([name]);
  });

  it.each([
    ["a double quote", 'say "hi".bpmn'],
    ["a line feed", "a\nb.bpmn"],
    ["a carriage return", "a\rb.bpmn"],
    ["a NUL", "a\u0000b.bpmn"],
    ["a tab", "a\tb.bpmn"],
    ["DEL", "a\u007fb.bpmn"],
  ])("is refused when it holds %s, and nothing is deployed", async (_what, name) => {
    const before = (await deployments.getDeployments({ name: "sdk-it-ctl" })).length;
    await expect(
      deployments.createDeployment({
        deploymentName: "sdk-it-ctl",
        data: new File([orderProcess(unique("k"), unique("t"))], name),
      }),
    ).rejects.toThrow(RangeError);
    await expect(
      deployments.createDeployment({
        deploymentName: "sdk-it-ctl",
        data: { name, content: orderProcess(unique("k"), unique("t")) },
      }),
    ).rejects.toThrow(RangeError);
    expect((await deployments.getDeployments({ name: "sdk-it-ctl" })).length).toBe(before);
  });
});

describe("a body field the engine does not know", () => {
  it("is ignored silently, so the result is not narrowed by it (on every minor)", async () => {
    const key = unique("sdk-it-unknown");
    const created = await deployments.createDeployment({
      deploymentName: unique("sdk-it-unknown"),
      data: new File([orderProcess(key, unique("t"))], `${key}.bpmn`),
    });
    deploymentIds.push(created.id!);
    const definitions = new ProcessDefinitionApi(configuration);
    await definitions.startProcessInstanceByKey({ key, startProcessInstanceDto: {} });
    const tasks = new TaskApi(configuration);

    const known = await tasks.queryTasks({ taskQueryDto: { processDefinitionKey: key } });
    expect(known).toHaveLength(1);
    // the typed DTOs never send a field the client does not know: it has to be put into the body by hand
    const withUnknown = await tasks.queryTasks(
      { taskQueryDto: { processDefinitionKey: key } },
      ({ init }) =>
        Promise.resolve({
          body: {
            ...(init.body as object),
            aFilterOfANewerEngine: "matches-nothing",
          } as unknown as BodyInit,
        }),
    );
    expect(withUnknown.map((task) => task.id)).toEqual(known.map((task) => task.id));
  });
});
