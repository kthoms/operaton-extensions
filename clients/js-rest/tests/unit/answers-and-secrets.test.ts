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
import type { AddressInfo } from "node:net";
import { inspect } from "node:util";

import { describe, expect, it } from "vitest";

import {
  Configuration,
  DeploymentApi,
  FetchError,
  FilterApi,
  JobApi,
  OperatonApiError,
  ProcessDefinitionApi,
  ProcessInstanceApi,
  TaskApi,
  VersionApi,
  createConfiguration,
  querystring,
} from "../../src/index.js";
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
      bad: ["null", "[]", '"text"', "7"],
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
