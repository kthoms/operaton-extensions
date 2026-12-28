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
import { existsSync, readFileSync } from "node:fs";

import ts from "typescript";

import { describe, expect, it } from "vitest";

import {
  DeploymentApi,
  FetchError,
  JobApi,
  ProcessDefinitionApi,
  ProcessInstanceApi,
  TaskApi,
  HistoricProcessInstanceApi,
  VersionApi,
  createConfiguration,
  COMPATIBLE_OPERATON_MINORS,
  OPERATON_REST_API_VERSION,
} from "../../src/index.js";
import { jsonStub, startStub } from "./stub.js";

const PNG = Uint8Array.from([
  0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0xff, 0xfe, 0x80, 0xc3, 0x28,
]);

describe("uploads", () => {
  async function deploy(data: unknown): Promise<{ text: string; type: string | undefined }> {
    const stub = await jsonStub({ id: "d1" });
    await new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl })).createDeployment({
      deploymentName: "orders",
      data: data as never,
    });
    return { text: stub.requests[0]!.text, type: stub.requests[0]!.headers["content-type"] };
  }

  it("keeps the file name of a File", async () => {
    const { text, type } = await deploy(
      new File(["<definitions/>"], "order-process.bpmn", { type: "text/xml" }),
    );
    expect(type).toMatch(/^multipart\/form-data; boundary=/);
    expect(text).toContain('name="data"; filename="order-process.bpmn"');
    expect(text).toContain("<definitions/>");
    expect(text).not.toContain('filename="blob"');
    expect(text).toContain('name="deployment-name"\r\n\r\norders\r\n');
  });

  it("keeps the name of a name plus content, from memory", async () => {
    const { text } = await deploy({ name: "from-memory.bpmn", content: "<definitions id='m'/>" });
    expect(text).toContain('name="data"; filename="from-memory.bpmn"');
    expect(text).toContain("<definitions id='m'/>");
  });

  it("accepts bytes as the content", async () => {
    const stub = await jsonStub({ id: "d1" });
    await new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl })).createDeployment({
      data: { name: "image.png", content: PNG },
    });
    expect(stub.requests[0]!.body.includes(Buffer.from(PNG))).toBe(true);
    expect(stub.requests[0]!.text).toContain('filename="image.png"');
  });

  it("refuses a plain Blob, which would be deployed as 'blob'", async () => {
    const stub = await jsonStub({ id: "d1" });
    const api = new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl }));
    await expect(api.createDeployment({ data: new Blob(["<definitions/>"]) })).rejects.toThrow(
      /'data' is a Blob without a file name.*Pass a File.*\{ name/s,
    );
    expect(stub.requests).toHaveLength(0);
  });

  it("refuses a File with an empty name, an empty name, and something that is no file", async () => {
    const stub = await jsonStub({ id: "d1" });
    const api = new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl }));
    await expect(api.createDeployment({ data: new File(["x"], "") })).rejects.toThrow(
      /without a file name/,
    );
    await expect(api.createDeployment({ data: { name: "", content: "x" } })).rejects.toThrow(
      /non-empty string/,
    );
    await expect(api.createDeployment({ data: "<definitions/>" as never })).rejects.toThrow(
      /must be a File or \{ name, content \}/,
    );
    expect(stub.requests).toHaveLength(0);
  });

  it("applies to every file part: the data of a binary variable, the content of an attachment", async () => {
    const stub = await jsonStub({}, 204);
    const config = createConfiguration({ baseUrl: stub.baseUrl });
    await expect(
      new ProcessInstanceApi(config).setProcessInstanceVariableBinary({
        id: "i",
        varName: "v",
        data: new Blob(["x"]),
      }),
    ).rejects.toThrow(/without a file name/);
    await new ProcessInstanceApi(config).setProcessInstanceVariableBinary({
      id: "i",
      varName: "v",
      data: { name: "v.bin", content: PNG },
      valueType: "File",
    });
    expect(stub.requests[0]!.text).toContain('filename="v.bin"');
  });

  it("sends one file per deployment call, as the document says", async () => {
    const stub = await jsonStub({ id: "d1" });
    await new DeploymentApi(createConfiguration({ baseUrl: stub.baseUrl })).createDeployment({
      data: { name: "a.bpmn", content: "a" },
    });
    expect(stub.requests[0]!.text.match(/name="data"/g)).toHaveLength(1);
  });
});

