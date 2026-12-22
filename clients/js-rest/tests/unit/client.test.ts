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
  Configuration,
  DEFAULT_BASE_URL,
  DEFAULT_TIMEOUT_MS,
  FetchError,
  HistoricProcessInstanceApi,
  OperatonApiError,
  VersionApi,
  createConfiguration,
} from "../../src/index.js";
import { jsonStub, startStub } from "./stub.js";

const version = { version: "2.2.3" };

describe("authentication", () => {
  it("sends no Authorization header without credentials", async () => {
    const stub = await jsonStub(version);
    await new VersionApi(createConfiguration({ baseUrl: stub.baseUrl })).getRestAPIVersion();
    expect(stub.requests[0]!.headers.authorization).toBeUndefined();
  });

  it("sends basic authentication", async () => {
    const stub = await jsonStub(version);
    const config = createConfiguration({
      baseUrl: stub.baseUrl,
      basic: { username: "demo", password: "demo" },
    });
    await new VersionApi(config).getRestAPIVersion();
    expect(stub.requests[0]!.headers.authorization).toBe(`Basic ${btoa("demo:demo")}`);
  });

  it("encodes basic credentials as UTF-8", async () => {
    const stub = await jsonStub(version);
    const config = createConfiguration({
      baseUrl: stub.baseUrl,
      basic: { username: "jörg", password: "pässwörd:€" },
    });
    await new VersionApi(config).getRestAPIVersion();
    const decoded = Buffer.from(
      stub.requests[0]!.headers.authorization!.slice("Basic ".length),
      "base64",
    ).toString("utf8");
    expect(decoded).toBe("jörg:pässwörd:€");
  });

  it("sends a bearer token", async () => {
    const stub = await jsonStub(version);
    await new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl, bearerToken: "t0ken" }),
    ).getRestAPIVersion();
    expect(stub.requests[0]!.headers.authorization).toBe("Bearer t0ken");
  });

  it("asks a bearer token function for the token of each call", async () => {
    const stub = await jsonStub(version);
    let calls = 0;
    const api = new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl, bearerToken: async () => `token-${++calls}` }),
    );
    await api.getRestAPIVersion();
    await api.getRestAPIVersion();
    expect(stub.requests.map((r) => r.headers.authorization)).toEqual([
      "Bearer token-1",
      "Bearer token-2",
    ]);
  });

  it("keeps the authentication when a call overrides the headers", async () => {
    const stub = await jsonStub(version);
    const api = new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl, bearerToken: "t0ken" }),
    );
    await api.getRestAPIVersion({ headers: { Accept: "application/json" } });
    expect(stub.requests[0]!.headers.authorization).toBe("Bearer t0ken");
    expect(stub.requests[0]!.headers.accept).toBe("application/json");
  });

  it("lets an Authorization header of the caller win", async () => {
    const stub = await jsonStub(version);
    const api = new VersionApi(
      createConfiguration({
        baseUrl: stub.baseUrl,
        bearerToken: "t0ken",
        headers: { authorization: "Custom x" },
      }),
    );
    await api.getRestAPIVersion();
    expect(stub.requests[0]!.headers.authorization).toBe("Custom x");
  });

  it("sends the configured headers", async () => {
    const stub = await jsonStub(version);
    await new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl, headers: { "X-Trace": "abc" } }),
    ).getRestAPIVersion();
    expect(stub.requests[0]!.headers["x-trace"]).toBe("abc");
  });

  it("refuses both kinds of authentication, an empty token, and half a basic login", async () => {
    expect(() =>
      createConfiguration({ basic: { username: "a", password: "b" }, bearerToken: "t" }),
    ).toThrow(/not both/);
    expect(() => createConfiguration({ bearerToken: "" })).toThrow(/non-empty string/);
    const stub = await jsonStub(version);
    expect(() => new Configuration({ basePath: stub.baseUrl, username: "demo" })).toThrow(
      /both username and password/,
    );
    await expect(
      new VersionApi(
        createConfiguration({ baseUrl: stub.baseUrl, bearerToken: () => "" }),
      ).getRestAPIVersion(),
    ).rejects.toThrow(/non-empty string/);
    expect(stub.requests).toHaveLength(0);
  });
});

describe("configuration", () => {
  it("defaults to the REST API of a local Operaton", () => {
    expect(createConfiguration().basePath).toBe(DEFAULT_BASE_URL);
    expect(DEFAULT_BASE_URL).toBe("http://localhost:8080/engine-rest");
  });

  it("drops trailing slashes of the base URL", () => {
    expect(createConfiguration({ baseUrl: "http://example.org/engine-rest//" }).basePath).toBe(
      "http://example.org/engine-rest",
    );
  });

  it("refuses a base URL that is no http(s) URL", () => {
    expect(() => createConfiguration({ baseUrl: "localhost:8080" })).toThrow(
      /http\(s\) URL|not a URL/,
    );
    expect(() => createConfiguration({ baseUrl: "not a url" })).toThrow(/is not a URL/);
    expect(() => createConfiguration({ baseUrl: "http://[bad" })).toThrow(/is not a URL/);
    expect(() => createConfiguration({ baseUrl: "ftp://example.org" })).toThrow(/http\(s\)/);
  });

  it("has a default timeout of 30 seconds, also for a Configuration made by hand", () => {
    expect(DEFAULT_TIMEOUT_MS).toBe(30_000);
    expect(createConfiguration().timeout).toBe(30_000);
    expect(new Configuration().timeout).toBe(30_000);
    expect(createConfiguration({ timeout: 5 }).timeout).toBe(5);
    expect(createConfiguration({ timeout: 0 }).timeout).toBe(0);
  });

  it("refuses a timeout that is no number of milliseconds", async () => {
    expect(() => createConfiguration({ timeout: -1 })).toThrow(RangeError);
    expect(() => createConfiguration({ timeout: Number.NaN })).toThrow(RangeError);
    expect(() => new Configuration({ timeout: -5 })).toThrow(RangeError);
  });

  it("uses the fetch it is given", async () => {
    const seen: string[] = [];
    const fetch = (url: string | URL | Request): Promise<Response> => {
      seen.push(typeof url === "string" ? url : url instanceof URL ? url.href : url.url);
      return Promise.resolve(Response.json(version));
    };
    const api = new VersionApi(
      createConfiguration({ baseUrl: "http://engine.invalid/engine-rest", fetch }),
    );
    expect(await api.getRestAPIVersion()).toEqual(version);
    expect(seen).toEqual(["http://engine.invalid/engine-rest/version"]);
  });
});

