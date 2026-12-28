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
import { createServer } from "node:net";
import type { AddressInfo } from "node:net";

import { describe, expect, it } from "vitest";

import * as client from "../../src/index.js";
import {
  DeploymentApi,
  OperatonApiError,
  ProcessDefinitionApi,
  TaskApi,
  VersionApi,
  createConfiguration,
} from "../../src/index.js";
import { jsonStub, startStub } from "./stub.js";

async function rejection(call: () => Promise<unknown>): Promise<Error> {
  try {
    await call();
  } catch (error) {
    if (error instanceof Error) return error;
    throw error;
  }
  throw new Error("the call was expected to be rejected");
}

/** A raw socket server: it keeps the bytes of the request and answers 200 with `{"version":"x"}`. */
async function rawServer(): Promise<{ baseUrl: string; received: Buffer[]; close: () => void }> {
  const received: Buffer[] = [];
  const server = createServer((socket) => {
    const chunks: Buffer[] = [];
    socket.on("data", (chunk: Buffer) => {
      chunks.push(chunk);
      const all = Buffer.concat(chunks);
      if (all.includes("\r\n\r\n")) {
        received.push(all);
        const body = '{"version":"x"}';
        socket.end(
          `HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n${body}`,
        );
      }
    });
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address() as AddressInfo;
  return {
    baseUrl: `http://127.0.0.1:${port}/engine-rest`,
    received,
    close: () => server.close(),
  };
}

describe("a header value outside ASCII (rule 57)", () => {
  it("arrives byte for byte as Latin-1, as the raw socket shows", async () => {
    const server = await rawServer();
    try {
      await new VersionApi(
        createConfiguration({ baseUrl: server.baseUrl, headers: { "X-Name": "Müller" } }),
      ).getRestAPIVersion();
      const wire = server.received[0]!;
      expect(wire.includes(Buffer.from("X-Name: M\xfcller", "latin1"))).toBe(true);
      expect(wire.includes(Buffer.from("M?ller", "latin1"))).toBe(false);
      expect(wire.includes(Buffer.from("Müller", "utf8"))).toBe(false);
    } finally {
      server.close();
    }
  });

  it("is refused by name when it holds a character beyond Latin-1, in the configuration and in a call", async () => {
    const server = await rawServer();
    try {
      for (const value of ["日本語", "€", "a\u0100", "😀"]) {
        const refusedAtConfiguration = await rejection(async () =>
          createConfiguration({ baseUrl: server.baseUrl, headers: { "X-Name": value } }),
        );
        expect(refusedAtConfiguration.message).toContain("X-Name");
        expect(refusedAtConfiguration.message).not.toContain(value);
        const api = new VersionApi(createConfiguration({ baseUrl: server.baseUrl }));
        const refusedInCall = await rejection(() =>
          api.getRestAPIVersion({ headers: { "X-Name": value } }),
        );
        expect(refusedInCall.message).toContain("X-Name");
      }
      expect(server.received).toHaveLength(0);
    } finally {
      server.close();
    }
  });
});

describe("a caller's Content-Type never damages a body (rule 59)", () => {
  const uploads: [string, (api: client.Configuration) => Promise<unknown>][] = [
    [
      "createDeployment",
      (c) => new client.DeploymentApi(c).createDeployment({ data: new File(["<x/>"], "a.bpmn") }),
    ],
    [
      "setLocalExecutionVariableBinary",
      (c) =>
        new client.ExecutionApi(c).setLocalExecutionVariableBinary({
          id: "e",
          varName: "v",
          data: new File(["x"], "f.bin"),
          valueType: "File",
        }),
    ],
    [
      "setProcessInstanceVariableBinary",
      (c) =>
        new client.ProcessInstanceApi(c).setProcessInstanceVariableBinary({
          id: "p",
          varName: "v",
          data: new File(["x"], "f.bin"),
          valueType: "File",
        }),
    ],
    [
      "addAttachment",
      (c) =>
        new client.TaskAttachmentApi(c).addAttachment({
          id: "t",
          attachmentName: "n",
          content: new File(["x"], "f.bin"),
        }),
    ],
    [
      "setBinaryTaskLocalVariable",
      (c) =>
        new client.TaskLocalVariableApi(c).setBinaryTaskLocalVariable({
          id: "t",
          varName: "v",
          data: new File(["x"], "f.bin"),
          valueType: "File",
        }),
    ],
    [
      "setBinaryTaskVariable",
      (c) =>
        new client.TaskVariableApi(c).setBinaryTaskVariable({
          id: "t",
          varName: "v",
          data: new File(["x"], "f.bin"),
          valueType: "File",
        }),
    ],
  ];

  const sources = ["application/json", "text/plain", "application/x-www-form-urlencoded"];

  it.each(uploads)(
    "%s goes out as multipart with its boundary, whatever is configured",
    async (_name, upload) => {
      for (const contentType of sources) {
        const stub = await startStub(() => ({ status: 204 }));
        // as a default header
        await upload(
          createConfiguration({ baseUrl: stub.baseUrl, headers: { "Content-Type": contentType } }),
        ).catch((error: unknown) => {
          // an answer without content where the document lists one is not what is tested here
          if (!(error instanceof OperatonApiError)) throw error;
        });
        expect(stub.requests[0]!.headers["content-type"], `default ${contentType}`).toMatch(
          /^multipart\/form-data; boundary=/,
        );
        expect(stub.requests[0]!.text).toContain('name="');
      }
    },
  );

  it("goes out as multipart when the header comes from a pre-middleware too", async () => {
    const stub = await startStub(() => ({ status: 200, body: "{}" }));
    const api = new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl })).withPreMiddleware(
      (context) => {
        context.init.headers = {
          ...(context.init.headers as object),
          "content-type": "application/json",
        };
        return Promise.resolve(context);
      },
    );
    await api.createDeployment({ data: new File(["<x/>"], "a.bpmn") }).catch(() => undefined);
    expect(stub.requests[0]!.headers["content-type"]).toMatch(/^multipart\/form-data; boundary=/);
  });

  it("goes out as multipart when the header is set in one call", async () => {
    const stub = await startStub(() => ({ status: 200, body: "{}" }));
    const api = new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl }));
    await api
      .createDeployment(
        { data: new File(["<x/>"], "a.bpmn") },
        { headers: { "Content-Type": "application/json" } },
      )
      .catch(() => undefined);
    expect(stub.requests[0]!.headers["content-type"]).toMatch(/^multipart\/form-data; boundary=/);
  });

  it("a JSON operation sends JSON as JSON, whatever a default header says", async () => {
    for (const contentType of [
      "text/plain",
      "application/x-www-form-urlencoded",
      "multipart/form-data",
    ]) {
      const stub = await jsonStub({ id: "i" });
      const api = new ProcessDefinitionApi(
        createConfiguration({ baseUrl: stub.baseUrl, headers: { "Content-Type": contentType } }),
      );
      const refused = await api
        .startProcessInstanceByKey({ key: "k", startProcessInstanceDto: {} })
        .then(
          () => false,
          () => true,
        );
      if (!refused) {
        expect(stub.requests[0]!.headers["content-type"], contentType).toBe("application/json");
        expect(JSON.parse(stub.requests[0]!.text)).toEqual({});
      } else {
        expect(stub.requests, contentType).toHaveLength(0);
      }
    }
  });

  it("a JSON operation sends JSON as JSON, whatever one call says", async () => {
    for (const contentType of [
      "text/plain",
      "application/x-www-form-urlencoded",
      "multipart/form-data",
    ]) {
      const stub = await jsonStub({ id: "i" });
      const api = new ProcessDefinitionApi(createConfiguration({ baseUrl: stub.baseUrl }));
      const refused = await api
        .startProcessInstanceByKey(
          { key: "k", startProcessInstanceDto: {} },
          { headers: { "Content-Type": contentType } },
        )
        .then(
          () => false,
          () => true,
        );
      if (!refused) {
        const sent = stub.requests[0]!.headers["content-type"];
        expect(sent, contentType).toBe("application/json");
      } else {
        expect(stub.requests, contentType).toHaveLength(0);
      }
    }
  });
});