describe("binary and text answers", () => {
  it("returns a binary answer byte for byte, bytes that are no UTF-8 included", async () => {
    const stub = await startStub(() => ({
      headers: { "Content-Type": "application/octet-stream" },
      body: PNG,
    }));
    const file = await new DeploymentApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).getDeploymentResourceData({
      id: "d",
      resourceId: "r",
    });
    expect(new Uint8Array(await file.arrayBuffer())).toEqual(PNG);
  });

  it("returns an image as it is, and null for no diagram", async () => {
    const png = await startStub(() => ({ headers: { "Content-Type": "image/png" }, body: PNG }));
    const diagram = await new ProcessDefinitionApi(
      createConfiguration({ baseUrl: png.baseUrl }),
    ).getProcessDefinitionDiagram({
      id: "d",
    });
    expect(new Uint8Array(await diagram!.arrayBuffer())).toEqual(PNG);
    expect(diagram!.type).toBe("image/png");
    const none = await startStub(() => ({ status: 204, headers: {} }));
    expect(
      await new ProcessDefinitionApi(
        createConfiguration({ baseUrl: none.baseUrl }),
      ).getProcessDefinitionDiagram({ id: "d" }),
    ).toBeNull();
  });

  it("returns a binary variable byte for byte", async () => {
    const stub = await startStub(() => ({
      headers: { "Content-Type": "application/octet-stream" },
      body: PNG,
    }));
    const file = await new ProcessInstanceApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).getProcessInstanceVariableBinary({
      id: "i",
      varName: "v",
    });
    expect(new Uint8Array(await file.arrayBuffer())).toEqual(PNG);
  });

  it("returns a stack trace as text", async () => {
    const trace = "java.lang.IllegalStateException: boom\n\tat org.example.Foo.bar(Foo.java:42)\n";
    const stub = await startStub(() => ({
      headers: { "Content-Type": "text/plain" },
      body: trace,
    }));
    expect(
      await new JobApi(createConfiguration({ baseUrl: stub.baseUrl })).getStacktrace({ id: "j" }),
    ).toBe(trace);
  });

  it("returns a rendered form as text", async () => {
    const form = "<form role='form'><input name='äöü'/></form>";
    const stub = await startStub(() => ({
      headers: { "Content-Type": "application/xhtml+xml;charset=UTF-8" },
      body: form,
    }));
    const config = createConfiguration({ baseUrl: stub.baseUrl });
    expect(await new TaskApi(config).getRenderedForm({ id: "t" })).toBe(form);
    expect(await new TaskApi(config).getDeployedForm({ id: "t" })).toBe(form);
    expect(await new ProcessDefinitionApi(config).getRenderedStartForm({ id: "d" })).toBe(form);
    expect(await new ProcessDefinitionApi(config).getDeployedStartFormByKey({ key: "k" })).toBe(
      form,
    );
  });

  it("returns the CSV form of a report with the Accept header of the call", async () => {
    const csv = "period,minimum,maximum,average\n1,10,20,15\n";
    const stub = await startStub((request) =>
      request.headers.accept === "text/csv"
        ? { headers: { "Content-Type": "text/csv" }, body: csv }
        : { body: "[]" },
    );
    const api = new HistoricProcessInstanceApi(createConfiguration({ baseUrl: stub.baseUrl }));
    const response = await api.getHistoricProcessInstanceDurationReportRaw(
      { reportType: "duration", periodUnit: "month" },
      ({ init }) =>
        Promise.resolve({
          headers: { ...(init.headers as Record<string, string>), Accept: "text/csv" },
        }),
    );
    expect(await response.raw.text()).toBe(csv);
    expect(stub.requests[0]!.url).toContain("reportType=duration");
  });
});

