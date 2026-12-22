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
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";

import { describe, expect, it } from "vitest";

import * as client from "../../src/index.js";
import {
  Configuration,
  DeploymentApi,
  FetchError,
  RequiredError,
  OperatonApiError,
  ProcessDefinitionApi,
  ProcessInstanceApi,
  TaskApi,
  VersionApi,
  createConfiguration,
  parseDate,
} from "../../src/index.js";
import { jsonStub, startStub } from "./stub.js";

const version = { version: "2.2.3" };
const SECRET = "s3cr3t-value";

/** Runs the call and returns what it rejected with (the test fails when it resolves). */
async function rejection(call: () => Promise<unknown>): Promise<Error> {
  try {
    await call();
  } catch (error) {
    if (error instanceof Error) return error;
    throw error;
  }
  throw new Error("the call was expected to be rejected");
}

function asApiError(error: Error): OperatonApiError {
  if (!(error instanceof OperatonApiError)) {
    throw new Error(`expected an OperatonApiError, got ${error.name}`, { cause: error });
  }
  return error;
}

function everyText(error: Error): string {
  const parts: string[] = [];
  for (let e: unknown = error; e instanceof Error; e = e.cause) {
    parts.push(e.name, e.message, e.stack ?? "");
  }
  return parts.join("\n");
}

describe("a JSON body is written in one place (Date, NaN, Infinity)", () => {
  const instant = new Date(Date.UTC(2030, 0, 23, 11, 42, 42, 123));
  const wire = "2030-01-23T11:42:42.123+0000";

  async function start(value: unknown): Promise<Record<string, unknown>> {
    const stub = await jsonStub({ id: "i1" });
    await new ProcessDefinitionApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).startProcessInstanceByKey({
      key: "order",
      startProcessInstanceDto: { variables: { v: { value, type: "Json" } } },
    });
    expect(stub.requests).toHaveLength(1);
    return JSON.parse(stub.requests[0]!.text) as Record<string, unknown>;
  }

  it("writes a Date as the value of a variable in the engine's form", async () => {
    const body = await start(instant);
    expect(body).toEqual({ variables: { v: { value: wire, type: "Json" } } });
  });

  it("writes a Date in the value of a variable of a query, in a nested object and in an array", async () => {
    const stub = await jsonStub([]);
    await new TaskApi(createConfiguration({ baseUrl: stub.baseUrl })).queryTasks({
      taskQueryDto: { taskVariables: [{ name: "due", operator: "gt", value: instant }] },
    });
    expect(JSON.parse(stub.requests[0]!.text)).toEqual({
      taskVariables: [{ name: "due", operator: "gt", value: wire }],
    });
    expect(await start({ a: { b: [instant, { c: instant }] }, s: "x" })).toEqual({
      variables: { v: { value: { a: { b: [wire, { c: wire }] }, s: "x" }, type: "Json" } },
    });
  });

  it("never writes the form with Z", async () => {
    const body = JSON.stringify(await start(instant));
    expect(body).not.toMatch(/Z"/);
  });

  it.each([
    ["NaN", Number.NaN],
    ["Infinity", Number.POSITIVE_INFINITY],
    ["-Infinity", Number.NEGATIVE_INFINITY],
  ])("refuses %s instead of sending null", async (_name, value) => {
    const stub = await jsonStub({ id: "i1" });
    const error = await rejection(() =>
      new ProcessDefinitionApi(
        createConfiguration({ baseUrl: stub.baseUrl }),
      ).startProcessInstanceByKey({
        key: "order",
        startProcessInstanceDto: { variables: { v: { value, type: "Double" } } },
      }),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(stub.requests).toHaveLength(0);
  });

  it("refuses an invalid Date", async () => {
    const stub = await jsonStub({ id: "i1" });
    const error = await rejection(() =>
      new ProcessDefinitionApi(
        createConfiguration({ baseUrl: stub.baseUrl }),
      ).startProcessInstanceByKey({
        key: "order",
        startProcessInstanceDto: {
          variables: { v: { value: new Date("nonsense"), type: "Date" } },
        },
      }),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(stub.requests).toHaveLength(0);
  });

  it("refuses NaN as a query parameter", async () => {
    const stub = await jsonStub([]);
    const error = await rejection(() =>
      new TaskApi(createConfiguration({ baseUrl: stub.baseUrl })).getTasks({
        priority: Number.NaN,
      }),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(stub.requests).toHaveLength(0);
  });
});

describe("values typed as a bare object in the document are any value", () => {
  it("sends a string, a number and a boolean as variableValue of a history query, as it is", async () => {
    const stub = await jsonStub([]);
    const api = new client.HistoricVariableInstanceApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    );
    await api.getHistoricVariableInstances({ variableName: "n", variableValue: "abc" });
    await api.getHistoricVariableInstances({ variableName: "n", variableValue: 42 });
    await api.getHistoricVariableInstances({ variableName: "n", variableValue: true });
    await api.queryHistoricVariableInstances({
      historicVariableInstanceQueryDto: { variableValue: "abc" },
    });
    expect(stub.requests.map((r) => r.url)).toEqual([
      "/engine-rest/history/variable-instance?variableName=n&variableValue=abc",
      "/engine-rest/history/variable-instance?variableName=n&variableValue=42",
      "/engine-rest/history/variable-instance?variableName=n&variableValue=true",
      "/engine-rest/history/variable-instance",
    ]);
    expect(JSON.parse(stub.requests[3]!.text)).toEqual({ variableValue: "abc" });
  });

  it("reads a string, a number and a boolean as the value of a history record", async () => {
    const stub = await jsonStub([
      { id: "1", value: "text" },
      { id: "2", value: 7 },
      { id: "3", value: false },
    ]);
    const details = await new client.HistoricDetailApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).getHistoricDetails({});
    const values: unknown[] = details.map((detail) => detail.value);
    expect(values).toEqual(["text", 7, false]);
    const text: string = details[0]!.value as string; // typed: any, not object
    expect(text).toBe("text");
  });
});

describe("file content", () => {
  async function upload(content: unknown): Promise<unknown> {
    const stub = await jsonStub({ id: "d1" });
    return rejection(() =>
      new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl })).createDeployment({
        data: { name: "a.bpmn", content: content as never },
      }),
    ).catch((error: unknown) => error);
  }

  it.each([
    ["null", null],
    ["undefined", undefined],
    ["a number", 5],
    ["an object", { a: 1 }],
  ])("refuses %s as the content", async (_name, content) => {
    const error = await upload(content);
    expect(error).toBeInstanceOf(TypeError);
  });

  it.each([
    ["a string", "<definitions/>"],
    ["a typed array", new Uint8Array([1, 2, 3])],
    ["an ArrayBuffer", new Uint8Array([1, 2, 3]).buffer],
    ["a Blob", new Blob(["x"])],
  ])("accepts %s as the content", async (_name, content) => {
    const stub = await jsonStub({ id: "d1" });
    await new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl })).createDeployment({
      data: { name: "a.bpmn", content: content as never },
    });
    expect(stub.requests[0]!.text).toContain('filename="a.bpmn"');
  });
});

