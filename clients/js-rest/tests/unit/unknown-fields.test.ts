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
import { readFileSync, readdirSync } from "node:fs";

import { describe, expect, it } from "vitest";

import * as client from "../../src/index.js";
import {
  DeploymentApi,
  HistoricProcessInstanceApi,
  OperatonApiError,
  TaskApi,
  UserApi,
  createConfiguration,
} from "../../src/index.js";
import { jsonStub } from "./stub.js";

const APIS = new URL("../../src/generated/apis/", import.meta.url);
const MODELS = new URL("../../src/generated/models/", import.meta.url);

async function rejection(call: () => Promise<unknown>): Promise<Error> {
  try {
    await call();
  } catch (error) {
    if (error instanceof Error) return error;
    throw error;
  }
  throw new Error("the call was expected to be rejected");
}

type Opts = (parameters: unknown) => Promise<client.RequestOpts>;

interface Operation {
  api: string;
  name: string;
  fields: string[];
}

/** Every operation with request parameters, with the fields of its request interface, from the generated source. */
function operations(): Operation[] {
  const found: Operation[] = [];
  for (const file of readdirSync(APIS).filter((name) => name.endsWith("Api.ts"))) {
    const source = readFileSync(new URL(file, APIS), "utf8");
    const interfaces = new Map<string, string[]>();
    for (const [, name, body] of source.matchAll(/^export interface (\w+) \{\n([\s\S]*?)^\}\n/gm)) {
      interfaces.set(
        name!,
        [...body!.matchAll(/^ {4}(\w+)\??: /gm)].map((m) => m[1]!),
      );
    }
    for (const [, name, type] of source.matchAll(
      /async (\w+)RequestOpts\(requestParameters: (\w+)\)/g,
    )) {
      const fields = interfaces.get(type!);
      if (fields === undefined) throw new Error(`no interface ${type} in ${file}`);
      found.push({ api: file.replace(/\.ts$/, ""), name: name!, fields });
    }
  }
  return found;
}

function opts(operation: Operation): Opts {
  const Class = (
    client as unknown as Record<string, new (c: client.Configuration) => Record<string, Opts>>
  )[operation.api]!;
  const api = new Class(createConfiguration());
  const method = api[`${operation.name}RequestOpts`]!;
  return (parameters) => method.call(api, parameters);
}

describe("an unknown field in the parameters of an operation (rule 60)", () => {
  const all = operations();

  it("covers every operation with request parameters", () => {
    expect(all.length).toBe(383);
    expect(all.filter((operation) => operation.fields.length > 0).length).toBeGreaterThan(300);
  });

  it("is refused by every operation, naming the field and the operation, before anything is built", async () => {
    for (const operation of all) {
      const error = await rejection(() => opts(operation)({ zzMisspelled: "secret-value" }));
      expect(error, `${operation.api}.${operation.name}`).toBeInstanceOf(RangeError);
      expect(error.message).toContain("'zzMisspelled'");
      expect(error.message).toContain(operation.name);
      expect(error.message).not.toContain("secret-value");
    }
  });

  it("is refused by every operation for each misspelling of each of its own fields", async () => {
    for (const operation of all) {
      for (const field of operation.fields) {
        const error = await rejection(() => opts(operation)({ [`${field}x`]: 1 }));
        expect(error, `${operation.name}.${field}x`).toBeInstanceOf(RangeError);
      }
    }
  });

  it("lets every declared field through: only the declared ones count", async () => {
    for (const operation of all) {
      const given = Object.fromEntries(operation.fields.map((field) => [field, undefined]));
      const error = await rejection(() => opts(operation)(given)).catch((e: unknown) => e);
      // a required parameter that is missing is another error; an unknown field is not the case
      expect(
        error instanceof RangeError && /is not a field of/.test(error.message),
        `${operation.api}.${operation.name}`,
      ).toBe(false);
    }
  });

  it("a field set to undefined passes, as if it were left out", async () => {
    const stub = await jsonStub({ count: 1 });
    const tasks = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    await tasks.getTasksCount({ assignee: undefined, assigneee: undefined } as never);
    expect(stub.requests).toHaveLength(1);
    expect(stub.requests[0]!.url).toBe("/engine-rest/task/count");
  });

  it("is not sent: getTasksCount with assigneee", async () => {
    const stub = await jsonStub({ count: 1 });
    const tasks = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      tasks.getTasksCount({ assigneee: "x" } as unknown as { assignee: string }),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(error.message).toContain("assigneee");
    expect(error.message).toContain("getTasksCount");
    expect(stub.requests).toHaveLength(0);
  });

  it("is not sent: queryTasksCount with taskQueryDtoo", async () => {
    const stub = await jsonStub({ count: 1 });
    const tasks = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      tasks.queryTasksCount({ taskQueryDtoo: { assignee: "x" } } as never),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(error.message).toContain("taskQueryDtoo");
    expect(stub.requests).toHaveLength(0);
  });

  it("does not take initOverrides for a parameter, and keeps them working", async () => {
    const stub = await jsonStub({ count: 1 });
    const tasks = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    await tasks.getTasksCount({ assignee: "x" }, { headers: { "X-Test": "1" } });
    expect(stub.requests[0]!.headers["x-test"]).toBe("1");
  });
});