describe("variables", () => {
  it("keeps a string that looks like a date a string, in both directions", async () => {
    const looksLikeDate = "2030-01-23T13:42:42.000+0200";
    const stub = await jsonStub({ id: "i1", definitionId: "d" });
    await new ProcessDefinitionApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).startProcessInstance({
      id: "d",
      startProcessInstanceDto: { variables: { when: { value: looksLikeDate, type: "String" } } },
    });
    const body = JSON.parse(stub.requests[0]!.text) as { variables: { when: { value: unknown } } };
    expect(body.variables.when.value).toBe(looksLikeDate);

    const answer = await jsonStub({ value: looksLikeDate, type: "String", valueInfo: {} });
    const variable = await new ProcessInstanceApi(
      createConfiguration({ baseUrl: answer.baseUrl }),
    ).getProcessInstanceVariable({
      id: "i",
      varName: "when",
    });
    expect(variable.value).toBe(looksLikeDate);
    expect(typeof variable.value).toBe("string");
  });

  it("does not parse the text of a Json variable, and keeps typed values", async () => {
    const stub = await jsonStub({
      variables: {
        j: { type: "Json", value: '{"a":1}', valueInfo: {} },
        s: { type: "String", value: "1", valueInfo: {} },
        b: { type: "Boolean", value: false },
        n: { type: "Null", value: null },
        d: { type: "Double", value: 0.1 },
        i: { type: "Integer", value: -2147483648 },
        l: { type: "Long", value: 9007199254740991 },
      },
    });
    const instance = await new ProcessDefinitionApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).startProcessInstance({
      id: "d",
    });
    const v = instance.variables!;
    expect(v.j!.value).toBe('{"a":1}');
    expect(v.s!.value).toBe("1");
    expect(v.b!.value).toBe(false);
    expect(v.n!.value).toBeNull();
    expect(v.d!.value).toBe(0.1);
    expect(v.i!.value).toBe(-2147483648);
    expect(v.l!.value).toBe(Number.MAX_SAFE_INTEGER);
  });
});

describe("64-bit integers", () => {
  // JavaScript numbers are doubles: integers are exact up to 2^53 - 1 (Number.MAX_SAFE_INTEGER). The
  // document types every int64 (counts, ids of Long variables, durations) as number, so a value
  // above that limit is rounded when the answer is read, and nothing in this client can prevent it.
  it("reads a value above 2^53 rounded to the nearest double: the documented limit", async () => {
    const stub = await startStub(() => ({ body: '{"value": 9007199254740993, "type": "Long"}' }));
    const variable = await new ProcessInstanceApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).getProcessInstanceVariable({
      id: "i",
      varName: "big",
    });
    expect(variable.value).toBe(9007199254740992); // 2^53; the engine sent 2^53 + 1
    expect(variable.value).not.toBe(9007199254740993n);
  });

  it("writes the nearest double of a literal above 2^53, and refuses a bigint instead of rounding it", async () => {
    const stub = await jsonStub({ id: "i1", definitionId: "d" });
    const api = new ProcessDefinitionApi(createConfiguration({ baseUrl: stub.baseUrl }));
    await api.startProcessInstance({
      id: "d",
      startProcessInstanceDto: {
        variables: { big: { value: Number("9007199254740993"), type: "Long" } },
      },
    });
    expect(stub.requests[0]!.text).toContain('"value":9007199254740992');
    await expect(
      api.startProcessInstance({
        id: "d",
        startProcessInstanceDto: { variables: { big: { value: 9007199254740993n, type: "Long" } } },
      }),
    ).rejects.toThrow(/BigInt/);
    expect(stub.requests).toHaveLength(1);
  });

  it("sends a string for a Long when the digits must survive", async () => {
    const stub = await jsonStub({ id: "i1", definitionId: "d" });
    await new ProcessDefinitionApi(
      createConfiguration({ baseUrl: stub.baseUrl }),
    ).startProcessInstance({
      id: "d",
      startProcessInstanceDto: { variables: { big: { value: "9007199254740993", type: "Long" } } },
    });
    expect(stub.requests[0]!.text).toContain('"value":"9007199254740993"');
  });
});

