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
import { createServer } from "node:http";
import { createServer as createNetServer, type Socket } from "node:net";
import type { AddressInfo } from "node:net";
import { inspect } from "node:util";

import { describe, expect, it } from "vitest";

import {
  Configuration,
  DeploymentApi,
  FetchError,
  FilterApi,
  HistoricExternalTaskLogApi,
  AuthorizationApi,
  HistoricProcessInstanceApi,
  RequiredError,
  HistoricJobLogApi,
  JobApi,
  OperatonApiError,
  ProcessDefinitionApi,
  ProcessInstanceApi,
  TaskApi,
  VersionApi,
  createConfiguration,
  querystring,
} from "../../src/index.js";
import { appendFilePart } from "../../src/http.js";
import { jsonStub, startStub } from "./stub.js";

const PASSWORD = "pw-s3cr3t";
const TOKEN = "tok-s3cr3t";
const HEADER = "hdr-s3cr3t";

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
    throw new Error(`expected an OperatonApiError, got ${error.name}: ${error.message}`, {
      cause: error,
    });
  }
  return error;
}

describe("the text form of a configuration and of an API object", () => {
  const configurations = {
    basic: createConfiguration({
      baseUrl: "http://example.org/engine-rest",
      basic: { username: "demo", password: PASSWORD },
      headers: { "X-Api-Key": HEADER },
    }),
    bearer: createConfiguration({
      baseUrl: "http://example.org/engine-rest",
      bearerToken: TOKEN,
      headers: { "X-Api-Key": HEADER },
    }),
    byHand: new Configuration({
      basePath: "http://example.org/engine-rest",
      username: "demo",
      password: PASSWORD,
      headers: { "X-Api-Key": HEADER },
    }),
  };

  it.each(Object.entries(configurations))("shows no secret: %s", (_name, configuration) => {
    const forms = [
      inspect(configuration, { depth: 10, showHidden: true }),
      inspect(new TaskApi(configuration), { depth: 10, showHidden: true }),
      String(configuration),
      configuration.toString(),
      JSON.stringify(configuration),
      JSON.stringify(new TaskApi(configuration)),
      JSON.stringify(Object.assign({}, configuration)),
      JSON.stringify(Object.keys(configuration)),
      JSON.stringify(Object.entries(configuration)),
    ];
    for (const form of forms) {
      expect(form).not.toContain(PASSWORD);
      expect(form).not.toContain(TOKEN);
      expect(form).not.toContain(HEADER);
    }
    expect(forms[0]).toContain("http://example.org/engine-rest");
    expect(forms[0]).toContain("X-Api-Key"); // the header name, not its value
  });

  it("keeps working: the secrets are still sent", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    await new VersionApi(
      createConfiguration({
        baseUrl: stub.baseUrl,
        bearerToken: TOKEN,
        headers: { "X-Api-Key": HEADER },
      }),
    ).getRestAPIVersion();
    expect(stub.requests[0]!.headers.authorization).toBe(`Bearer ${TOKEN}`);
    expect(stub.requests[0]!.headers["x-api-key"]).toBe(HEADER);
  });
});

describe("a 2xx answer that does not fit the result type", () => {
  type Call = (configuration: Configuration) => Promise<unknown>;
  const shapes: Record<string, { call: Call; good: string; bad: string[] }> = {
    "a model": {
      call: (c) => new VersionApi(c).getRestAPIVersion(),
      good: '{"version":"2.2.3"}',
      bad: ["null", "[]", '["x"]', "[1]", '"text"', "7"],
    },
    "a list of models": {
      call: (c) => new TaskApi(c).getTasks(),
      good: "[]",
      bad: ["null", "{}", '{"id":"i"}', '"text"', '[{"created":"tomorrow"}]'],
    },
    "a list of strings": {
      call: (c) => new DeploymentApi(c).getRegisteredDeployments(),
      good: '["a","b"]',
      bad: ["null", "{}", '"a"'],
    },
    "a map": {
      call: (c) => new ProcessInstanceApi(c).getProcessInstanceVariables({ id: "i" }),
      good: '{"x":{"value":1,"type":"Integer"}}',
      bad: ["null", "[]", '"text"'],
    },
    "an untyped list": {
      call: (c) => new FilterApi(c).executeFilterList({ id: "f" }),
      good: "[]",
      bad: ["null", "{}"],
    },
    "an untyped object": {
      call: (c) => new FilterApi(c).executeFilterSingleResult({ id: "f" }),
      good: "{}",
      bad: ["null", "[]"],
    },
    "a string": {
      call: (c) => new JobApi(c).getStacktrace({ id: "j" }),
      good: '"trace"',
      bad: ["null", "{}", "[]"],
    },
  };

  const unreadable = ["", "<html>sign in</html>", '{"a":', "nonsense"];

  for (const [name, { call, good, bad }] of Object.entries(shapes)) {
    it(`is the API error for ${name}, never an empty result`, async () => {
      const okStub = await startStub(() => ({ body: good }));
      await expect(call(createConfiguration({ baseUrl: okStub.baseUrl }))).resolves.toBeDefined();
      for (const body of [...bad, ...unreadable]) {
        const stub = await startStub(() => ({ body }));
        const error = asApiError(
          await rejection(() => call(createConfiguration({ baseUrl: stub.baseUrl }))),
        );
        expect(error.status, `${name}: ${body}`).toBe(200);
        expect(error.url).toContain(stub.baseUrl);
        expect(error.body).toBe(body);
        expect(error.cause, `${name}: ${body}`).toBeInstanceOf(Error);
      }
    });
  }

  it("is the API error for bytes that are not UTF-8, and for a charset that is unknown", async () => {
    const invalid = await startStub(() => ({
      body: Uint8Array.from([0x7b, 0x22, 0x76, 0x22, 0x3a, 0x22, 0xff, 0x22, 0x7d]),
    }));
    const error = asApiError(
      await rejection(() =>
        new VersionApi(createConfiguration({ baseUrl: invalid.baseUrl })).getRestAPIVersion(),
      ),
    );
    expect(error.message).toContain("cannot be decoded as utf-8");

    const unknown = await startStub(() => ({
      headers: { "Content-Type": "application/json; charset=nonsense-9" },
      body: '{"version":"2.2.3"}',
    }));
    const other = asApiError(
      await rejection(() =>
        new VersionApi(createConfiguration({ baseUrl: unknown.baseUrl })).getRestAPIVersion(),
      ),
    );
    expect(other.message).toContain("cannot be decoded as nonsense-9");
  });

  it("decodes a declared charset", async () => {
    const stub = await startStub(() => ({
      headers: { "Content-Type": "application/json; charset=iso-8859-1" },
      body: Buffer.from('{"version":"Größe"}', "latin1"),
    }));
    const answer = await new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).getRestAPIVersion();
    expect(answer.version).toBe("Größe");
  });

  it("is the API error for an operation without a return value answered with an HTML page", async () => {
    const stub = await startStub(() => ({
      headers: { "Content-Type": "text/html;charset=UTF-8" },
      body: "<html>please sign in</html>",
    }));
    const error = asApiError(
      await rejection(() =>
        new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl })).deleteDeployment({
          id: "d",
        }),
      ),
    );
    expect(error.status).toBe(200);
    expect(error.body).toContain("please sign in");
    const quiet = await startStub(() => ({ status: 204, headers: {} }));
    await expect(
      new DeploymentApi(createConfiguration({ baseUrl: quiet.baseUrl })).deleteDeployment({
        id: "d",
      }),
    ).resolves.toBeUndefined();
  });
});