describe("a calendar date that does not exist", () => {
  it("is refused by parseDate, not returned as an Invalid Date", () => {
    expect(() => parseDate("2030-02-30")).toThrow(RangeError);
    expect(() => parseDate("2030-13-01")).toThrow(RangeError);
    const valid = parseDate("2030-02-28");
    expect(valid.getFullYear()).toBe(2030);
    expect(valid.getMonth()).toBe(1);
    expect(valid.getDate()).toBe(28);
  });
});

describe("the base URL", () => {
  it.each([
    ["user info", `http://bob:${SECRET}@127.0.0.1:1/engine-rest`],
    ["a user name only", `http://${SECRET}@127.0.0.1:1/engine-rest`],
    ["a query", "http://127.0.0.1:1/engine-rest?x=1"],
    ["an empty query", "http://127.0.0.1:1/engine-rest?"],
    ["a fragment", "http://127.0.0.1:1/engine-rest#x"],
  ])("is refused with %s, without showing it", (_name, baseUrl) => {
    for (const build of [
      () => createConfiguration({ baseUrl }),
      () => new Configuration({ basePath: baseUrl }),
    ]) {
      let error: unknown;
      try {
        build();
      } catch (thrown) {
        error = thrown;
      }
      expect(error).toBeInstanceOf(TypeError);
      expect(everyText(error as Error)).not.toContain(SECRET);
      expect(everyText(error as Error)).not.toContain("bob");
    }
  });

  it.each([
    `ftp://bob:${SECRET}@example.org/x`,
    `http://bob:${SECRET}@[bad/engine-rest`,
    `not a url ${SECRET}`,
    `${SECRET}:8080`,
  ])("never shows the value when it is no http(s) URL", (baseUrl) => {
    let error: unknown;
    try {
      createConfiguration({ baseUrl });
    } catch (thrown) {
      error = thrown;
    }
    expect(error).toBeInstanceOf(TypeError);
    expect(everyText(error as Error)).not.toContain(SECRET);
  });
});