describe("errors", () => {
  it("raises OperatonApiError with status, body, type and message of the engine's error", async () => {
    const engineError = {
      type: "RestException",
      message: "No matching process definition with id x",
    };
    const stub = await jsonStub(engineError, 404);
    const error = await new VersionApi(createConfiguration({ baseUrl: stub.baseUrl }))
      .getRestAPIVersion()
      .catch((e: unknown) => e);
    expect(error).toBeInstanceOf(OperatonApiError);
    const apiError = error as OperatonApiError;
    expect(apiError.status).toBe(404);
    expect(apiError.type).toBe("RestException");
    expect(apiError.engineMessage).toBe(engineError.message);
    expect(apiError.body).toBe(JSON.stringify(engineError));
    expect(apiError.json).toEqual(engineError);
    expect(apiError.message).toContain("404");
    expect(apiError.message).toContain(engineError.message);
    expect(apiError.url).toBe(`${stub.baseUrl}/version`);
    expect(apiError.name).toBe("OperatonApiError");
  });

  it("keeps the extra fields of an extended error (parse errors of a deployment)", async () => {
    const body = {
      type: "ParseException",
      message: "boom",
      details: { "p.bpmn": { errors: [{ line: 3 }] } },
    };
    const stub = await jsonStub(body, 400);
    const error = (await new VersionApi(createConfiguration({ baseUrl: stub.baseUrl }))
      .getRestAPIVersion()
      .catch((e: unknown) => e)) as OperatonApiError;
    expect(error.status).toBe(400);
    expect(error.type).toBe("ParseException");
    expect(error.json).toEqual(body);
  });

  it("raises it without a body, with an empty type and message", async () => {
    const stub = await startStub(() => ({ status: 500, headers: {} }));
    const error = (await new VersionApi(createConfiguration({ baseUrl: stub.baseUrl }))
      .getRestAPIVersion()
      .catch((e: unknown) => e)) as OperatonApiError;
    expect(error).toBeInstanceOf(OperatonApiError);
    expect(error.status).toBe(500);
    expect(error.body).toBe("");
    expect(error.type).toBeUndefined();
    expect(error.engineMessage).toBeUndefined();
    expect(error.json).toBeUndefined();
  });

  it("keeps a body that is not JSON, such as the page of a proxy", async () => {
    const stub = await startStub(() => ({
      status: 502,
      headers: { "Content-Type": "text/html" },
      body: "<h1>Bad Gateway</h1>",
    }));
    const error = (await new VersionApi(createConfiguration({ baseUrl: stub.baseUrl }))
      .getRestAPIVersion()
      .catch((e: unknown) => e)) as OperatonApiError;
    expect(error.status).toBe(502);
    expect(error.body).toBe("<h1>Bad Gateway</h1>");
    expect(error.type).toBeUndefined();
    expect(error.message).toContain("Bad Gateway");
  });

  it("keeps the status when the body says it is JSON and is not, with the parse error as cause", async () => {
    const stub = await startStub(() => ({ status: 503, body: "{not json" }));
    const error = (await new VersionApi(createConfiguration({ baseUrl: stub.baseUrl }))
      .getRestAPIVersion()
      .catch((e: unknown) => e)) as OperatonApiError;
    expect(error.status).toBe(503);
    expect(error.body).toBe("{not json");
    expect(error.cause).toBeInstanceOf(SyntaxError);
  });

  it.each([400, 401, 403, 404, 409, 500])("never loses the status %i", async (status) => {
    const stub = await jsonStub({ type: "X", message: "m" }, status);
    const error = (await new VersionApi(createConfiguration({ baseUrl: stub.baseUrl }))
      .getRestAPIVersion()
      .catch((e: unknown) => e)) as OperatonApiError;
    expect(error.status).toBe(status);
  });

  it("raises the generated FetchError when there is no answer at all", async () => {
    // nothing listens on port 1
    const api = new VersionApi(createConfiguration({ baseUrl: "http://127.0.0.1:1/engine-rest" }));
    await expect(api.getRestAPIVersion()).rejects.toBeInstanceOf(FetchError);
  });
});

describe("robustness", () => {
  it("reads an answer with an unknown property and an unknown enum value", async () => {
    const stub = await jsonStub([
      {
        id: "h1",
        state: "A_STATE_OF_THE_FUTURE",
        aNewProperty: { nested: true },
        businessKey: "k",
      },
    ]);
    const [instance] = await new HistoricProcessInstanceApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).getHistoricProcessInstances({});
    expect(instance?.id).toBe("h1");
    expect(instance?.businessKey).toBe("k");
    expect(instance?.state).toBe("A_STATE_OF_THE_FUTURE");
  });
});