describe("a lone surrogate is refused, never sent as U+FFFD (rule 62)", () => {
  const LONE = ["a\ud800", "\udc00b", "x\ud83d", "\ude00"];

  it.each(LONE)("in a path parameter: %j", async (value) => {
    const stub = await jsonStub({});
    const api = new client.ProcessInstanceApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      api.deleteProcessInstanceVariable({ id: "important", varName: value }),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(error.message).toContain("'varName'");
    expect(error.message).toContain("lone surrogate");
    expect(stub.requests).toHaveLength(0);
  });

  it.each(LONE)("in a query parameter: %j", async (value) => {
    const stub = await jsonStub([]);
    const api = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() => api.getTasks({ assignee: value }));
    expect(error).toBeInstanceOf(RangeError);
    expect(error.message).toContain("lone surrogate");
    expect(stub.requests).toHaveLength(0);
  });

  it("in an item of a list in a query", async () => {
    const stub = await jsonStub([]);
    const api = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() => api.getTasks({ taskIdIn: ["ok", "a\ud800"] } as never));
    expect(error).toBeInstanceOf(RangeError);
    expect(stub.requests).toHaveLength(0);
  });

  it.each(LONE)("in the name of a variable in a body: %j", async (value) => {
    const stub = await jsonStub({});
    const api = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      api.complete({
        id: "t",
        completeTaskDto: { variables: { [value]: { value: 1, type: "Integer" } } },
      }),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(error.message).toContain("lone surrogate");
    expect(stub.requests).toHaveLength(0);
  });

  it.each(LONE)("in a text in a body: %j", async (value) => {
    const stub = await jsonStub({});
    const api = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      api.complete({
        id: "t",
        completeTaskDto: { variables: { v: { value, type: "String" } } },
      }),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(stub.requests).toHaveLength(0);
  });

  it("in a text of a free-form map", async () => {
    const stub = await jsonStub({});
    const api = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      api.complete({
        id: "t",
        completeTaskDto: {
          variables: { v: { value: 1, type: "Integer", valueInfo: { k: "a\ud800" } } },
        },
      }),
    );
    expect(error).toBeInstanceOf(RangeError);
    expect(stub.requests).toHaveLength(0);
  });

  it("in a form field and in the string content of an upload", async () => {
    const stub = await jsonStub({});
    const api = new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const inField = await rejection(() =>
      api.createDeployment({
        deploymentName: "a\ud800",
        data: { name: "a.bpmn", content: "<x/>" },
      }),
    );
    expect(inField).toBeInstanceOf(RangeError);
    expect(inField.message).toContain("deployment-name");
    const inContent = await rejection(() =>
      api.createDeployment({ data: { name: "a.bpmn", content: "<x>\ud800</x>" } }),
    );
    expect(inContent).toBeInstanceOf(RangeError);
    expect(stub.requests).toHaveLength(0);
  });

  it("the text is not shown, and a well-formed pair goes through", async () => {
    const stub = await jsonStub({});
    const api = new TaskApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const error = await rejection(() =>
      api.complete({
        id: "t",
        completeTaskDto: { variables: { v: { value: "secret-\ud800", type: "String" } } },
      }),
    );
    expect(error.message).not.toContain("secret");
    await api.complete({
      id: "t",
      completeTaskDto: { variables: { "😀": { value: "ü😀日本", type: "String" } } },
    });
    expect(JSON.parse(stub.requests[0]!.text)).toEqual({
      variables: { "😀": { value: "ü😀日本", type: "String" } },
    });
  });
});

