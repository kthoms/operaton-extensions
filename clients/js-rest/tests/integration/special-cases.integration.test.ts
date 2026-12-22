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
  ProcessInstanceApi,
  TaskApi,
  withDeploymentFiles,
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
    "trailback\\",
    "a/b.bpmn",
    "/abs.bpmn",
    "ISO-8859-1''x.bpmn",
    "a;filename=b.bpmn",
    "%22.bpmn",
    "\u00a0nbsp.bpmn",
    "nbsp\u00a0",
    "\u3000ideographic.bpmn",
    "ideographic\u3000",
    // an encoded word that the engine leaves alone: not at the start, with a space inside
    "a=?UTF-8?Q?b?=.bpmn",
    "(=?UTF-8?Q?a=20b?=).bpmn",
    "=?UTF-8?Q?a b?=.bpmn",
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

  it.each([["\u00a0nbsp.bpmn"], ["nbsp\u00a0"], ["\u3000ideographic.bpmn"], ["ideographic\u3000"]])(
    "a name that starts or ends with a Unicode space is not refused and is kept: %j",
    async (name) => {
      const created = await deployments.createDeployment({
        deploymentName: unique("sdk-it-uspace"),
        data: new File([orderProcess(unique("k"), unique("t"))], name),
      });
      deploymentIds.push(created.id!);
      const resources = await deployments.getDeploymentResources({ id: created.id! });
      expect(resources.map((resource) => resource.name)).toEqual([name]);
    },
  );

  it.each([
    ["a leading space", " lead.bpmn"],
    ["a trailing space", "trail.bpmn "],
    ["only a space", " "],
    ["an encoded word (Q)", "=?UTF-8?Q?a=20b?=.bpmn"],
    ["an encoded word with a ? in its text", "=?UTF-8?Q?a?b=20c?=.bpmn"],
    ["an encoded word after white space", "a =?UTF-8?Q?b=20c?=.bpmn"],
    ["an encoded word (B)", "=?UTF-8?B?YWJj?="],
    ["an encoded word with a no-break space", "=?UTF-8?Q?a\u00a0b?=.bpmn"],
    ["an encoded word in a charset only Java knows", "=?IBM037?Q?=C1=C2?=.bpmn"],
    ["a double quote", 'say "hi".bpmn'],
    ["a line feed", "a\nb.bpmn"],
    ["a carriage return", "a\rb.bpmn"],
    ["a NUL", "a\u0000b.bpmn"],
    ["a tab", "a\tb.bpmn"],
    ["DEL", "a\u007fb.bpmn"],
  ])("is refused when it holds %s, and nothing is deployed", async (_what, name) => {
    const ctl = unique("sdk-it-ctl"); // a name of its own: no other test counts or creates deployments under it
    const before = (await deployments.getDeployments({ name: ctl })).length;
    await expect(
      deployments.createDeployment({
        deploymentName: ctl,
        data: new File([orderProcess(unique("k"), unique("t"))], name),
      }),
    ).rejects.toThrow(RangeError);
    await expect(
      deployments.createDeployment({
        deploymentName: ctl,
        data: { name, content: orderProcess(unique("k"), unique("t")) },
      }),
    ).rejects.toThrow(RangeError);
    expect((await deployments.getDeployments({ name: ctl })).length).toBe(before);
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

describe("a form that the engine sends as JSON", () => {
  it("arrives as the text the engine sent, not parsed and printed again", async () => {
    const key = unique("sdk-it-form");
    // odd spacing and key order on purpose: a parse and print would change them
    const form = `{ "components" : [ {"label":"Name",  "type":"textfield", "key":"name"} ],\n  "type":"default",   "id":"f-${key}" }`;
    const bpmn = `<?xml version="1.0" encoding="UTF-8"?>
<bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                  xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"
                  xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                  targetNamespace="http://example.org/sdk-it">
  <bpmn:process id="${key}" isExecutable="true" operaton:historyTimeToLive="1">
    <bpmn:startEvent id="start" operaton:formRef="${key}-form" operaton:formRefBinding="deployment" />
    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="end" />
    <bpmn:endEvent id="end" />
  </bpmn:process>
</bpmn:definitions>`;
    const created = await deployments.createDeployment(
      {
        deploymentName: unique("sdk-it-form"),
        data: new File([bpmn], `${key}.bpmn`),
      },
      withDeploymentFiles(new File([form.replace(`f-${key}`, `${key}-form`)], `${key}.form`)),
    );
    deploymentIds.push(created.id!);
    const definitions = new ProcessDefinitionApi(configuration);
    const [definition] = await definitions.getProcessDefinitions({ deploymentId: created.id! });
    const expected = form.replace(`f-${key}`, `${key}-form`);
    const startForm = await definitions.getDeployedStartForm({ id: definition!.id! });
    expect(startForm).toBe(expected);
    expect(await definitions.getDeployedStartFormByKey({ key })).toBe(expected);
  });
});

describe("doubles", () => {
  it("arrive exactly as written, on every minor", async () => {
    const key = unique("sdk-it-double");
    const created = await deployments.createDeployment({
      deploymentName: unique("sdk-it-double"),
      data: new File([orderProcess(key, unique("t"))], `${key}.bpmn`),
    });
    deploymentIds.push(created.id!);
    const started = await new ProcessDefinitionApi(configuration).startProcessInstanceByKey({
      key,
      startProcessInstanceDto: {
        variables: {
          a: { value: 907.3038322028689, type: "Double" },
          b: { value: 0.9046212365765801, type: "Double" },
        },
      },
    });
    const variables = await new ProcessInstanceApi(configuration).getProcessInstanceVariables({
      id: started.id!,
    });
    expect(variables.a?.value).toBe(907.3038322028689);
    expect(variables.b?.value).toBe(0.9046212365765801);
  });
});
