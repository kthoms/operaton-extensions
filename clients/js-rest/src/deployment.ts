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
import type { InitOverrideFunction } from "./generated/index.js";
import { appendFilePart, type NamedContent } from "./http.js";

/**
 * Adds files to the `data` part of `DeploymentApi.createDeployment`, so that one deployment holds
 * several resources (a model and its diagram, several models). The OpenAPI document describes one
 * file part, `data`; the engine deploys every file part that has a name of its own (a second part
 * called `data` replaces the first without a word), so the added ones are `data2`, `data3`, …
 *
 * ```ts
 * await deployments.createDeployment(
 *   { data: new File([bpmn], "order.bpmn") },
 *   withDeploymentFiles(new File([png], "order.png"), { name: "ship.bpmn", content: shipXml }),
 * );
 * ```
 *
 * Every file has a name (a `File`, or `{ name, content }`); a nameless one is refused as in `data`.
 */
export function withDeploymentFiles(...files: (File | NamedContent)[]): InitOverrideFunction {
  return ({ init }) => {
    const form: unknown = init.body;
    if (!(form instanceof FormData)) {
      throw new TypeError(
        "withDeploymentFiles belongs to DeploymentApi.createDeployment: the request has no form body",
      );
    }
    files.forEach((file, index) => {
      appendFilePart(form, `data${index + 2}`, file);
    });
    return Promise.resolve({});
  };
}