describe("the header names of an answer are looked up without regard to case (rule 63)", () => {
  it("on an answer and on an error", async () => {
    const ok = await startStub(() => ({
      status: 200,
      headers: { "x-Request-ID": "abc", "Content-Type": "application/json" },
      body: '{"version":"x"}',
    }));
    const api = new VersionApi(createConfiguration({ baseUrl: ok.baseUrl }));
    const raw = await api.getRestAPIVersionRaw();
    expect(raw.raw.headers.get("X-REQUEST-id")).toBe("abc");
    expect(raw.raw.headers.get("x-request-id")).toBe("abc");

    const failing = await startStub(() => ({
      status: 404,
      headers: { "X-Request-Id": "def", "content-TYPE": "application/json" },
      body: '{"type":"RestException","message":"nope"}',
    }));
    const error = await rejection(() =>
      new VersionApi(createConfiguration({ baseUrl: failing.baseUrl })).getRestAPIVersion(),
    );
    expect(error).toBeInstanceOf(OperatonApiError);
    if (!(error instanceof OperatonApiError)) throw error;
    const headers = error.headers;
    expect(headers.get("x-REQUEST-id")).toBe("def");
    expect(headers.get("X-REQUEST-ID")).toBe("def");
    expect([...headers.keys()].every((name) => name === name.toLowerCase())).toBe(true);
  });
});