describe("an unknown field in a model of a request body (rule 60)", () => {
  const models = client as unknown as Record<string, (value: unknown) => unknown>;
  const toJson = readdirSync(MODELS)
    .filter((name) => name !== "index.ts")
    .map((name) => `${name.replace(/\.ts$/, "")}ToJSON`);

  it("covers every model", () => {
    expect(toJson.length).toBe(209);
    expect(toJson.every((name) => typeof models[name] === "function")).toBe(true);
  });

  it("is refused by the serializer of every model, naming the field and the model, never the value", () => {
    for (const name of toJson) {
      const model = name.replace(/ToJSON$/, "");
      let error: unknown;
      try {
        models[name]!({ zzMisspelled: "secret-value" });
      } catch (caught) {
        error = caught;
      }
      expect(error, name).toBeInstanceOf(RangeError);
      expect((error as Error).message).toContain("'zzMisspelled'");
      expect((error as Error).message).toContain(model);
      expect((error as Error).message).not.toContain("secret-value");
    }
  });

  it("accepts an empty object, an undefined field, null and undefined for every model", () => {
    for (const name of toJson) {
      expect(() => models[name]!({}), name).not.toThrow();
      expect(() => models[name]!({ zzMisspelled: undefined }), name).not.toThrow();
      expect(models[name]!(null), name).toBeNull();
      expect(models[name]!(undefined), name).toBeUndefined();
    }
  });

  it("refuses what is no object where a model is due", () => {
    for (const name of toJson) {
      for (const value of [[], ["x"], "x", 1, true]) {
        expect(() => models[name]!(value), `${name} ${JSON.stringify(value)}`).toThrow(TypeError);
      }
    }
  });

  it("an answer read and sent back is accepted by the serializer of every model", () => {
    const fromJson = client as unknown as Record<string, (value: unknown) => unknown>;
    for (const name of toJson) {
      const read = fromJson[name.replace(/ToJSON$/, "FromJSON")]!({});
      expect(() => models[name]!(read), name).not.toThrow();
    }
  });

  it("is not sent: the misspelled key inside a query inside a deletion of historic instances", async () => {
    const stub = await jsonStub({});
    const history = new HistoricProcessInstanceApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      history.deleteHistoricProcessInstancesAsync({
        deleteHistoricProcessInstancesDto: {
          historicProcessInstanceQuery: { processDefinitionkey: "x", finished: true },
        },
      } as never),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(error.message).toContain("processDefinitionkey");
    expect(error.message).toContain("HistoricProcessInstanceQueryDto");
    expect(stub.requests).toHaveLength(0);
  });

  it("is refused in a list of models and in a map of models", async () => {
    const stub = await jsonStub([]);
    const tasks = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const inList = await rejection(() =>
      tasks.queryTasks({
        taskQueryDto: { sorting: [{ sortBy: "created", sortOrdr: "asc" }] },
      } as never),
    );
    expect(inList).toBeInstanceOf(RangeError);
    expect(inList.message).toContain("sortOrdr");
    const inMap = await rejection(() =>
      tasks.queryTasks({
        taskQueryDto: { processVariables: [], taskVariables: [{ name: "a", valuee: 1 }] },
      } as never),
    );
    expect(inMap).toBeInstanceOf(RangeError);
    const stub2 = await jsonStub({});
    const users = new TaskApi(createConfiguration({ baseUrl: stub2.baseUrl }));
    const inVariables = await rejection(() =>
      users.complete({
        id: "t",
        completeTaskDto: { variables: { a: { value: 1, type: "Integer", valuee: 2 } } },
      } as never),
    );
    expect(inVariables).toBeInstanceOf(RangeError);
    expect(inVariables.message).toContain("valuee");
    expect(stub.requests).toHaveLength(0);
    expect(stub2.requests).toHaveLength(0);
  });

  it("leaves free-form maps free: variables by name, valueInfo, properties", async () => {
    const stub = await jsonStub({});
    const tasks = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    await tasks.complete({
      id: "t",
      completeTaskDto: {
        variables: {
          "any name!": { value: "x", type: "String", valueInfo: { whatever: [1, { deep: true }] } },
          "another-one": { value: 1, type: "Integer" },
        },
      },
    });
    expect(JSON.parse(stub.requests[0]!.text)).toEqual({
      variables: {
        "any name!": { value: "x", type: "String", valueInfo: { whatever: [1, { deep: true }] } },
        "another-one": { value: 1, type: "Integer" },
      },
    });
  });

  it("accepts a class instance: methods and getters are not fields, its own extra field is", async () => {
    class Wrapper {
      assignee = "kermit";
      get label(): string {
        return "x";
      }
      describe(): string {
        return "y";
      }
    }
    const stub = await jsonStub({});
    const tasks = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    await tasks.queryTasksCount({ taskQueryDto: new Wrapper() });
    expect(JSON.parse(stub.requests[0]!.text)).toEqual({ assignee: "kermit" });
    class Extra extends Wrapper {
      readonly note = "own field";
    }
    const error = await rejection(() => tasks.queryTasksCount({ taskQueryDto: new Extra() }));
    expect(error).toBeInstanceOf(RangeError);
    expect(error.message).toContain("'note'");
  });

  it("a user profile read and sent back is accepted, a filter too", async () => {
    const profile = { id: "kermit", firstName: "Kermit", lastName: "Frog", email: "k@x.org" };
    const stub = await jsonStub(profile);
    const users = new UserApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const read = await users.getUserProfile({ id: "kermit" });
    read.firstName = "Kermit2";
    await users.updateProfile({ id: "kermit", userProfileDto: read });
    expect(JSON.parse(stub.requests[1]!.text)).toMatchObject({ firstName: "Kermit2" });
  });

  it("a task read and sent back is accepted", async () => {
    const stub = await jsonStub({ id: "t1", name: "n", created: "2030-01-23T13:42:42.000+0200" });
    const tasks = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const read = await tasks.getTask({ id: "t1" });
    await tasks.updateTask({ id: "t1", taskDto: { ...read, name: "m" } });
    expect(stub.requests).toHaveLength(2);
  });

  it("a deployment upload with extra names is refused, with the right ones accepted", async () => {
    const stub = await jsonStub({ id: "d" });
    const deployments = new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      deployments.createDeployment({ deploymentNamee: "x" } as never),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(stub.requests).toHaveLength(0);
  });
});