describe("timeouts", () => {
  it("ends a call the engine does not answer with a TimeoutError", async () => {
    const stub = await startStub(() => undefined); // never answers
    const api = new VersionApi(createConfiguration({ baseUrl: stub.baseUrl, timeout: 150 }));
    const started = Date.now();
    const error = (await api.getRestAPIVersion().catch((e: unknown) => e)) as FetchError;
    expect(error).toBeInstanceOf(FetchError);
    expect(error.cause.name).toBe("TimeoutError");
    expect(Date.now() - started).toBeLessThan(5_000);
  });

  it("also covers reading the answer: headers arrive, the body stalls", async () => {
    const stub = await startStub((_request, response) => {
      response.writeHead(200, { "Content-Type": "application/json", "Content-Length": "100" });
      response.write('{"version":');
      return undefined; // the rest never comes
    });
    const api = new VersionApi(createConfiguration({ baseUrl: stub.baseUrl, timeout: 150 }));
    const error = (await api.getRestAPIVersion().catch((e: unknown) => e)) as Error;
    expect(error.name).toBe("TimeoutError");
  });

  it("combines with the signal of the caller: whichever comes first ends the call", async () => {
    const stub = await startStub(() => undefined);
    const config = createConfiguration({ baseUrl: stub.baseUrl, timeout: 60_000 });
    const controller = new AbortController();
    const call = new VersionApi(config).getRestAPIVersion({ signal: controller.signal });
    setTimeout(() => controller.abort(), 50);
    const error = (await call.catch((e: unknown) => e)) as FetchError;
    expect(error.cause.name).toBe("AbortError");

    const quick = createConfiguration({ baseUrl: stub.baseUrl, timeout: 100 });
    const never = new AbortController();
    const other = (await new VersionApi(quick)
      .getRestAPIVersion({ signal: never.signal })
      .catch((e: unknown) => e)) as FetchError;
    expect(other.cause.name).toBe("TimeoutError");
    expect(never.signal.aborted).toBe(false);
  });

  it("has no deadline with 0", async () => {
    const stub = await startStub((_request, response) => {
      setTimeout(() => {
        response.writeHead(200, { "Content-Type": "application/json" });
        response.end('{"version":"2.2.3"}');
      }, 300);
      return undefined;
    });
    const api = new VersionApi(createConfiguration({ baseUrl: stub.baseUrl, timeout: 0 }));
    expect(await api.getRestAPIVersion()).toEqual({ version: "2.2.3" });
  });
});