describe("credentials are read once per call (rule 64)", () => {
  it("a token cleared while calls run never goes out as an empty Bearer", async () => {
    const stub = await startStub(() => ({
      status: 200,
      headers: { "Content-Type": "application/json" },
      body: '{"version":"x"}',
    }));
    // the parameters of a Configuration are read at each call: they can change while calls run
    const parameters: client.ConfigurationParameters = {
      basePath: stub.baseUrl,
      accessToken: "tok",
    };
    const api = new VersionApi(new client.Configuration(parameters));
    const calls: Promise<unknown>[] = [];
    for (let index = 0; index < 60; index++) {
      calls.push(
        api
          .getRestAPIVersion({ headers: { "X-Call": String(index) } })
          .catch((error: unknown) => error),
      );
      if (index === 10) parameters.accessToken = "";
      if (index === 20) parameters.accessToken = undefined;
      if (index === 30) parameters.accessToken = "tok2";
      if (index === 40) parameters.accessToken = () => "";
      await Promise.resolve();
    }
    await Promise.all(calls);
    expect(stub.requests.length).toBeGreaterThan(0);
    for (const request of stub.requests) {
      const authorization = request.headers.authorization;
      expect(authorization === undefined || /^Bearer \S+$/.test(authorization)).toBe(true);
    }
  });

  it("a token function is called once per call, and its answer is what goes out", async () => {
    const stub = await startStub(() => ({
      status: 200,
      headers: { "Content-Type": "application/json" },
      body: '{"version":"x"}',
    }));
    let calls = 0;
    const api = new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl, bearerToken: () => `t${++calls}` }),
    );
    await api.getRestAPIVersion();
    await api.getRestAPIVersion();
    expect(calls).toBe(2);
    expect(stub.requests.map((r) => r.headers.authorization)).toEqual(["Bearer t1", "Bearer t2"]);
  });

  it("a token function that returns nothing is refused, never sent as an empty Bearer", async () => {
    const stub = await jsonStub({ version: "x" });
    const api = new VersionApi(
      createConfiguration({ baseUrl: stub.baseUrl, bearerToken: () => "" }),
    );
    await rejection(() => api.getRestAPIVersion());
    expect(stub.requests).toHaveLength(0);
  });
});

describe("an unknown option of createConfiguration is refused", () => {
  it.each(["accessToken", "bearertoken", "token", "basicAuth", "username", "baseURL"])(
    "%s",
    (key) => {
      const error = (() => {
        try {
          createConfiguration({ [key]: "s3cr3t" });
        } catch (caught) {
          return caught as Error;
        }
        throw new Error("expected a refusal");
      })();
      expect(error).toBeInstanceOf(RangeError);
      expect(error.message).toContain(`'${key}'`);
      expect(error.message).not.toContain("s3cr3t");
    },
  );

  it("the known ones are accepted", () => {
    expect(() =>
      createConfiguration({
        baseUrl: "http://127.0.0.1:1/engine-rest",
        bearerToken: "t",
        timeout: 5,
        headers: { A: "b" },
        fetch: globalThis.fetch,
      }),
    ).not.toThrow();
    expect(() =>
      createConfiguration({ basic: { username: "u", password: "p" }, bearerToken: undefined }),
    ).not.toThrow();
  });
});

