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

import { DeploymentApi } from "../../src/index.js";
import { runExpenseApproval } from "../../example/src/expense-approval.js";
import { OPERATON_URL, configuration } from "./engine.js";

describe("the example (example/)", () => {
  it.each([
    ["OPERATON_USER without OPERATON_PASSWORD", "demo", undefined, /OPERATON_PASSWORD/],
    ["OPERATON_PASSWORD without OPERATON_USER", undefined, "demo", /OPERATON_USER/],
  ])("refuses %s, and names the missing variable", async (_name, user, password, message) => {
    const before = { user: process.env.OPERATON_USER, password: process.env.OPERATON_PASSWORD };
    if (user === undefined) delete process.env.OPERATON_USER;
    else process.env.OPERATON_USER = user;
    if (password === undefined) delete process.env.OPERATON_PASSWORD;
    else process.env.OPERATON_PASSWORD = password;
    try {
      await expect(runExpenseApproval(OPERATON_URL)).rejects.toThrow(message);
    } finally {
      if (before.user === undefined) delete process.env.OPERATON_USER;
      else process.env.OPERATON_USER = before.user;
      if (before.password === undefined) delete process.env.OPERATON_PASSWORD;
      else process.env.OPERATON_PASSWORD = before.password;
    }
  });

  it("runs end to end against the engine: both decisions, the due dates, and the error", async () => {
    const result = await runExpenseApproval(OPERATON_URL);
    try {
      const [approved, rejected] = result.expenses;
      expect(approved).toMatchObject({
        businessKey: "EXP-1001",
        state: "COMPLETED",
        endedIn: "Expense paid",
        variables: { employee: "Alice", amount: 89.9, approved: true },
      });
      expect(rejected).toMatchObject({
        businessKey: "EXP-1002",
        state: "COMPLETED",
        endedIn: "Expense rejected",
        variables: { employee: "Bob", amount: 12_400, approved: false },
      });
      expect(result.dueSoon).toEqual(["EXP-1001"]);
      expect(result.error.status).toBeGreaterThanOrEqual(400);
      expect(result.error.message).toContain("Cannot complete task");
    } finally {
      await new DeploymentApi(configuration).deleteDeployment({
        id: result.deploymentId,
        cascade: true,
      });
    }
  });
});
