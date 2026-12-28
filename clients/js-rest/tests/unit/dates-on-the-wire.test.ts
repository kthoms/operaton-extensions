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
import { describe, expect, it } from "vitest";

import {
  DeploymentApi,
  HistoricProcessInstanceApi,
  ProcessDefinitionApi,
  TaskApi,
  createConfiguration,
  formatDate,
  parseEngineDate,
} from "../../src/index.js";
import { jsonStub } from "./stub.js";

/** The instant 2030-01-23T11:42:42Z written the ways the contract lists, and the form the engine reads. */
const CASES: [string, Date, string][] = [
  ["UTC", parseEngineDate("2030-01-23T11:42:42.000Z"), "2030-01-23T11:42:42.000+0000"],
  ["+05:30", parseEngineDate("2030-01-23T17:12:42.000+05:30"), "2030-01-23T11:42:42.000+0000"],
  [
    "a negative offset",
    parseEngineDate("2030-01-23T06:42:42.000-0500"),
    "2030-01-23T11:42:42.000+0000",
  ],
  ["microseconds", parseEngineDate("2030-01-23T11:42:42.123456Z"), "2030-01-23T11:42:42.123+0000"],
  ["zero milliseconds", parseEngineDate("2030-01-23T11:42:42Z"), "2030-01-23T11:42:42.000+0000"],
  ["before 1970", parseEngineDate("1955-11-05T06:15:00.250-0800"), "1955-11-05T14:15:00.250+0000"],
];

describe("dates sent to the engine", () => {
  it.each(CASES)("in the body (%s)", async (_name, date, wire) => {
    const stub = await jsonStub({}, 204);
    await new TaskApi(createConfiguration({ baseUrl: stub.baseUrl })).updateTask({
      id: "t1",
      taskDto: { due: date },
    });
    const body = JSON.parse(stub.requests[0]!.text) as { due: string };
    expect(body.due).toBe(wire);
  });

  it.each(CASES)("in a query parameter (%s)", async (_name, date, wire) => {
    const stub = await jsonStub([]);
    await new HistoricProcessInstanceApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).getHistoricProcessInstances({
      startedAfter: date,
    });
    const query = new URL(stub.requests[0]!.url, "http://x").searchParams;
    expect(query.get("startedAfter")).toBe(wire);
  });

  it.each(CASES)("in a form field (%s)", async (_name, date, wire) => {
    const stub = await jsonStub({});
    await new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl })).createDeployment({
      deploymentActivationTime: date,
      data: { name: "p.bpmn", content: "<definitions/>" },
    });
    expect(stub.requests[0]!.text).toContain(
      `name="deployment-activation-time"\r\n\r\n${wire}\r\n`,
    );
  });

  it.each(CASES)(
    "in a string date filter of GET /task, through the public formatter (%s)",
    async (_name, date, wire) => {
      const stub = await jsonStub([]);
      await new TaskApi(createConfiguration({ baseUrl: stub.baseUrl })).getTasks({
        dueAfter: formatDate(date),
        createdOn: formatDate(date),
      });
      const query = new URL(stub.requests[0]!.url, "http://x").searchParams;
      expect(query.get("dueAfter")).toBe(wire);
      expect(query.get("createdOn")).toBe(wire);
    },
  );

  it("refuses an invalid Date, in the body, the query and the form, before anything is sent", async () => {
    const stub = await jsonStub({});
    const config = createConfiguration({ baseUrl: stub.baseUrl });
    const invalid = new Date(Number.NaN);
    await expect(
      new TaskApi(config).updateTask({ id: "t1", taskDto: { due: invalid } }),
    ).rejects.toThrow(RangeError);
    await expect(
      new HistoricProcessInstanceApi(config).getHistoricProcessInstances({ startedAfter: invalid }),
    ).rejects.toThrow(RangeError);
    await expect(
      new DeploymentApi(config).createDeployment({
        deploymentActivationTime: invalid,
        data: { name: "p.bpmn", content: "x" },
      }),
    ).rejects.toThrow(RangeError);
    expect(stub.requests).toHaveLength(0);
  });
});

describe("dates read from the engine", () => {
  const instant = Date.UTC(2030, 0, 23, 11, 42, 42, 123);

  it.each([
    "2030-01-23T13:42:42.123+0200",
    "2030-01-23T13:42:42.123+02:00",
    "2030-01-23T11:42:42.123Z",
    "2030-01-23T11:42:42.123456Z",
    "2030-01-23T11:42:42.123456789Z",
    "2030-01-23T11:42:42.1239Z",
  ])("reads %s", async (text) => {
    const stub = await jsonStub([{ id: "h1", startTime: text, endTime: null }]);
    const [instance] = await new HistoricProcessInstanceApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).getHistoricProcessInstances({});
    expect(instance?.startTime?.getTime()).toBe(instant);
    expect(instance?.endTime).toBeNull();
  });

  it("fails loudly on a date that is no date, and does not hand out an Invalid Date", async () => {
    const stub = await jsonStub([{ id: "h1", startTime: "tomorrow-ish" }]);
    const api = new HistoricProcessInstanceApi(createConfiguration({ baseUrl: stub.baseUrl }));
    await expect(api.getHistoricProcessInstances({})).rejects.toThrow(
      /'tomorrow-ish' is not a date-time/,
    );
  });

  it("reads the instance of a process definition's start form unchanged: dates in other places are not touched", async () => {
    const stub = await jsonStub({
      id: "i1",
      definitionId: "d",
      businessKey: "2030-01-23T13:42:42.000+0200",
    });
    const instance = await new ProcessDefinitionApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).startProcessInstance({
      id: "d",
    });
    expect(instance.businessKey).toBe("2030-01-23T13:42:42.000+0200");
  });
});