describe("the body of an error answer is never dropped", () => {
  const latin1 = (text: string): Buffer => Buffer.from(text, "latin1");

  it("decodes the declared charset, for an operation with a model result and one with a binary result", async () => {
    const stub = await startStub(() => ({
      status: 502,
      headers: { "Content-Type": "text/html; charset=iso-8859-1" },
      body: latin1("<h1>Fehler: Größe überschritten</h1>"),
    }));
    const configuration = createConfiguration({ baseUrl: stub.baseUrl });
    for (const call of [
      () => new VersionApi(configuration).getRestAPIVersion(),
      () =>
        new DeploymentApi(configuration).getDeploymentResourceData({ id: "d", resourceId: "r" }),
    ]) {
      const error = asApiError(await rejection(call));
      expect(error.status).toBe(502);
      expect(error.body).toBe("<h1>Fehler: Größe überschritten</h1>");
      expect(error.message).toContain("Größe");
    }
  });

  it("reads what has no charset as UTF-8 with replacement characters, and an unknown charset the same", async () => {
    for (const type of ["text/html", "text/html; charset=nonsense-9"]) {
      const stub = await startStub(() => ({
        status: 502,
        headers: { "Content-Type": type },
        body: latin1("Größe"),
      }));
      const error = asApiError(
        await rejection(() =>
          new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
        ),
      );
      expect(error.body).toBe("Gr\ufffd\ufffde");
    }
  });
});

describe("response headers are not in the text of an error", () => {
  it("keeps Set-Cookie and Location out of message, text, inspect and JSON, and readable on the object", async () => {
    for (const status of [302, 500]) {
      const stub = await startStub(() => ({
        status,
        headers: {
          "Content-Type": "application/json",
          "Set-Cookie": "JSESSIONID=cookie-s3cr3t",
          Location: "https://login.example.org/?token=loc-s3cr3t",
        },
        body: '{"type":"RestException","message":"boom"}',
      }));
      const error = asApiError(
        await rejection(() =>
          new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
        ),
      );
      const forms = [
        error.message,
        String(error),
        inspect(error, { depth: 10 }),
        JSON.stringify(error),
        JSON.stringify(Object.entries(error)),
      ];
      for (const form of forms) {
        expect(form).not.toContain("cookie-s3cr3t");
        expect(form).not.toContain("loc-s3cr3t");
      }
      expect(error.headers.get("set-cookie")).toBe("JSESSIONID=cookie-s3cr3t");
      expect(error.headers.get("location")).toContain("loc-s3cr3t");
    }
  });
});

describe("the token", () => {
  it("is refused when it is not printable ASCII, without repeating it", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    expect(() => createConfiguration({ bearerToken: "tök€n-s3cr3t" })).toThrow(/printable ASCII/);
    let configured = "";
    try {
      createConfiguration({ bearerToken: "tök€n-s3cr3t" });
    } catch (error) {
      configured = String(error);
    }
    expect(configured).not.toContain("s3cr3t");
    const error = await rejection(() =>
      new VersionApi(
        createConfiguration({ baseUrl: stub.baseUrl, bearerToken: () => "tök€n-s3cr3t" }),
      ).getRestAPIVersion(),
    );
    expect(error).toBeInstanceOf(TypeError);
    expect(error.message).not.toContain("s3cr3t");
    expect(stub.requests).toHaveLength(0);
  });

  it("is sent when it is printable ASCII, a token function is called for each call", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    let calls = 0;
    const api = new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl, bearerToken: () => `t${++calls}` }),
    );
    await api.getRestAPIVersion();
    await api.getRestAPIVersion();
    expect(stub.requests.map((r) => r.headers.authorization)).toEqual(["Bearer t1", "Bearer t2"]);
  });
});

describe("one deadline per call, with the signal of the caller", () => {
  it("does not add the time of the token function to the time of the answer", async () => {
    const stub = await startStub((_request, response) => {
      setTimeout(() => {
        response.writeHead(200, { "Content-Type": "application/json" });
        response.end('{"version":"2.2.3"}');
      }, 350);
      return undefined;
    });
    const started = Date.now();
    const error = await rejection(() =>
      new VersionApi(
        createConfiguration({
          baseUrl: stub.baseUrl,
          timeout: 400,
          bearerToken: () => new Promise<string>((resolve) => setTimeout(() => resolve("t"), 300)),
        }),
      ).getRestAPIVersion(),
    );
    expect(error).toBeInstanceOf(FetchError);
    expect(error.cause instanceof Error ? error.cause.name : undefined).toBe("TimeoutError");
    expect(Date.now() - started).toBeLessThan(600);
  });

  it("ends the wait for the token when the caller aborts", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    const controller = new AbortController();
    setTimeout(() => {
      controller.abort();
    }, 50);
    const started = Date.now();
    const error = await rejection(() =>
      new VersionApi(
        createConfiguration({
          baseUrl: stub.baseUrl,
          timeout: 5000,
          bearerToken: () => new Promise<string>(() => undefined),
        }),
      ).getRestAPIVersion({ signal: controller.signal }),
    );
    expect(error).toBeInstanceOf(FetchError);
    expect(error.cause instanceof Error ? error.cause.name : undefined).toBe("AbortError");
    expect(Date.now() - started).toBeLessThan(1000);
    expect(stub.requests).toHaveLength(0);
  });
});

describe("an object with its own toJSON that gives an ISO date-time", () => {
  async function started(value: unknown): Promise<unknown> {
    const stub = await jsonStub({ id: "i1" });
    await new ProcessDefinitionApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).startProcessInstanceByKey({
      key: "order",
      startProcessInstanceDto: { variables: { v: { value, type: "Date" } } },
    });
    return (JSON.parse(stub.requests[0]!.text) as { variables: { v: { value: unknown } } })
      .variables.v.value;
  }

  it("is written in the engine's form", async () => {
    const luxon = { toJSON: () => "2030-01-23T13:42:42.123+01:00" };
    const dayjs = { toJSON: () => "2030-01-23T11:42:42.123Z" };
    expect(await started(luxon)).toBe("2030-01-23T12:42:42.123+0000");
    expect(await started(dayjs)).toBe("2030-01-23T11:42:42.123+0000");
    expect(await started({ at: dayjs })).toEqual({ at: "2030-01-23T11:42:42.123+0000" });
  });

  it("leaves a plain string and an object that is no date alone", async () => {
    expect(await started("2030-01-23T11:42:42.123Z")).toBe("2030-01-23T11:42:42.123Z");
    expect(await started({ toJSON: () => "not a date" })).toBe("not a date");
    expect(await started({ toJSON: () => ({ a: 1 }) })).toEqual({ a: 1 });
  });
});