describe("a token or a header value with a line break", () => {
  const bad = `${SECRET}\r\nX-Injected: 1`;

  it("is refused without showing it: a token", () => {
    let error: unknown;
    try {
      createConfiguration({ bearerToken: bad });
    } catch (thrown) {
      error = thrown;
    }
    expect(error).toBeInstanceOf(TypeError);
    expect(everyText(error as Error)).not.toContain(SECRET);
  });

  it("is refused without showing it: the token a function returns, with no request sent", async () => {
    const stub = await jsonStub(version);
    const error = await rejection(() =>
      new VersionApi(
        createConfiguration({ baseUrl: stub.baseUrl, bearerToken: () => bad }),
      ).getRestAPIVersion(),
    );
    expect(error).toBeInstanceOf(TypeError);
    expect(everyText(error)).not.toContain(SECRET);
    expect(stub.requests).toHaveLength(0);
  });

  it("is refused without showing it: a configured header and a header of one call", async () => {
    expect(() => createConfiguration({ headers: { "X-Api-Key": bad } })).toThrow(TypeError);
    let configured: unknown;
    try {
      createConfiguration({ headers: { "X-Api-Key": bad } });
    } catch (thrown) {
      configured = thrown;
    }
    expect(everyText(configured as Error)).not.toContain(SECRET);

    const stub = await jsonStub(version);
    const error = await rejection(() =>
      new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion({
        headers: { "X-Api-Key": bad },
      }),
    );
    expect(error).toBeInstanceOf(TypeError);
    expect(everyText(error)).not.toContain(SECRET);
    expect(stub.requests).toHaveLength(0);
  });

  it("is refused for a header name that is not a name", () => {
    expect(() => createConfiguration({ headers: { "bad name": "x" } })).toThrow(
      /not a valid header name/,
    );
  });

  it("allows a trailing space and non-ASCII Latin-1 text", () => {
    expect(() => createConfiguration({ headers: { "X-Name": "Müller " } })).not.toThrow();
  });
});

describe("incomplete credentials", () => {
  it("are refused in createConfiguration and in the generated Configuration", () => {
    expect(() => new Configuration({ accessToken: "" })).toThrow(/non-empty string/);
    expect(() => new Configuration({ accessToken: null as never })).toThrow(TypeError);
    expect(() => new Configuration({ username: "demo" })).toThrow(/both username and password/);
    expect(() => new Configuration({ password: "demo" })).toThrow(/both username and password/);
    expect(() => new Configuration({ username: "", password: "x" })).toThrow(TypeError);
    expect(() => new Configuration({ username: "a", password: 5 as never })).toThrow(TypeError);
    expect(() =>
      createConfiguration({ basic: { username: undefined, password: undefined } as never }),
    ).toThrow(/both username and password/);
    expect(() => createConfiguration({ basic: { username: "a" } as never })).toThrow(TypeError);
    expect(() => createConfiguration({ basic: null as never })).toThrow(TypeError);
  });

  it("allow an empty password", () => {
    expect(() => createConfiguration({ basic: { username: "demo", password: "" } })).not.toThrow();
  });
});

