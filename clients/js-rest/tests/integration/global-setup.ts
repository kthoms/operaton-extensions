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

/**
 * Vitest global setup of the integration tests: waits until the engine is ready for them.
 *
 * `GET /engine` answers while the image's invoice demo is still starting. The demo creates its historic
 * `invoice` instances and moves the engine's clock back by days while it does, so a test that runs
 * meanwhile sees a clock that jumps (two tests failed because of that on fresh engines). This waits,
 * with a bound, until the number of historic `invoice` instances is above 0 and has not changed for
 * `OPERATON_DEMO_SETTLE_MS` (default 3000 ms). It fails with a message naming what it saw if that does
 * not happen within `OPERATON_DEMO_WAIT_SECONDS` (default 180).
 *
 * An engine without the demo data (not the stock image): set `OPERATON_NO_DEMO=true` to skip the wait for
 * the instances (the wait for the engine to answer stays).
 */
function setting(name: string, fallback: number): number {
  const raw = process.env[name];
  if (raw === undefined || raw === "") return fallback;
  const value = Number(raw);
  if (!Number.isFinite(value) || value < 0) {
    throw new Error(`${name} must be a number of at least 0, got '${raw}'`);
  }
  return value;
}

const sleep = (ms: number): Promise<void> => new Promise((resolve) => setTimeout(resolve, ms));

async function get(url: string): Promise<{ status: number; text: string } | Error> {
  try {
    const response = await fetch(url, { signal: AbortSignal.timeout(10_000) });
    return { status: response.status, text: await response.text() };
  } catch (error) {
    return error instanceof Error ? error : new Error(String(error));
  }
}

export default async function waitForEngine(): Promise<void> {
  const raw = process.env.OPERATON_URL;
  if (raw === undefined || raw === "") {
    throw new Error(
      "OPERATON_URL is not set: the integration tests need a running engine (see README, Development)",
    );
  }
  const base = raw.replace(/\/+$/, "");
  const noDemo = process.env.OPERATON_NO_DEMO === "true";
  const waitMs = setting("OPERATON_DEMO_WAIT_SECONDS", 180) * 1000;
  const settleMs = setting("OPERATON_DEMO_SETTLE_MS", 3000);
  const started = Date.now();
  const deadline = started + waitMs;

  let seen: string;
  let count: number | undefined;
  let since = 0;
  for (;;) {
    const now = Date.now();
    const version = await get(`${base}/version`);
    if (version instanceof Error || version.status !== 200) {
      seen = `GET /version: ${version instanceof Error ? version.message : `status ${version.status}`}`;
    } else if (noDemo) {
      return;
    } else {
      const answer = await get(
        `${base}/history/process-instance/count?processDefinitionKey=invoice`,
      );
      if (answer instanceof Error || answer.status !== 200) {
        seen = `GET /history/process-instance/count: ${answer instanceof Error ? answer.message : `status ${answer.status}: ${answer.text.slice(0, 200)}`}`;
      } else {
        const found = (JSON.parse(answer.text) as { count?: unknown }).count;
        if (typeof found !== "number") {
          throw new Error(
            `the history count answered ${answer.text.slice(0, 200)}, expected {"count": <number>}`,
          );
        }
        if (found !== count) {
          count = found;
          since = now;
        }
        seen = `${found} historic invoice instances, unchanged for ${now - since} ms`;
        if (found > 0 && now - since >= settleMs) {
          console.log(`engine ready after ${now - started} ms: ${seen}`);
          return;
        }
      }
    }
    if (Date.now() > deadline) {
      throw new Error(
        `the engine at ${base} was not ready for the integration tests within ${waitMs / 1000} s (waiting for more than 0 historic 'invoice' instances, unchanged for ${settleMs} ms); last seen: ${seen}. An engine without the invoice demo needs OPERATON_NO_DEMO=true.`,
      );
    }
    await sleep(500);
  }
}