describe("the headers of a middleware", () => {
  it("are checked, and the value is not shown", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    const api = new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).withPreMiddleware(
      (context) =>
        Promise.resolve({
          url: context.url,
          init: { ...context.init, headers: { "X-Key": "SEC\nRET-s3cr3t" } },
        }),
    );
    const error = await rejection(() => api.getRestAPIVersion());
    expect(error).toBeInstanceOf(TypeError);
    expect(`${error.message} ${String(error.cause)}`).not.toContain("s3cr3t");
    expect(stub.requests).toHaveLength(0);
  });
});

describe("a connection error names its reason", () => {
  it("also for localhost, which the platform tries on IPv4 and IPv6", async () => {
    const server = createServer();
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const { port } = server.address() as AddressInfo;
    await new Promise((resolve) => server.close(resolve)); // nothing listens on the port now
    const error = await rejection(() =>
      new VersionApi(
        createConfiguration({ baseUrl: `http://localhost:${port}/engine-rest`, timeout: 3000 }),
      ).getRestAPIVersion(),
    );
    expect(error).toBeInstanceOf(FetchError);
    expect(error.message).toMatch(/ECONNREFUSED|refused|connect/i);
    expect(error.message).not.toMatch(/\(\)/);
  });
});

describe("headers and the base path", () => {
  it("do not send a configured header twice, whatever the letter case", async () => {
    const stub = await jsonStub({ id: "i1" });
    await new ProcessDefinitionApi(
      createConfiguration({
        baseUrl: stub.baseUrl,
        headers: { "content-type": "application/json", accept: "application/json" },
      }),
    ).startProcessInstanceByKey({ key: "order", startProcessInstanceDto: {} });
    expect(stub.requests[0]!.headers["content-type"]).toBe("application/json");
  });

  it("do not give //version for a base path with a trailing slash, also for a Configuration made by hand", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    await new VersionApi(new Configuration({ basePath: `${stub.baseUrl}/` })).getRestAPIVersion();
    await new VersionApi(new Configuration({ basePath: `${stub.baseUrl}///` })).getRestAPIVersion();
    expect(stub.requests.map((r) => r.url)).toEqual([
      "/engine-rest/version",
      "/engine-rest/version",
    ]);
  });
});

describe("the values of a list parameter", () => {
  it("go through the writer of a single value: a Date in the engine's form, NaN and Infinity refused", async () => {
    const instant = new Date(Date.UTC(2030, 0, 23, 11, 42, 42, 123));
    expect(querystring({ a: [instant, 1, "x y"] } as never)).toBe(
      "a=2030-01-23T11%3A42%3A42.123%2B0000&a=1&a=x%20y",
    );
    expect(() => querystring({ a: [1, Number.NaN] })).toThrow(RangeError);
    expect(() => querystring({ a: [Number.POSITIVE_INFINITY] })).toThrow(RangeError);
    expect(() => querystring({ a: [new Date("nonsense")] } as never)).toThrow(RangeError);
    expect(() => querystring({ a: new Set([Number.NaN]) })).toThrow(RangeError);
  });
});

describe("a token function and the signal of the call", () => {
  it("is not called for a call that is over already, and no rejection is left unhandled", async () => {
    const unhandled: unknown[] = [];
    const listener = (reason: unknown): void => {
      unhandled.push(reason);
    };
    process.on("unhandledRejection", listener);
    try {
      const stub = await jsonStub({ version: "2.2.3" });
      let calls = 0;
      const api = new VersionApi(
        createConfiguration({
          baseUrl: stub.baseUrl,
          bearerToken: () => {
            calls++;
            return Promise.reject(new Error("idp down"));
          },
        }),
      );
      const error = await rejection(() => api.getRestAPIVersion({ signal: AbortSignal.abort() }));
      expect(error).toBeInstanceOf(FetchError);
      expect(calls).toBe(0);
      expect(stub.requests).toHaveLength(0);
      await new Promise((resolve) => setTimeout(resolve, 50));
      expect(unhandled).toEqual([]);
    } finally {
      process.off("unhandledRejection", listener);
    }
  });

  it("that rejects after the deadline ended the call leaves no unhandled rejection either", async () => {
    const unhandled: unknown[] = [];
    const listener = (reason: unknown): void => {
      unhandled.push(reason);
    };
    process.on("unhandledRejection", listener);
    try {
      const stub = await jsonStub({ version: "2.2.3" });
      const error = await rejection(() =>
        new VersionApi(
          createConfiguration({
            baseUrl: stub.baseUrl,
            timeout: 50,
            bearerToken: () =>
              new Promise<string>((_resolve, reject) =>
                setTimeout(() => {
                  reject(new Error("idp down, late"));
                }, 150),
              ),
          }),
        ).getRestAPIVersion(),
      );
      expect(error).toBeInstanceOf(FetchError);
      await new Promise((resolve) => setTimeout(resolve, 250));
      expect(unhandled).toEqual([]);
    } finally {
      process.off("unhandledRejection", listener);
    }
  });

  it("ends with a FetchError caused by the reason of the caller, whatever it is", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    const controller = new AbortController();
    setTimeout(() => {
      controller.abort(new Error("user cancelled"));
    }, 30);
    const error = await rejection(() =>
      new VersionApi(
        createConfiguration({
          baseUrl: stub.baseUrl,
          bearerToken: () => new Promise<string>(() => undefined),
        }),
      ).getRestAPIVersion({ signal: controller.signal }),
    );
    expect(error).toBeInstanceOf(FetchError);
    expect(error.cause).toMatchObject({ message: "user cancelled" });
  });

  it("does not report a TimeoutError of the token function itself as the deadline of the call", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    const own = new DOMException("the identity provider timed out", "TimeoutError");
    const error = await rejection(() =>
      new VersionApi(
        createConfiguration({
          baseUrl: stub.baseUrl,
          timeout: 5000,
          bearerToken: () => Promise.reject(own),
        }),
      ).getRestAPIVersion(),
    );
    expect(error).toBe(own);
    expect(error).not.toBeInstanceOf(FetchError);
  });
});