describe("a refusal or a failure never shows user info or a query of a URL (rule 58)", () => {
  const SECRET = "q-s3cr3t";

  it.each([
    `http://127.0.0.1:1/engine-rest?token=${SECRET}`,
    `http://u:${SECRET}@127.0.0.1:1/engine-rest?x=${SECRET}`,
    `http://127.0.0.1:1/engine-rest#${SECRET}`,
  ])("the base URL %#", (baseUrl) => {
    let text = "";
    try {
      createConfiguration({ baseUrl });
    } catch (error) {
      text = JSON.stringify(error, Object.getOwnPropertyNames(error)) + String(error);
    }
    expect(text).not.toBe("");
    expect(text).not.toContain(SECRET);
  });

  it("a connection that fails shows the path of the call, not its query", async () => {
    const api = new TaskApi(createConfiguration({ baseUrl: "http://127.0.0.1:1/engine-rest" }));
    const error = await rejection(() => api.getTasks({ assignee: SECRET }));
    const text = JSON.stringify(error, Object.getOwnPropertyNames(error)) + String(error);
    expect(text).not.toContain(SECRET);
    expect(error.message).toContain("/task");
  });
});

describe("every status outside 2xx is an error (rule 66)", () => {
  async function serverWithStatus(
    status: number,
    body: string,
  ): Promise<{ baseUrl: string; close: () => void }> {
    const server = createServer((socket) => {
      let seen = "";
      socket.on("data", (chunk: Buffer) => {
        seen += chunk.toString("latin1");
        if (seen.includes("\r\n\r\n")) {
          seen = "";
          socket.end(
            `HTTP/1.1 ${status} Odd\r\nContent-Type: application/json\r\nContent-Length: ${Buffer.byteLength(body)}\r\nConnection: close\r\n\r\n${body}`,
          );
        }
      });
      socket.on("error", () => undefined);
    });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    return {
      baseUrl: `http://127.0.0.1:${(server.address() as AddressInfo).port}/engine-rest`,
      close: () => server.close(),
    };
  }

  // a result (JSON), no result (void), text, binary
  const calls: [string, (configuration: client.Configuration) => Promise<unknown>][] = [
    ["a JSON result", (c) => new VersionApi(c).getRestAPIVersion()],
    ["a list", (c) => new TaskApi(c).getTasks({})],
    ["no result", (c) => new TaskApi(c).claim({ id: "t", userIdDto: { userId: "u" } })],
    ["a text result", (c) => new client.JobApi(c).getStacktrace({ id: "j" })],
    [
      "a binary result",
      (c) => new ProcessDefinitionApi(c).getProcessDefinitionDiagram({ id: "p" }),
    ],
    ["a count", (c) => new TaskApi(c).getTasksCount({})],
  ];

  for (const status of [101, 199, 300, 301, 304, 399, 400, 404, 500, 600, 999]) {
    it.each(calls)(`${status} is an error for %s`, async (_what, call) => {
      const server = await serverWithStatus(status, '{"type":"RestException","message":"odd"}');
      try {
        const error = await rejection(() => call(createConfiguration({ baseUrl: server.baseUrl })));
        if (status < 200) {
          // the platform's fetch refuses an interim status itself: a FetchError, never a result
          expect(error).toBeInstanceOf(client.FetchError);
        } else {
          // the status is in the error, whichever error class it is
          expect(
            `${error.name} ${error.message} ${error instanceof OperatonApiError ? error.status : ""}`,
          ).toMatch(new RegExp(String(status)));
        }
      } finally {
        server.close();
      }
    });
  }
});
