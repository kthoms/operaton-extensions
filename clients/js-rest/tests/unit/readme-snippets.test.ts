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
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

import { describe, expect, it } from "vitest";

const PACKAGE = fileURLToPath(new URL("../../", import.meta.url));

/** The code blocks of the README that import the client: ```ts and ```js. */
function snippets(): { language: string; code: string; line: number }[] {
  const text = readFileSync(join(PACKAGE, "README.md"), "utf8");
  const found: { language: string; code: string; line: number }[] = [];
  for (const match of text.matchAll(/^```(ts|js)\n([\s\S]*?)^```$/gm)) {
    found.push({
      language: match[1]!,
      code: match[2]!,
      line: text.slice(0, match.index).split("\n").length + 1,
    });
  }
  return found;
}

/** The names the README says its snippets use without declaring them (see "The snippets below continue the first program"). */
const PRELUDE = `import type { Configuration, DeploymentApi, ProcessInstanceDto, TaskApi } from "@kthoms/operaton-rest-client";
declare global {
  const configuration: Configuration;
  const deployments: DeploymentApi;
  const tasks: TaskApi;
  const instance: ProcessInstanceDto;
  const bpmnText: string;
  const pdfBytes: Uint8Array;
  const pngBytes: Uint8Array;
  function fetchToken(): Promise<{ accessToken: string }>;
}
export {};
`;

describe("the README snippets compile for a reader (rule 67)", () => {
  it("names the free names of its snippets, and they are the ones the test declares", () => {
    const text = readFileSync(join(PACKAGE, "README.md"), "utf8");
    for (const name of [
      "configuration",
      "deployments",
      "tasks",
      "instance",
      "bpmnText",
      "pdfBytes",
      "pngBytes",
      "fetchToken",
    ]) {
      expect(text, name).toContain(`\`${name}\``);
    }
  });

  it.each([
    ["ts", "strict TypeScript", true],
    ["js", "JavaScript, checked without strict null checks", false],
  ] as const)(
    "%s snippets: %s, in a fresh project outside this package, with the client as the only dependency and no @types/node",
    (language, _label, strict) => {
      const all = snippets().filter((snippet) => snippet.language === language);
      expect(all.length).toBeGreaterThanOrEqual(language === "ts" ? 8 : 1);
      const project = mkdtempSync(join(tmpdir(), "readme-snippets-"));
      try {
        all.forEach((snippet, index) => {
          writeFileSync(
            join(project, `snippet-${snippet.line}-${index}.m${language}`),
            snippet.code,
          );
        });
        writeFileSync(join(project, "prelude.d.mts"), PRELUDE);
        writeFileSync(
          join(project, "tsconfig.json"),
          JSON.stringify({
            compilerOptions: {
              target: "ES2023",
              module: "ESNext",
              moduleResolution: "Bundler",
              lib: ["ES2023", "DOM"],
              types: [],
              strict,
              noEmit: true,
              allowJs: true,
              checkJs: true,
              // the client as a reader gets it, found by its name
              paths: { "@kthoms/operaton-rest-client": [join(PACKAGE, "src/index.ts")] },
            },
            include: ["*.mts", "*.mjs"],
          }),
        );
        const tsc = join(PACKAGE, "node_modules/typescript/bin/tsc");
        const result = spawnSync(process.execPath, [tsc, "-p", project], { encoding: "utf8" });
        expect(
          `${result.stdout}${result.stderr}`.replaceAll(project, "<project>"),
          "tsc output",
        ).toBe("");
        expect(result.status).toBe(0);
      } finally {
        rmSync(project, { recursive: true, force: true });
      }
    },
  );
});