describe("a pre middleware that returns an init of its own", () => {
  const replaceInit = (api: VersionApi): VersionApi =>
    api.withPreMiddleware(({ url }) => Promise.resolve({ url, init: { method: "GET" } }));

  it("keeps the deadline", async () => {
    const stub = await startStub(() => undefined); // never answers
    const started = Date.now();
    const error = await rejection(() =>
      replaceInit(
        new VersionApi(createConfiguration({ baseUrl: stub.baseUrl, timeout: 150 })),
      ).getRestAPIVersion(),
    );
    expect(error).toBeInstanceOf(FetchError);
    expect(error.cause instanceof Error ? error.cause.name : undefined).toBe("TimeoutError");
    expect(Date.now() - started).toBeLessThan(3000);
  });

  it("keeps the signal of the caller, combined with one the middleware set", async () => {
    const stub = await startStub(() => undefined);
    const own = new AbortController();
    const caller = new AbortController();
    setTimeout(() => {
      caller.abort();
    }, 50);
    const api = new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).withPreMiddleware(
      ({ url }) => Promise.resolve({ url, init: { method: "GET", signal: own.signal } }),
    );
    const error = await rejection(() => api.getRestAPIVersion({ signal: caller.signal }));
    expect(error).toBeInstanceOf(FetchError);
    expect(error.cause instanceof Error ? error.cause.name : undefined).toBe("AbortError");
  });

  it("keeps the manual redirect: a 302 is the API error, not a followed redirect", async () => {
    const stub = await startStub((request) =>
      request.url.endsWith("/version")
        ? { status: 302, headers: { Location: "/engine-rest/elsewhere" } }
        : { body: '{"version":"2.2.3"}' },
    );
    const error = asApiError(
      await rejection(() =>
        replaceInit(
          new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })),
        ).getRestAPIVersion(),
      ),
    );
    expect(error.status).toBe(302);
    expect(stub.requests.map((r) => r.url)).toEqual(["/engine-rest/version"]);
  });
});

describe("a toJSON that is no date the engine takes", () => {
  it.each([
    ["null (an invalid dayjs or moment object)", { toJSON: () => null }],
    ["no zone (a PlainDateTime)", { toJSON: () => "2030-01-23T13:42:42" }],
    ["a zone name", { toJSON: () => "2030-01-23T13:42:42+02:00[Europe/Berlin]" }],
    ["a six-digit year", { toJSON: () => "+002030-01-23T13:42:42.000Z" }],
    ["no seconds", { toJSON: () => "2030-01-23T13:42Z" }],
  ])(
    "is refused with a RangeError that names the key, and nothing is sent: %s",
    async (_name, value) => {
      const stub = await jsonStub({ id: "i1" });
      const error = await rejection(() =>
        new ProcessDefinitionApi(
          createConfiguration({ baseUrl: stub.baseUrl }),
        ).startProcessInstanceByKey({
          key: "order",
          startProcessInstanceDto: { variables: { v: { value, type: "Date" } } },
        }),
      );
      expect(error).toBeInstanceOf(RangeError);
      expect(error.message).toContain("'value'");
      expect(stub.requests).toHaveLength(0);
    },
  );
});

describe("the redacted form of a Configuration that holds another one", () => {
  it("shows the effective base path, timeout, header names and [redacted], no value", () => {
    const outer = new Configuration();
    outer.config = new Configuration({
      basePath: "http://example.org/engine-rest",
      timeout: 5,
      username: "demo",
      password: PASSWORD,
      headers: { "X-Api-Key": HEADER },
    });
    const text = String(outer);
    expect(text).toContain("http://example.org/engine-rest");
    expect(text).toContain('"timeout":5');
    expect(text).toContain("[redacted]");
    expect(text).toContain("X-Api-Key");
    expect(text).not.toContain(PASSWORD);
    expect(text).not.toContain(HEADER);
    expect(inspect(outer)).toBe(text);
  });
});

describe("elements of a list and of a map of models", () => {
  it("must be objects: [null], a string in a list of models, a number in a map are the API error", async () => {
    const cases: [string, (c: Configuration) => Promise<unknown>, string[]][] = [
      ["a list of models", (c) => new TaskApi(c).getTasks(), ["[null]", '["x"]', "[1]", "[[]]"]],
      [
        "a map of models",
        (c) => new ProcessInstanceApi(c).getProcessInstanceVariables({ id: "i" }),
        ['{"a":null}', '{"a":1}', '{"a":[]}'],
      ],
      [
        "a list of strings",
        (c) => new DeploymentApi(c).getRegisteredDeployments(),
        ["[1]", "[null]", "[{}]"],
      ],
      [
        "an untyped list of objects",
        (c) => new FilterApi(c).executeFilterList({ id: "f" }),
        ["[null]", "[1]"],
      ],
    ];
    for (const [name, call, bodies] of cases) {
      for (const body of bodies) {
        const stub = await startStub(() => ({ body }));
        const error = asApiError(
          await rejection(() => call(createConfiguration({ baseUrl: stub.baseUrl }))),
        );
        expect(error.status, `${name}: ${body}`).toBe(200);
        expect(error.body).toBe(body);
      }
    }
  });
});

describe("a fetch of the caller's own that follows redirects", () => {
  const following = {
    fetch: (url: string, init: RequestInit): Promise<Response> =>
      fetch(url, { ...init, redirect: "follow" }),
  };

  it.each([302, 307])("never turns a %i on a write into a success", async (status) => {
    const stub = await startStub((request) =>
      request.url.includes("/process-definition/")
        ? { status, headers: { Location: "/engine-rest/elsewhere" } }
        : { body: '{"id":"i1"}' },
    );
    const error = asApiError(
      await rejection(() =>
        new ProcessDefinitionApi(
          createConfiguration({ baseUrl: stub.baseUrl, ...following }),
        ).startProcessInstanceByKey({ key: "order", startProcessInstanceDto: {} }),
      ),
    );
    expect(error.message).toContain("followed redirect");
    expect(error.url).toContain("/elsewhere");
  });

  it("is fine for an answer from the URL that was asked", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    const answer = await new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl, ...following }),
    ).getRestAPIVersion();
    expect(answer.version).toBe("2.2.3");
  });
});

describe("an answer that is cut short", () => {
  const cut = (status: number, extra: Record<string, string>) =>
    startStub((_request, response) => {
      response.writeHead(status, {
        "Content-Length": "500",
        "Content-Type": "text/plain",
        ...extra,
      });
      response.write("part of the body");
      setTimeout(() => {
        response.destroy();
      }, 30);
      return undefined;
    });

  it.each([502, 500])(
    "keeps the status %i, the part that arrived and the read error as cause",
    async (status) => {
      const stub = await cut(status, {});
      const error = asApiError(
        await rejection(() =>
          new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
        ),
      );
      expect(error.status).toBe(status);
      expect(error.body).toBe("part of the body");
      expect(error.cause).toBeInstanceOf(Error);
      expect(error.message).toContain("cut short");
    },
  );

  it("keeps the status of a redirect", async () => {
    const stub = await cut(302, { Location: "https://login.example.org/" });
    const error = asApiError(
      await rejection(() =>
        new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
      ),
    );
    expect(error.status).toBe(302);
    expect(error.headers.get("location")).toBe("https://login.example.org/");
    expect(error.cause).toBeInstanceOf(Error);
  });

  it("is the API error for a 2xx answer too, with the 200", async () => {
    const stub = await cut(200, { "Content-Type": "application/json" });
    const error = asApiError(
      await rejection(() =>
        new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
      ),
    );
    expect(error.status).toBe(200);
    expect(error.cause).toBeInstanceOf(Error);
  });
});

