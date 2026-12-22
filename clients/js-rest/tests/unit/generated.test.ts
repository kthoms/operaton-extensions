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
import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";

import { describe, expect, it } from "vitest";

/**
 * The class guard for what openapi/postprocess.sh fixes: no generated file has the generator's own
 * form of a date, an upload, an error or a credential left, so a sibling the edits missed (an
 * operation, a model, a new generator release) fails here, not on a production engine.
 */
const GENERATED = new URL("../../src/generated/", import.meta.url).pathname;

function sources(dir: string): string[] {
  return readdirSync(dir, { withFileTypes: true }).flatMap((entry) =>
    entry.isDirectory()
      ? sources(join(dir, entry.name))
      : entry.name.endsWith(".ts")
        ? [join(dir, entry.name)]
        : [],
  );
}

const files = sources(GENERATED).map((path) => ({
  name: relative(GENERATED, path),
  text: readFileSync(path, "utf8"),
}));

function offenders(pattern: RegExp, except: (name: string) => boolean = () => false): string[] {
  return files
    .filter((file) => !except(file.name) && pattern.test(file.text))
    .map((file) => file.name);
}

describe("the generated code", () => {
  it("checks every required parameter with runtime.missing: null, undefined and an empty string", () => {
    expect(offenders(/requestParameters\['\w+'\] == null\) \{/)).toEqual([]);
    expect(offenders(/was null or undefined when calling/)).toEqual([]);
  });

  it("is all there: 50 or more API classes and 200 or more models", () => {
    expect(files.filter((f) => f.name.startsWith("apis/")).length).toBeGreaterThan(50);
    expect(files.filter((f) => f.name.startsWith("models/")).length).toBeGreaterThan(200);
  });

  it("carries the license header", () => {
    expect(
      files
        .filter(
          (f) => !f.text.startsWith("/*\n * Copyright 2026 the Operaton Extensions contributors"),
        )
        .map((f) => f.name),
    ).toEqual([]);
  });

  it("writes no date itself: every date goes through serializeDateTime and parseDateTime of the runtime", () => {
    expect(offenders(/toISOString\(/)).toEqual([]);
    expect(offenders(/new Date\(/, (name) => name === "runtime.ts")).toEqual([]);
    const runtime = files.find((f) => f.name === "runtime.ts")!.text;
    expect(runtime).toContain("return formatDate(value);");
    expect(runtime).toContain("return parseEngineDate(value);");
    expect(runtime).not.toMatch(/return new Date\(value\)/);
  });

  it("builds no Authorization header itself, and has no setting without effect", () => {
    expect(offenders(/btoa\(/)).toEqual([]);
    expect(offenders(/headerParameters\["Authorization"\]/)).toEqual([]);
    expect(files.find((f) => f.name === "runtime.ts")!.text).not.toMatch(/apiKey/);
  });

  it("appends every file part through appendFilePart, and declares it as a File or a named content", () => {
    expect(offenders(/formParams\.append\('(data|content)'/)).toEqual([]);
    const parts = files.flatMap((f) =>
      [...f.text.matchAll(/runtime\.appendFilePart\(formParams, '(\w+)'/g)].map(
        (m) => `${f.name}:${m[1]}`,
      ),
    );
    expect(parts).toHaveLength(6);
    expect(offenders(/^ {4}(data|content)\?: Blob \| null;/m)).toEqual([]);
  });

  it("raises its own error and not the generator's", () => {
    expect(offenders(/throw new ResponseError\(/)).toEqual([]);
    expect(files.find((f) => f.name === "runtime.ts")!.text).toContain(
      "throw await OperatonApiError.fromResponse(response);",
    );
  });

  it("returns the rendered and deployed forms as text", () => {
    const forms = files.flatMap((f) =>
      [
        ...f.text.matchAll(
          /async (get(?:Rendered|Deployed)\w*Form\w*)Raw\([^)]*\): Promise<runtime\.ApiResponse<([\w.]+)>>/g,
        ),
      ].map((m) => `${m[1]}:${m[2]}`),
    );
    expect(forms).toHaveLength(8);
    expect(forms.filter((form) => !form.endsWith(":string"))).toEqual([]);
  });

  it("types a value field as any, not as object", () => {
    expect(offenders(/^\s+(?:variableValue|fieldValue|value)\?: object;/m)).toEqual([]);
    expect(files.find((f) => f.name === "models/HistoricDetailDto.ts")!.text).toMatch(
      /fieldValue\?: any \| null;/,
    );
    expect(files.find((f) => f.name === "apis/HistoricVariableInstanceApi.ts")!.text).not.toMatch(
      /Object\.keys\(requestParameters\['variableValue'\]\)/,
    );
  });

  it("builds every path, writes every JSON body and reads every JSON answer in one place", () => {
    expect(offenders(/encodeURIComponent\(String\(requestParameters/)).toEqual([]);
    const runtime = files.find((f) => f.name === "runtime.ts")!.text;
    // the one JSON.stringify of the runtime is the text form of the configuration, which has nothing secret
    expect(runtime.match(/JSON\.stringify\(/g)).toEqual(["JSON.stringify("]);
    expect(runtime).toContain("JSON.stringify(this.toJSON())");
    expect(runtime).not.toMatch(/\.json\(\)/);
    expect(offenders(/JSON\.stringify\(|\.json\(\)/, (name) => name === "runtime.ts")).toEqual([]);
    expect(runtime).toContain("body = jsonBody(overriddenInit.body);");
    expect(runtime).toContain("await readJson(this.raw, this.transformer, this.shape)");
  });

  it("does not follow redirects, and does not export ResponseError", () => {
    const runtime = files.find((f) => f.name === "runtime.ts")!.text;
    expect(runtime).toContain("redirect: 'manual' as const");
    expect(runtime).not.toMatch(/class ResponseError/);
    expect(offenders(/\bResponseError\b/, (name) => name === "runtime.ts")).toEqual([]);
  });

  it("needs no DOM lib in its declarations", () => {
    const runtime = files.find((f) => f.name === "runtime.ts")!.text;
    expect(runtime).not.toMatch(/WindowOrWorkerGlobalScope|RequestCredentials/);
  });
});