describe("the timeout", () => {
  it.each([0, 1, 30_000, 2_147_483_647])("accepts %d", (timeout) => {
    expect(createConfiguration({ timeout }).timeout).toBe(timeout);
    expect(new Configuration({ timeout }).timeout).toBe(timeout);
  });

  it.each([2_147_483_648, 4_294_967_296, 0.5, 1.5, -1, Number.NaN, Number.POSITIVE_INFINITY])(
    "refuses %s in createConfiguration and in a Configuration",
    (timeout) => {
      expect(() => createConfiguration({ timeout })).toThrow(RangeError);
      expect(() => new Configuration({ timeout })).toThrow(RangeError);
    },
  );

  it("refuses a value that is no number", () => {
    expect(() => createConfiguration({ timeout: "5" as never })).toThrow(RangeError);
  });

  it("bounds a token function that never answers, with no request sent: a FetchError caused by the TimeoutError", async () => {
    const stub = await jsonStub(version);
    const started = Date.now();
    const error = await rejection(() =>
      new VersionApi(
        createConfiguration({
          baseUrl: stub.baseUrl,
          timeout: 150,
          bearerToken: () => new Promise<string>(() => undefined),
        }),
      ).getRestAPIVersion(),
    );
    expect(error).toBeInstanceOf(FetchError);
    expect(error.cause instanceof Error ? error.cause.name : undefined).toBe("TimeoutError");
    expect(error.message).toMatch(/^GET \/version failed: TimeoutError/);
    expect(Date.now() - started).toBeLessThan(5000);
    expect(stub.requests).toHaveLength(0);
  });

  it("does not bound a token function when the timeout is 0", async () => {
    const stub = await jsonStub(version);
    const answer = await new VersionApi(
      createConfiguration({
        baseUrl: stub.baseUrl,
        timeout: 0,
        bearerToken: () => new Promise<string>((resolve) => setTimeout(() => resolve("t"), 100)),
      }),
    ).getRestAPIVersion();
    expect(answer.version).toBe("2.2.3");
    expect(stub.requests[0]!.headers.authorization).toBe("Bearer t");
  });
});

describe("redirects are not followed", () => {
  it("raises an error with the status and the Location of a 302 on a void operation", async () => {
    const stub = await startStub(() => ({ status: 302, headers: { Location: "/login" } }));
    const error = await rejection(() =>
      new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl })).deleteDeployment({
        id: "d1",
      }),
    );
    expect(error).toBeInstanceOf(OperatonApiError);
    const apiError = asApiError(error);
    expect(apiError.status).toBe(302);
    expect(apiError.headers.get("location")).toBe("/login");
    expect(stub.requests).toHaveLength(1);
    expect(stub.requests[0]!.method).toBe("DELETE");
  });

  it("raises an error for a 301 on a POST instead of repeating it as a GET", async () => {
    const stub = await startStub(() => ({ status: 301, headers: { Location: "/elsewhere" } }));
    const error = await rejection(() =>
      new ProcessDefinitionApi(
        createConfiguration({ baseUrl: stub.baseUrl }),
      ).startProcessInstanceByKey({ key: "order", startProcessInstanceDto: {} }),
    );
    expect(asApiError(error).status).toBe(301);
    expect(stub.requests.map((r) => r.method)).toEqual(["POST"]);
  });

  it("sends nothing to the other host of a 307", async () => {
    const other = await jsonStub({ id: "leaked" });
    const origin = await startStub(() => ({
      status: 307,
      headers: { Location: `${other.baseUrl}/process-definition/key/order/start` },
    }));
    const error = await rejection(() =>
      new ProcessDefinitionApi(
        createConfiguration({ baseUrl: origin.baseUrl, headers: { "X-Api-Key": SECRET } }),
      ).startProcessInstanceByKey({
        key: "order",
        startProcessInstanceDto: { variables: { v: { value: "secret", type: "String" } } },
      }),
    );
    expect(asApiError(error).status).toBe(307);
    expect(origin.requests).toHaveLength(1);
    expect(other.requests).toHaveLength(0);
  });
});

describe("an answer that cannot be read", () => {
  it("is an OperatonApiError with status, URL and body, and the parser's error as the cause", async () => {
    const stub = await startStub(() => ({
      status: 200,
      headers: { "Content-Type": "text/html" },
      body: "<html>please sign in</html>",
    }));
    const error = await rejection(() =>
      new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
    );
    expect(error).toBeInstanceOf(OperatonApiError);
    const apiError = asApiError(error);
    expect(apiError.status).toBe(200);
    expect(apiError.url).toBe(`${stub.baseUrl}/version`);
    expect(apiError.body).toBe("<html>please sign in</html>");
    expect(apiError.cause).toBeInstanceOf(SyntaxError);
    expect(apiError.message).toContain("please sign in");
  });

  it("is the same for a truncated JSON answer and an empty one", async () => {
    for (const body of ['{"version": "2.', ""]) {
      const stub = await startStub(() => ({ status: 200, body }));
      const error = await rejection(() =>
        new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
      );
      expect(error).toBeInstanceOf(OperatonApiError);
      expect(asApiError(error).body).toBe(body);
      expect(asApiError(error).cause).toBeInstanceOf(SyntaxError);
    }
  });
});