describe("settings that stay mutable after construction", () => {
  it("are checked again at the call: user info, query and fragment in the base path, a bad timeout, a header", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    const options: { basePath: string; timeout?: number; headers?: Record<string, string> } = {
      basePath: stub.baseUrl,
    };
    const configuration = new Configuration(options);
    const api = new VersionApi(configuration);
    await expect(api.getRestAPIVersion()).resolves.toBeDefined();
    const changes: [string, () => void][] = [
      ["user info", () => (options.basePath = "http://user:s3cr3t@127.0.0.1:1/engine-rest")],
      ["a query", () => (options.basePath = "http://127.0.0.1:1/engine-rest?token=s3cr3t")],
      ["a fragment", () => (options.basePath = "http://127.0.0.1:1/engine-rest#s3cr3t")],
      ["a timeout", () => ((options.basePath = stub.baseUrl), (options.timeout = -1))],
      [
        "a header",
        () => ((options.timeout = undefined), (options.headers = { "X-Key": "a\nb-s3cr3t" })),
      ],
    ];
    for (const [name, change] of changes) {
      change();
      const error = await rejection(() => api.getRestAPIVersion());
      expect(error, name).toBeInstanceOf(Error);
      expect(error.message, name).not.toContain("s3cr3t");
    }
    expect(stub.requests).toHaveLength(1);
  });

  it("also through DefaultConfig-style replacement of the inner configuration", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    const outer = new Configuration({ basePath: stub.baseUrl });
    const inner = { basePath: stub.baseUrl };
    outer.config = new Configuration(inner);
    inner.basePath = "http://user:s3cr3t@127.0.0.1:1/engine-rest";
    const error = await rejection(() => new VersionApi(outer).getRestAPIVersion());
    expect(error.message).not.toContain("s3cr3t");
    expect(stub.requests).toHaveLength(0);
  });
});

describe("the three text operations that answer 204", () => {
  const calls: [string, (c: Configuration) => Promise<string | undefined>][] = [
    ["getStacktrace", (c) => new JobApi(c).getStacktrace({ id: "j" })],
    [
      "getStacktraceHistoricJobLog",
      (c) => new HistoricJobLogApi(c).getStacktraceHistoricJobLog({ id: "l" }),
    ],
    [
      "getErrorDetailsHistoricExternalTaskLog",
      (c) => new HistoricExternalTaskLogApi(c).getErrorDetailsHistoricExternalTaskLog({ id: "l" }),
    ],
  ];

  it.each(calls)(
    "%s: 204 is undefined, not an error and not an empty string",
    async (_name, call) => {
      const stub = await startStub(() => ({ status: 204, headers: {} }));
      expect(await call(createConfiguration({ baseUrl: stub.baseUrl }))).toBeUndefined();
    },
  );

  it.each(calls)("%s: 200 is still the text", async (_name, call) => {
    const stub = await startStub(() => ({
      headers: { "Content-Type": "text/plain" },
      body: "java.lang.Exception: boom",
    }));
    expect(await call(createConfiguration({ baseUrl: stub.baseUrl }))).toBe(
      "java.lang.Exception: boom",
    );
  });
});

describe("upload file names", () => {
  const parts = (name: string): unknown[] => {
    const seen: unknown[] = [];
    appendFilePart(
      { append: (...args: unknown[]) => seen.push(args) },
      "data",
      new File(["x"], name),
    );
    return seen;
  };

  it.each([
    [" lead.bpmn"],
    ["trail.bpmn "],
    [" "],
    ["=?UTF-8?Q?a=20b?=.bpmn"],
    ["=?UTF-8?B?YWJj?="],
  ])("refuses a name the engine would store as another one: %j", (name) => {
    expect(() => parts(name)).toThrow(RangeError);
    expect(() =>
      appendFilePart({ append: () => undefined }, "data", { name, content: "x" }),
    ).toThrow(RangeError);
  });

  it.each([
    "with space.bpmn",
    "äöü ß € ñ.bpmn",
    "it's.bpmn",
    "日本語.bpmn",
    "a;b,c.bpmn",
    "trailback\\",
    "a/b.bpmn",
    "%22.bpmn",
    "\u00a0nbsp.bpmn",
  ])("passes %s on unchanged", (name) => {
    expect(parts(name)).toHaveLength(1);
  });

  it.each([["a\nb"], ["a\rb"], ["a\u0000b"], ["a\tb"], ["a\u007fb"], ['a"b']])(
    "refuses a name that cannot arrive unchanged: %j",
    (name) => {
      expect(() => parts(name)).toThrow(RangeError);
      expect(() =>
        appendFilePart({ append: () => undefined }, "data", { name, content: "x" }),
      ).toThrow(RangeError);
    },
  );
});

describe("a 2xx answer whose body ends early, for every kind of result", () => {
  /** A raw TCP server: the head says 500 bytes, 16 arrive, then the connection closes (or stalls). */
  async function rawServer(
    head: string,
    behaviour: "close" | "stall",
  ): Promise<{ baseUrl: string; close: () => void }> {
    const sockets: Socket[] = [];
    const server = createNetServer((socket) => {
      sockets.push(socket);
      socket.on("error", () => undefined);
      socket.once("data", () => {
        socket.write(`${head}\r\n\r\npart of the body`);
        if (behaviour === "close") setTimeout(() => socket.destroy(), 20);
      });
    });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const { port } = server.address() as AddressInfo;
    return {
      baseUrl: `http://127.0.0.1:${port}/engine-rest`,
      close: () => {
        sockets.forEach((socket) => socket.destroy());
        server.close();
      },
    };
  }

  const kinds: [string, string, (c: Configuration) => Promise<unknown>][] = [
    [
      "binary",
      "Content-Type: application/octet-stream",
      (c) => new DeploymentApi(c).getDeploymentResourceData({ id: "d", resourceId: "r" }),
    ],
    ["text", "Content-Type: text/plain", (c) => new JobApi(c).getStacktrace({ id: "j" })],
    [
      "void",
      "Content-Type: application/json",
      (c) => new DeploymentApi(c).deleteDeployment({ id: "d" }),
    ],
    ["model", "Content-Type: application/json", (c) => new VersionApi(c).getRestAPIVersion()],
    ["list", "Content-Type: application/json", (c) => new TaskApi(c).getTasks()],
  ];

  it.each(kinds)(
    "%s: the API error with status 200, the part that arrived and the cause",
    async (_kind, type, call) => {
      const server = await rawServer(`HTTP/1.1 200 OK\r\n${type}\r\nContent-Length: 500`, "close");
      try {
        const error = asApiError(
          await rejection(() => call(createConfiguration({ baseUrl: server.baseUrl }))),
        );
        expect(error.status).toBe(200);
        expect(error.body).toBe("part of the body");
        expect(error.cause).toBeInstanceOf(Error);
        expect(error.message).toContain("cut short");
      } finally {
        server.close();
      }
    },
  );

  it.each(kinds)(
    "%s: a deadline during the reading is still the TimeoutError",
    async (_kind, type, call) => {
      const server = await rawServer(`HTTP/1.1 200 OK\r\n${type}\r\nContent-Length: 500`, "stall");
      try {
        const error = await rejection(() =>
          call(createConfiguration({ baseUrl: server.baseUrl, timeout: 300 })),
        );
        expect(error).not.toBeInstanceOf(OperatonApiError);
        expect(error.name).toBe("TimeoutError");
      } finally {
        server.close();
      }
    },
  );

  it("a signal of the caller with a reason of its own during the reading gives that reason", async () => {
    const server = await rawServer(
      "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: 500",
      "stall",
    );
    try {
      const controller = new AbortController();
      setTimeout(() => {
        controller.abort(new Error("user cancelled"));
      }, 100);
      const error = await rejection(() =>
        new DeploymentApi(
          createConfiguration({ baseUrl: server.baseUrl }),
        ).getDeploymentResourceData({ id: "d", resourceId: "r" }, { signal: controller.signal }),
      );
      expect(error.message).toBe("user cancelled");
    } finally {
      server.close();
    }
  });

  it("keeps the type of a Blob, and an empty file stays an empty Blob", async () => {
    const filled = await startStub(() => ({
      headers: {
        "Content-Type": "image/png",
        "Content-Disposition": 'attachment; filename="a.png"',
      },
      body: Uint8Array.from([1, 2, 3]),
    }));
    const file = await new DeploymentApi(
      createConfiguration({ baseUrl: filled.baseUrl }),
    ).getDeploymentResourceData({ id: "d", resourceId: "r" });
    expect(file.type).toBe("image/png");
    expect(file.name).toBe("a.png");
    expect([...new Uint8Array(await file.arrayBuffer())]).toEqual([1, 2, 3]);
    const empty = await startStub(() => ({ headers: { "Content-Type": "image/png" }, body: "" }));
    const nothing = await new DeploymentApi(
      createConfiguration({ baseUrl: empty.baseUrl }),
    ).getDeploymentResourceData({ id: "d", resourceId: "r" });
    expect(nothing.size).toBe(0);
    expect(nothing.type).toBe("image/png");
  });
});