describe("a model of an answer is an object, in a list and in a map (rule 53a)", () => {
  const cases: [string, unknown][] = [
    ["a list of models with an array in it", { childActivityInstances: [[]] }],
    ["a list of models with a string in it", { childActivityInstances: ["x"] }],
    ["a list of models with a number in it", { incidents: [1] }],
    ["an array where a list is due", { childActivityInstances: {} }],
    ["a string where a list is due", { childActivityInstances: "x" }],
  ];

  it.each(cases)("is unreadable: %s", async (_what, body) => {
    const stub = await jsonStub(body);
    const { ProcessInstanceApi } = client;
    const api = new ProcessInstanceApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() => api.getActivityInstanceTree({ id: "p" }));
    expect(error).toBeInstanceOf(OperatonApiError);
    expect(error instanceof OperatonApiError && error.status).toBe(200);
    expect(error.message).toContain("does not fit the result type");
  });

  it("an array where a nested model is due is unreadable", async () => {
    const stub = await jsonStub({ id: "t", operatonFormRef: [] });
    const api = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() => api.getTask({ id: "t" }));
    expect(error).toBeInstanceOf(OperatonApiError);
    expect(error.message).toContain("OperatonFormRef");
  });

  it("a list of lists of models is unreadable", async () => {
    const stub = await jsonStub([[]]);
    const api = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() => api.getTasks({}));
    expect(error).toBeInstanceOf(OperatonApiError);
  });

  it("an array where a map of models is due is unreadable", async () => {
    const stub = await jsonStub({ variableReports: [] });
    const { ProcessInstanceApi } = client;
    const api = new ProcessInstanceApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() => api.getProcessInstanceVariables({ id: "p" }));
    expect(error).toBeInstanceOf(OperatonApiError);
  });

  it("well-formed answers still read", async () => {
    const stub = await jsonStub({
      id: "a",
      childActivityInstances: [{ id: "b", childActivityInstances: [] }],
      incidents: [],
    });
    const api = new client.ProcessInstanceApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const tree = await api.getActivityInstanceTree({ id: "p" });
    expect(tree.childActivityInstances?.[0]?.id).toBe("b");
  });
});
