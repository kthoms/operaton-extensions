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