describe("every public setting has an effect on a real request, also when it is changed later", () => {
  type Params = ConstructorParameters<typeof Configuration>[0];
  it("basePath, headers, username/password, accessToken, queryParamsStringify, credentials, fetchApi, middleware, timeout", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    const other = await jsonStub({ version: "2.2.3" });
    const seen: RequestInit[] = [];
    const params: NonNullable<Params> = {
      basePath: other.baseUrl, // changed to the stub below
      fetchApi: (url, init) => {
        seen.push(init);
        return fetch(url, init);
      },
    };
    const configuration = new Configuration(params);
    const api = new VersionApi(configuration);

    // basePath, later
    params.basePath = stub.baseUrl;
    await api.getRestAPIVersion();
    expect(stub.requests).toHaveLength(1);
    expect(other.requests).toHaveLength(0);

    // headers, later
    params.headers = { "X-Later": "1" };
    await api.getRestAPIVersion();
    expect(stub.requests[1]!.headers["x-later"]).toBe("1");

    // basic credentials, later
    params.username = "demo";
    params.password = "pw";
    await api.getRestAPIVersion();
    expect(stub.requests[2]!.headers.authorization).toBe(
      `Basic ${Buffer.from("demo:pw").toString("base64")}`,
    );

    // a token instead, later
    delete params.username;
    delete params.password;
    params.accessToken = "tok";
    await api.getRestAPIVersion();
    expect(stub.requests[3]!.headers.authorization).toBe("Bearer tok");

    // credentials reach the fetch
    params.credentials = "include";
    await api.getRestAPIVersion();
    expect(seen.at(-1)?.credentials).toBe("include");

    // the fetch of our own was used all along
    expect(seen).toHaveLength(5);
  });

  it("queryParamsStringify decides the query string, also when set later", async () => {
    const stub = await jsonStub([]);
    const params: NonNullable<Params> = { basePath: stub.baseUrl };
    const api = new TaskApi(new Configuration(params));
    await api.getTasks({ maxResults: 1 });
    expect(stub.requests[0]!.url).toBe("/engine-rest/task?maxResults=1");
    params.queryParamsStringify = () => "custom=1";
    await api.getTasks({ maxResults: 1 });
    expect(stub.requests[1]!.url).toBe("/engine-rest/task?custom=1");
  });

  it("middleware is applied (the array is read when the API object is built, and a push to it later counts)", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    const middleware: NonNullable<Params>["middleware"] = [];
    const api = new VersionApi(new Configuration({ basePath: stub.baseUrl, middleware }));
    middleware.push({
      pre: (context) =>
        Promise.resolve({
          url: context.url,
          init: {
            ...context.init,
            headers: { ...(context.init.headers as Record<string, string>), "X-Mw": "1" },
          },
        }),
    });
    await api.getRestAPIVersion();
    expect(stub.requests[0]!.headers["x-mw"]).toBe("1");
  });

  it("timeout ends a stalled call, also when it is set later; 0 turns the deadline off", async () => {
    const stub = await startStub((_request, response) => {
      setTimeout(() => {
        response.writeHead(200, { "Content-Type": "application/json" });
        response.end('{"version":"2.2.3"}');
      }, 250);
      return undefined;
    });
    const params: NonNullable<Params> = { basePath: stub.baseUrl, timeout: 5000 };
    const api = new VersionApi(new Configuration(params));
    await expect(api.getRestAPIVersion()).resolves.toBeDefined();
    params.timeout = 50;
    expect((await rejection(() => api.getRestAPIVersion())).cause).toMatchObject({
      name: "TimeoutError",
    });
    params.timeout = 0;
    await expect(api.getRestAPIVersion()).resolves.toBeDefined();
  });

  it("the options of createConfiguration take effect: baseUrl, basic, headers, fetch, timeout", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    let fetched = 0;
    await new VersionApi(
      createConfiguration({
        baseUrl: stub.baseUrl,
        basic: { username: "demo", password: "pw" },
        headers: { "X-Opt": "1" },
        fetch: (url, init) => {
          fetched++;
          return fetch(url, init);
        },
        timeout: 1000,
      }),
    ).getRestAPIVersion();
    expect(fetched).toBe(1);
    expect(stub.requests[0]!.headers["x-opt"]).toBe("1");
    expect(stub.requests[0]!.headers.authorization).toMatch(/^Basic /);
  });
});