describe("what an error shows", () => {
  it("keeps the response headers out of the enumerable properties, and readable", async () => {
    const stub = await startStub(() => ({
      status: 500,
      headers: { "Content-Type": "application/json", "Set-Cookie": "JSESSIONID=abc" },
      body: '{"type":"RestException","message":"boom"}',
    }));
    const error = asApiError(
      await rejection(() =>
        new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
      ),
    );
    expect(Object.keys(error)).not.toContain("headers");
    expect(JSON.stringify(Object.entries(error))).not.toContain("JSESSIONID");
    expect(error.headers.get("set-cookie")).toBe("JSESSIONID=abc");
  });

  it("names the method, the path and the reason in a FetchError, without the query", async () => {
    const server = createServer();
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const { port } = server.address() as AddressInfo;
    await new Promise((resolve) => server.close(resolve)); // nothing listens on the port now
    const error = await rejection(() =>
      new TaskApi(
        createConfiguration({ baseUrl: `http://127.0.0.1:${port}/engine-rest`, timeout: 2000 }),
      ).getTasks({ assignee: SECRET }),
    );
    expect(error).toBeInstanceOf(FetchError);
    expect(error.message).toMatch(/^GET \/engine-rest\/task failed: TypeError: fetch failed/);
    expect(error.message).not.toContain(SECRET);
    expect(error.message).toMatch(/ECONNREFUSED|connect/i);
  });

  it("does not export ResponseError, which nothing throws", () => {
    expect("ResponseError" in client).toBe(false);
  });
});

describe("a configured Content-Type", () => {
  it("does not replace the boundary of a multipart body", async () => {
    const stub = await jsonStub({ id: "d1" });
    await new DeploymentApi(
      createConfiguration({
        baseUrl: stub.baseUrl,
        headers: { "Content-Type": "application/json", "X-Api-Key": "k" },
      }),
    ).createDeployment({ data: new File(["<definitions/>"], "a.bpmn") });
    expect(stub.requests[0]!.headers["content-type"]).toMatch(/^multipart\/form-data; boundary=/);
    expect(stub.requests[0]!.headers["x-api-key"]).toBe("k");
  });

  it("still applies to a JSON call", async () => {
    const stub = await jsonStub({ id: "i1" });
    await new ProcessDefinitionApi(
      createConfiguration({ baseUrl: stub.baseUrl, headers: { Accept: "application/json" } }),
    ).startProcessInstanceByKey({ key: "order", startProcessInstanceDto: {} });
    expect(stub.requests[0]!.headers["content-type"]).toBe("application/json");
  });
});