describe("compatibility declaration", () => {
  const read = (file: string): string =>
    readFileSync(new URL(`../../${file}`, import.meta.url), "utf8");

  it("names the REST API version the pinned document has", () => {
    const pinned = /^version=(.+)$/m.exec(read("openapi/spec.properties"))?.[1];
    expect(OPERATON_REST_API_VERSION).toBe(pinned);
    expect(JSON.parse(read("package.json")).description).toContain("1.0 to 2.2");
  });

  it("names the minors of extension.yml, which are the ones the build verifies", () => {
    const declared = /^compatibility: \[(.+)\]$/m
      .exec(read("extension.yml"))?.[1]
      ?.split(",")
      .map((minor) => minor.trim());
    expect([...COMPATIBLE_OPERATON_MINORS]).toEqual(declared);
    expect(/^shortDescription: .*\b1\.0 to 2\.2\b/m.test(read("extension.yml"))).toBe(true);
  });

  it("starts the README with the sentence of the manifest, and keeps the headings and the matrix without patch versions", () => {
    const readme = read("README.md");
    const sentence = /^shortDescription: "(.*)"$/m.exec(read("extension.yml"))?.[1];
    expect(sentence).toMatch(/^[A-Z][a-z]+s /); // starts with a verb
    expect(readme.split("\n")[2]).toBe(sentence);
    expect(readme).toContain("\n### Design notes and best-guess decisions\n");
    const generator = /^generator\.version=(.*)$/m.exec(read("openapi/spec.properties"))?.[1];
    const pin = /<operaton\.version>(.+)<\/operaton\.version>/.exec(
      read("../../compatibility/operaton-2.2/pom.xml"),
    )?.[1];
    // the document's version is the one Operaton version number in the README, besides that of the generator: the pins of the matrix drift
    const versions = (readme.match(/(?<![\d.])\d+\.\d+\.\d+(?![\d.])/g) ?? []).filter(
      (found) => found !== OPERATON_REST_API_VERSION && found !== generator && found !== pin,
    );
    expect(versions).toEqual([]);
  });

  it("lists in the README table the minors of extension.yml, oldest first, with the row text of the client template", () => {
    const readme = read("README.md");
    const declared = /^compatibility: \[(.+)\]$/m
      .exec(read("extension.yml"))?.[1]
      ?.split(",")
      .map((minor) => minor.trim());
    expect(declared).toBeDefined();
    const section = readme.slice(
      readme.indexOf("\n## Compatibility\n"),
      readme.indexOf("\n## Example\n"),
    );
    expect(section).toContain(
      "Verified in CI against these Operaton versions (from `extension.yml`):",
    );
    expect(section).toMatch(/\| Operaton \| Verified with +\|\n\| -+ \| -+ \|\n/);
    const rows = [...section.matchAll(/^\| (\d+\.\d+) +\| (.*?) *\|$/gm)].map((row) => [
      row[1],
      row[2],
    ]);
    expect(rows).toEqual(
      (declared ?? []).map((minor) => [minor, `\`operaton/operaton\` latest ${minor}.x`]),
    );
    expect(declared).toEqual(
      [...(declared ?? [])].sort((a, b) => a.localeCompare(b, "en", { numeric: true })),
    );
    expect(section).not.toMatch(/table is generated/i);
  });

  it("links in the READMEs relative, as the repository conventions ask, and every link resolves to a file or folder", () => {
    for (const file of ["README.md", "example/README.md"]) {
      const links = [...read(file).matchAll(/\]\(([^)\s]+)\)/g)].map((m) => m[1] ?? "");
      expect(
        links.filter((link) =>
          /^https?:\/\/(?:github\.com\/kthoms\/operaton-extensions)/.test(link),
        ),
        `${file}: a link into this repository must be relative`,
      ).toEqual([]);
      for (const link of links.filter((l) => !/^(?:https?:|mailto:|#)/.test(l))) {
        const target = link.replace(/#.*$/, "");
        expect(
          existsSync(
            new URL(
              file.includes("/") ? `../../example/${target}` : `../../${target}`,
              import.meta.url,
            ),
          ),
          `${file}: ${link}`,
        ).toBe(true);
      }
    }
  });

  it("starts the example engine at the pin of compatibility/operaton-2.2, and says so in the READMEs", () => {
    const pin = /<operaton\.version>(.+)<\/operaton\.version>/.exec(
      read("../../compatibility/operaton-2.2/pom.xml"),
    )?.[1];
    expect(pin).toBeDefined();
    expect(read("example/compose.yaml")).toContain(`image: operaton/operaton:${pin}`);
    expect(read("example/README.md")).toContain(`Operaton ${pin} on http`);
    expect(read("README.md")).toContain(`operaton/operaton:${pin}\`). Save it`);
  });

  it("has README ts blocks that are valid TypeScript (syntax)", () => {
    for (const file of ["README.md", "example/README.md"]) {
      const blocks = [...read(file).matchAll(/```ts\n([\s\S]*?)```/g)].map((m) => m[1] ?? "");
      for (const block of blocks) {
        const result = ts.transpileModule(block, {
          reportDiagnostics: true,
          compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2023 },
        });
        expect(
          (result.diagnostics ?? []).map((d) =>
            ts.flattenDiagnosticMessageText(d.messageText, "\n"),
          ),
          `${file}: ${block.slice(0, 60)}`,
        ).toEqual([]);
      }
    }
  });

  it("names both in the README", () => {
    const readme = read("README.md");
    expect(readme).toContain(OPERATON_REST_API_VERSION);
    for (const minor of COMPATIBLE_OPERATON_MINORS) {
      expect(readme).toContain(minor);
    }
  });
});