describe("a middleware of the caller and the authentication", () => {
  it.each([
    ["basic", { basic: { username: "demo", password: "pw" } }, /^Basic /],
    ["bearer", { bearerToken: "tok" }, /^Bearer tok$/],
  ])(
    "%s: an init of its own without headers, or with others, keeps the Authorization header",
    async (_name, auth, expected) => {
      const stub = await jsonStub({ version: "2.2.3" });
      const api = new VersionApi(createConfiguration({ baseUrl: stub.baseUrl, ...auth }));
      await api
        .withPreMiddleware(({ url }) => Promise.resolve({ url, init: { method: "GET" } }))
        .getRestAPIVersion();
      await api
        .withPreMiddleware(({ url }) =>
          Promise.resolve({ url, init: { method: "GET", headers: { "X-Mw": "1" } } }),
        )
        .getRestAPIVersion();
      expect(stub.requests[0]!.headers.authorization).toMatch(expected);
      expect(stub.requests[1]!.headers.authorization).toMatch(expected);
      expect(stub.requests[1]!.headers["x-mw"]).toBe("1");
    },
  );

  it("a header the middleware sets itself wins, an Authorization too", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    await new VersionApi(createConfiguration({ baseUrl: stub.baseUrl, bearerToken: "tok" }))
      .withPreMiddleware(({ url }) =>
        Promise.resolve({
          url,
          init: { method: "GET", headers: { authorization: "Bearer other" } },
        }),
      )
      .getRestAPIVersion();
    expect(stub.requests[0]!.headers.authorization).toBe("Bearer other");
  });

  it("the Content-Type of a body survives a middleware that returns headers of its own", async () => {
    const stub = await jsonStub({ id: "i1" });
    await new ProcessDefinitionApi(createConfiguration({ baseUrl: stub.baseUrl }))
      .withPreMiddleware(({ url, init }) =>
        Promise.resolve({ url, init: { ...init, headers: { "X-Mw": "1" } } }),
      )
      .startProcessInstanceByKey({ key: "order", startProcessInstanceDto: {} });
    expect(stub.requests[0]!.headers["content-type"]).toContain("application/json");
  });
});

describe("an answer with an unusable charset", () => {
  it.each(["hex", "utf-7", "nonsense-9", "x-user-defined-9"])(
    "an error answer keeps its status: %s",
    async (charset) => {
      const stub = await startStub(() => ({
        status: 502,
        headers: { "Content-Type": `text/html; charset=${charset}` },
        body: "bad gateway",
      }));
      const error = asApiError(
        await rejection(() =>
          new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
        ),
      );
      expect(error.status).toBe(502);
      expect(error.body).toContain("bad gateway");
    },
  );
});

describe("a required parameter that is left out", () => {
  it.each([
    ["undefined", undefined],
    ["null", null],
    ["an empty string", ""],
  ])("is an error before anything is sent: %s", async (_name, value) => {
    const stub = await jsonStub([]);
    const api = new HistoricProcessInstanceApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      api.getHistoricProcessInstanceDurationReport({
        reportType: value as unknown as string,
        periodUnit: "month",
      }),
    );
    expect(error).toBeInstanceOf(RequiredError);
    expect(error.message).toContain("reportType");
    expect(stub.requests).toHaveLength(0);
  });

  it("is no error for a required value such as 0, which is a value", async () => {
    const stub = await jsonStub({ result: "GRANTED" });
    await new AuthorizationApi(createConfiguration({ baseUrl: stub.baseUrl })).isUserAuthorized({
      permissionName: "READ",
      resourceName: "a",
      resourceType: 0,
    });
    expect(stub.requests).toHaveLength(1);
    expect(stub.requests[0]!.url).toContain("resourceType=0");
  });
});

describe("basic credentials with an empty password", () => {
  it("are valid: a user name and an empty password are sent", async () => {
    const stub = await jsonStub({ version: "2.2.3" });
    await new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl, basic: { username: "u", password: "" } }),
    ).getRestAPIVersion();
    expect(stub.requests[0]!.headers.authorization).toBe(
      `Basic ${Buffer.from("u:").toString("base64")}`,
    );
  });

  it.each([
    ["no password", { username: "u" }],
    ["a null password", { username: "u", password: null }],
    ["an empty user name", { username: "", password: "p" }],
    ["no user name", { password: "p" }],
  ])("a missing or empty part is refused: %s", (_name, basic) => {
    expect(() => createConfiguration({ basic: basic as never })).toThrow(Error);
    expect(() => new Configuration(basic as never)).toThrow(Error);
  });

  it("an empty token is refused", () => {
    expect(() => createConfiguration({ bearerToken: "" })).toThrow(TypeError);
  });
});

describe("every header setting is checked, the user agent too", () => {
  /** A raw TCP server that records the head of what it receives. */
  async function headServer(): Promise<{ baseUrl: string; heads: string[]; close: () => void }> {
    const heads: string[] = [];
    const sockets: Socket[] = [];
    const server = createNetServer((socket) => {
      sockets.push(socket);
      socket.on("error", () => undefined);
      let buffer = "";
      socket.on("data", (chunk) => {
        buffer += chunk.toString("latin1");
        if (buffer.includes("\r\n\r\n")) {
          heads.push(buffer);
          buffer = "";
          socket.write(
            'HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 20\r\n\r\n{"version":"2.2.3"}  ',
          );
        }
      });
    });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const { port } = server.address() as AddressInfo;
    return {
      baseUrl: `http://127.0.0.1:${port}/engine-rest`,
      heads,
      close: () => {
        sockets.forEach((socket) => socket.destroy());
        server.close();
      },
    };
  }

  it("sends a user agent and another header as configured", async () => {
    const server = await headServer();
    try {
      await new VersionApi(
        createConfiguration({
          baseUrl: server.baseUrl,
          headers: { "User-Agent": "my-app/1.0", "X-Trace": "abc" },
        }),
      ).getRestAPIVersion();
      expect(server.heads[0]).toMatch(/\r\nUser-Agent: my-app\/1\.0\r\n/i);
      expect(server.heads[0]).toContain("X-Trace: abc");
    } finally {
      server.close();
    }
  });

  it.each([
    ["a name that is no token", { "Bad Name": "x" }, "Bad Name"],
    ["an empty name", { "": "x" }, "header name"],
    ["a line break in a value", { "User-Agent": "app\r\nX-Evil: 1" }, "User-Agent"],
    ["a NUL in a value", { "X-Key": "a\u0000b" }, "X-Key"],
    ["a header the platform ignores: Host", { Host: "other.example" }, "Host"],
    ["a header the platform fails on: Content-Length", { "Content-Length": "5" }, "Content-Length"],
    ["Transfer-Encoding", { "Transfer-Encoding": "chunked" }, "Transfer-Encoding"],
  ])("is refused by name before anything is sent: %s", async (_name, headers, named) => {
    const server = await headServer();
    try {
      expect(() => createConfiguration({ baseUrl: server.baseUrl, headers })).toThrow(named);
      expect(() => new Configuration({ basePath: server.baseUrl, headers })).toThrow(named);
      const params: { basePath: string; headers?: Record<string, string> } = {
        basePath: server.baseUrl,
      };
      const api = new VersionApi(new Configuration(params));
      params.headers = headers;
      const error = await rejection(() => api.getRestAPIVersion());
      expect(error.message).toContain(named);
      expect(error.message).not.toContain("X-Evil");
      const viaMiddleware = await rejection(() =>
        new VersionApi(createConfiguration({ baseUrl: server.baseUrl }))
          .withPreMiddleware(({ url, init }) =>
            Promise.resolve({ url, init: { ...init, headers } }),
          )
          .getRestAPIVersion(),
      );
      expect(viaMiddleware.message).toContain(named);
      expect(server.heads).toHaveLength(0);
    } finally {
      server.close();
    }
  });
});