describe("path parameters", () => {
  interface Operation {
    api: string;
    name: string;
    template: string;
    pathParameters: string[];
    required: string[];
  }

  const APIS = new URL("../../src/generated/apis/", import.meta.url);

  function operations(): Operation[] {
    const found: Operation[] = [];
    for (const file of readdirSync(APIS).filter((name) => name.endsWith("Api.ts"))) {
      const source = readFileSync(new URL(file, APIS), "utf8");
      const methods = source.matchAll(
        /async (\w+)RequestOpts\((?:requestParameters[^)]*)?\)[^{]*\{([\s\S]*?)\n {4}\}\n/g,
      );
      for (const [, name, body] of methods) {
        const template = /let urlPath = `([^`]*)`;/.exec(body!)?.[1];
        if (template === undefined) throw new Error(`no path in ${file} ${name}`);
        const pathParameters = [
          ...body!.matchAll(/urlPath\.replace\('\{[^}]+\}', runtime\.pathParameter\('(\w+)'/g),
        ].map((m) => m[1]!);
        const required = [
          ...body!.matchAll(/runtime\.missing\(requestParameters\['(\w+)'\]\)/g),
        ].map((m) => m[1]!);
        found.push({
          api: file.replace(/\.ts$/, ""),
          name: name!,
          template,
          pathParameters,
          required: [...new Set(required)],
        });
      }
    }
    return found;
  }

  const all = operations();
  const withPath = all.filter((operation) => operation.pathParameters.length > 0);

  function parameters(
    operation: Operation,
    values: Record<string, string>,
  ): Record<string, unknown> {
    const given: Record<string, unknown> = {};
    for (const name of operation.required) {
      given[name] = /(Dto|Body|body)$/.test(name) ? {} : "x";
    }
    for (const name of operation.pathParameters) {
      given[name] = values[name] ?? "p";
    }
    return given;
  }

  async function opts(
    operation: Operation,
    given: Record<string, unknown>,
  ): Promise<client.RequestOpts> {
    const Class = (
      client as unknown as Record<
        string,
        new (c: Configuration) => Record<string, (p: unknown) => Promise<client.RequestOpts>>
      >
    )[operation.api]!;
    return new Class(createConfiguration())[`${operation.name}RequestOpts`]!(given);
  }

  it("covers every operation with a path parameter (292 path sites, in the generated code)", () => {
    const declared = readdirSync(APIS)
      .filter((name) => name.endsWith("Api.ts"))
      .map(
        (name) =>
          readFileSync(new URL(name, APIS), "utf8").match(/async \w+RequestOpts\(/g)?.length ?? 0,
      )
      .reduce((sum, count) => sum + count, 0);
    expect(all).toHaveLength(declared);
    expect(all.length).toBeGreaterThan(390);
    // the required parameters are found in the generated code (a changed pattern would make this table test empty)
    expect(all.filter((operation) => operation.required.length > 0).length).toBeGreaterThan(200);
    expect(withPath.length).toBeGreaterThan(200);
    expect(withPath.reduce((sum, operation) => sum + operation.pathParameters.length, 0)).toBe(292);
    // every `{name}` of every template is a path parameter that goes through the one function
    for (const operation of all) {
      const placeholders = [...operation.template.matchAll(/\{([^}]+)\}/g)];
      expect(placeholders, `${operation.api}.${operation.name}`).toHaveLength(
        operation.pathParameters.length,
      );
    }
  });

  it("refuses an empty value, '.' and '..' in every path parameter of every operation, before a request", async () => {
    let checked = 0;
    for (const operation of withPath) {
      for (const name of operation.pathParameters) {
        for (const value of ["", ".", ".."]) {
          const given = parameters(operation, { [name]: value });
          const error = await opts(operation, given).then(
            () => undefined,
            (thrown: unknown) => thrown,
          );
          expect(
            error,
            `${operation.api}.${operation.name}(${name}=${JSON.stringify(value)})`,
          ).toBeInstanceOf(value === "" ? RequiredError : RangeError); // an empty required value is a missing one
          expect((error as Error).message).toContain(value === "" ? `"${name}"` : `'${name}'`);
          checked += 1;
        }
      }
    }
    expect(checked).toBe(292 * 3);
  });

  it("keeps every other value in its one segment, percent-encoded, in every operation", async () => {
    const awkward = "a/b c%2E?#ü..";
    for (const operation of withPath) {
      for (const name of operation.pathParameters) {
        const given = parameters(operation, { [name]: awkward });
        const built = await opts(operation, given);
        let expected = operation.template;
        for (const other of operation.pathParameters) {
          const value = other === name ? awkward : "p";
          expected = expected.replace(new RegExp(`\\{[^}]*\\}`), encodeURIComponent(value));
        }
        expect(built.path, `${operation.api}.${operation.name}`).toBe(expected);
        expect(built.path.split("/")).toHaveLength(operation.template.split("/").length);
      }
    }
  });

  it("does not send DELETE .../variables/.. , which the URL parser turns into 'delete the instance'", async () => {
    const stub = await jsonStub({});
    const error = await rejection(() =>
      new ProcessInstanceApi(
        createConfiguration({ baseUrl: stub.baseUrl }),
      ).deleteProcessInstanceVariable({ id: "important", varName: ".." }),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(stub.requests).toHaveLength(0);
  });
});
