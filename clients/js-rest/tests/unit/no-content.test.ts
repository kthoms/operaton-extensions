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
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync, readdirSync } from "node:fs";

import { describe, expect, it } from "vitest";

import * as client from "../../src/index.js";
import { createConfiguration } from "../../src/index.js";
import { startStub } from "./stub.js";

/**
 * The operations whose document lists a 204 next to a typed 200 (rule 61): 9 diagrams, the error details
 * of an external task, two filter single results, the message, the completion and the submit of a task,
 * and the three text operations of the history and the jobs.
 */
const APIS = new URL("../../src/generated/apis/", import.meta.url);

interface Operation {
  api: string;
  name: string;
  returns: string;
  required: string[];
}

function interfaces(source: string): Map<string, string[]> {
  const found = new Map<string, string[]>();
  for (const [, name, body] of source.matchAll(/^export interface (\w+) \{\n([\s\S]*?)^\}\n/gm)) {
    found.set(
      name!,
      [...body!.matchAll(/^ {4}(\w+): /gm)].map((m) => m[1]!),
    );
  }
  return found;
}

function noContentOperations(): Operation[] {
  const found: Operation[] = [];
  for (const file of readdirSync(APIS).filter((name) => name.endsWith("Api.ts"))) {
    const source = readFileSync(new URL(file, APIS), "utf8");
    const declared = interfaces(source);
    for (const [, name, type, returns, body] of source.matchAll(
      /^ {4}async (\w+)\(requestParameters: (\w+)(?: = \{\})?, initOverrides\?: [^)]*\): Promise<([^\n]*?)> \{\n([\s\S]*?)\n {4}\}\n/gm,
    )) {
      if (!/case 204:/.test(body!)) continue;
      found.push({
        api: file.replace(/\.ts$/, ""),
        name: name!,
        returns: returns!.trim(),
        required: declared.get(type!) ?? [],
      });
    }
  }
  return found;
}

/** The three text operations: the generator gives them no 204 branch, the client reads a 204 as no result. */
const TEXT = [
  "getStacktrace",
  "getStacktraceHistoricJobLog",
  "getErrorDetailsHistoricExternalTaskLog",
];

function textOperations(): Operation[] {
  const found: Operation[] = [];
  for (const file of readdirSync(APIS).filter((name) => name.endsWith("Api.ts"))) {
    const source = readFileSync(new URL(file, APIS), "utf8");
    const declared = interfaces(source);
    for (const name of TEXT) {
      const match = new RegExp(
        `^ {4}async ${name}\\(requestParameters: (\\w+), initOverrides\\?: [^)]*\\): Promise<([^\\n]*?)> \\{`,
        "m",
      ).exec(source);
      if (match === null) continue;
      found.push({
        api: file.replace(/\.ts$/, ""),
        name,
        returns: match[2]!.trim(),
        required: declared.get(match[1]!) ?? [],
      });
    }
  }
  return found;
}

const all = [...noContentOperations(), ...textOperations()];

function parameters(operation: Operation): Record<string, unknown> {
  return Object.fromEntries(operation.required.map((name) => [name, /Dto$/.test(name) ? {} : "x"]));
}

describe("operations that document a 204 next to a typed 200 (rule 61)", () => {
  it("are the 18 of the document: 15 with a 204 branch and the three text operations", () => {
    expect(all.map((operation) => operation.name).sort()).toEqual(
      [
        "complete",
        "deliverMessage",
        "executeFilterSingleResult",
        "getDecisionDefinitionDiagram",
        "getDecisionDefinitionDiagramByKey",
        "getDecisionDefinitionDiagramByKeyAndTenant",
        "getDecisionRequirementsDefinitionDiagramById",
        "getDecisionRequirementsDefinitionDiagramByKey",
        "getDecisionRequirementsDefinitionDiagramByKeyAndTenantId",
        "getErrorDetailsHistoricExternalTaskLog",
        "getExternalTaskErrorDetails",
        "getProcessDefinitionDiagram",
        "getProcessDefinitionDiagramByKey",
        "getProcessDefinitionDiagramByKeyAndTenantId",
        "getStacktrace",
        "getStacktraceHistoricJobLog",
        "postExecuteFilterSingleResult",
        "submit",
      ].sort(),
    );
  });

  it("declare in their result type that there may be no result", () => {
    for (const operation of all) {
      expect(operation.returns, operation.name).toMatch(/\|\s*(?:null|undefined)/);
    }
  });

  const cached = new URL(
    "../../../../target/rest-client/operaton-engine-rest-openapi-2.2.3.jar",
    import.meta.url,
  );

  // the document is the cache of tools/rest-client/generate.sh: present after a generation, absent in a fresh checkout
  it.runIf(existsSync(cached))(
    "are the operations that the OpenAPI document gives a 204 and another 2xx",
    () => {
      const document = JSON.parse(
        execFileSync("unzip", ["-p", cached.pathname, "openapi.json"], {
          maxBuffer: 1 << 28,
        }).toString(),
      ) as {
        paths: Record<
          string,
          Record<string, { operationId?: string; responses?: Record<string, unknown> }>
        >;
      };
      const listed: string[] = [];
      for (const item of Object.values(document.paths)) {
        for (const operation of Object.values(item)) {
          const codes = Object.keys(operation.responses ?? {});
          if (
            codes.includes("204") &&
            codes.some((code) => /^2\d\d$/.test(code) && code !== "204")
          ) {
            listed.push(operation.operationId!);
          }
        }
      }
      const names = all.map((operation) => operation.name);
      for (const name of listed) expect(names, name).toContain(name);
      expect(listed).toHaveLength(15);
    },
  );

  it.each(all.map((operation) => [operation.name, operation] as const))(
    "%s answers null or undefined, not an empty value, on a 204",
    async (_name, operation) => {
      const stub = await startStub(() => ({ status: 204 }));
      const Class = (
        client as unknown as Record<
          string,
          new (c: client.Configuration) => Record<string, (p: unknown) => Promise<unknown>>
        >
      )[operation.api]!;
      const api = new Class(createConfiguration({ baseUrl: stub.baseUrl }));
      const result = await api[operation.name]!(parameters(operation));
      expect(result === null || result === undefined, operation.name).toBe(true);
      expect(stub.requests).toHaveLength(1);
    },
  );
});