describe("an engine message that looks like a date", () => {
  it("stays text in the error", async () => {
    const message = "2030-01-23T13:42:42.000+0200";
    const stub = await startStub(() => ({
      status: 400,
      body: JSON.stringify({ type: "InvalidRequestException", message }),
    }));
    const error = asApiError(
      await rejection(() =>
        new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion(),
      ),
    );
    expect(error.engineMessage).toBe(message);
    expect(typeof (error.json as { message: unknown }).message).toBe("string");
    expect(error.message).toContain(message);
  });
});

describe("encoded words in a file name, as measured on the engine", () => {
  const parts = (name: string): number => {
    let appended = 0;
    appendFilePart({ append: () => appended++ }, "data", new File(["x"], name));
    return appended;
  };

  it.each([
    ["=?UTF-8?Q?a?b=20c?=.bpmn"], // the decoder reads up to ?=, the text holds a ?
    ["=?UTF-8?Q?a=20b?=.bpmn"],
    ["=?UTF-8?B?YWJj?="],
    ["a =?UTF-8?Q?b=20c?=.bpmn"], // after white space
    ["=?UTF-8?Q?a?= =?UTF-8?Q?b?="],
    ["=?UTF-8?Q??=x"],
    ["=?UTF-8?Q?a\u00a0b?=.bpmn"], // the engine's white space is ASCII: a no-break space is text
    ["=?UTF-8?Q?a\u3000b?=.bpmn"],
    ["=?ISO-8859-1?Q?a=E4?=.bpmn"],
    ["=?utf-8?q?a_b?=.bpmn"],
    // charsets that Java knows and TextDecoder does not: the engine decodes them
    ["=?UTF-32?Q?=00=00=00a?=.bpmn"],
    ["=?IBM037?Q?=C1=C2?=.bpmn"],
    ["=?x-MacRoman?Q?ab?=.bpmn"],
    ["=?ISO8859_1?Q?a=20b?=.bpmn"],
    // left alone by the engine, refused because the client cannot know its charsets
    ["=?nope?Q?a=20b?=.bpmn"],
    ["=?UTF-8*en?Q?a=20b?=.bpmn"],
    ["=?UTF-8?B?a?=.bpmn"],
  ])("is refused: %j", (name) => {
    expect(() => parts(name)).toThrow(RangeError);
  });

  it.each([
    ["a=?UTF-8?Q?b?=.bpmn"], // not at the start or after white space
    ["(=?UTF-8?Q?a=20b?=).bpmn"],
    ["=?UTF-8?Q?a b?=.bpmn"], // a space inside
    ["=?UTF-8?X?a=20b?=.bpmn"],
    ["=??Q?a?=x"],
    ["what?.bpmn"],
    ["\u00a0lead.bpmn"], // kept by the engine, not cut off like a space
    ["trail\u00a0"],
    ["\u3000lead.bpmn"],
    ["trail\u3000"],
    ["\u00a0=?UTF-8?Q?a=20b?=.bpmn"], // U+00A0 is not white space: not at the start of a word
  ])("is passed on unchanged: %j", (name) => {
    expect(parts(name)).toBe(1);
  });

  it.each([["\ud800.bpmn"], ["a\udc00b.bpmn"], ["x\ud83d"]])(
    "a lone surrogate in { name, content } is refused: %j",
    (name) => {
      expect(() =>
        appendFilePart({ append: () => undefined }, "data", { name, content: "x" }),
      ).toThrow(RangeError);
    },
  );

  it("a well-formed surrogate pair is passed on", () => {
    expect(parts("😀.bpmn")).toBe(1);
  });
});

describe("headers: what the platform controls, and what it does not", () => {
  async function headServer(): Promise<{ baseUrl: string; heads: string[]; close: () => void }> {
    const heads: string[] = [];
    const sockets: Socket[] = [];
    const server = createNetServer((socket) => {
      sockets.push(socket);
      socket.on("error", () => undefined);
      let buffer = "";
      socket.on("data", (chunk) => {
        buffer += chunk.toString("latin1");
        if (buffer.includes("\r\n\r\n")) {
          heads.push(buffer);
          buffer = "";
          socket.write(
            'HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 19\r\n\r\n{"version":"2.2.3"}',
          );
        }
      });
    });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    const { port } = server.address() as AddressInfo;
    return {
      baseUrl: `http://127.0.0.1:${port}/engine-rest`,
      heads,
      close: () => {
        sockets.forEach((socket) => socket.destroy());
        server.close();
      },
    };
  }

  it("Connection: close arrives on the wire", async () => {
    const server = await headServer();
    try {
      await new VersionApi(
        createConfiguration({ baseUrl: server.baseUrl, headers: { Connection: "close" } }),
      ).getRestAPIVersion();
      expect(server.heads[0]).toMatch(/\r\nconnection: close\r\n/i);
    } finally {
      server.close();
    }
  });

  it("the headers of the platform are not refused for a fetch of the caller's own, a bad name or value still is", async () => {
    const seen: unknown[] = [];
    const own = (_url: string, init: RequestInit): Promise<Response> => {
      seen.push(init.headers);
      return Promise.resolve(
        new Response('{"version":"2.2.3"}', { headers: { "content-type": "application/json" } }),
      );
    };
    const configuration = createConfiguration({
      baseUrl: "http://127.0.0.1:1/engine-rest",
      headers: { Host: "engine.example.org" },
      fetch: own,
    });
    await new VersionApi(configuration).getRestAPIVersion();
    expect(JSON.stringify(seen[0])).toContain("engine.example.org");
    expect(() => createConfiguration({ fetch: own, headers: { "Bad Name": "x" } })).toThrow(
      "Bad Name",
    );
    expect(() => createConfiguration({ fetch: own, headers: { "X-K": "a\nb" } })).toThrow("X-K");
    // and without an own fetch the same Host is refused
    expect(() => createConfiguration({ headers: { Host: "engine.example.org" } })).toThrow("Host");
  });

  it("the values of a repeated header name are joined, as new Headers() does", async () => {
    const server = await headServer();
    try {
      const api = new VersionApi(createConfiguration({ baseUrl: server.baseUrl }));
      await api.getRestAPIVersion({
        headers: [
          ["X-N", "a"],
          ["x-n", "b"],
        ],
      });
      await api.getRestAPIVersion({
        headers: new Headers([
          ["X-N", "a"],
          ["X-N", "b"],
        ]),
      });
      for (const head of server.heads) expect(head).toMatch(/\r\nx-n: a, b\r\n/i);
      expect(server.heads).toHaveLength(2);
    } finally {
      server.close();
    }
  });

  it("an object that is no headers value, such as a Map, is refused, nothing is sent", async () => {
    const server = await headServer();
    try {
      const error = await rejection(() =>
        new VersionApi(createConfiguration({ baseUrl: server.baseUrl })).getRestAPIVersion({
          headers: new Map([["X-N", "a"]]) as unknown as HeadersInit,
        }),
      );
      expect(error).toBeInstanceOf(TypeError);
      expect(server.heads).toHaveLength(0);
    } finally {
      server.close();
    }
  });
});
