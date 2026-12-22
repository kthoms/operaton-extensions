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
import { createServer, type IncomingHttpHeaders, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";

import { afterEach } from "vitest";

/** What the stub received. */
export interface Received {
  method: string;
  url: string;
  headers: IncomingHttpHeaders;
  body: Buffer;
  text: string;
}

export interface Reply {
  status?: number;
  headers?: Record<string, string>;
  body?: string | Uint8Array;
}

export type Responder = (request: Received, response: ServerResponse) => Reply | undefined;

export interface Stub {
  /** The REST API's base URL: http://127.0.0.1:<port>/engine-rest */
  baseUrl: string;
  requests: Received[];
}

const servers: ReturnType<typeof createServer>[] = [];

afterEach(async () => {
  await Promise.all(
    servers.splice(0).map(
      (server) =>
        new Promise<void>((resolve, reject) => {
          server.closeAllConnections();
          server.close((error) => {
            if (error) reject(error);
            else resolve();
          });
        }),
    ),
  );
});

/**
 * Starts a local HTTP server. The responder returns the reply, or writes the response itself and
 * returns undefined (a stalled answer, a partial body).
 */
export async function startStub(respond: Responder): Promise<Stub> {
  const requests: Received[] = [];
  const server = createServer((request, response) => {
    const chunks: Buffer[] = [];
    request.on("data", (chunk: Buffer) => chunks.push(chunk));
    request.on("end", () => {
      const body = Buffer.concat(chunks);
      const received: Received = {
        method: request.method ?? "",
        url: request.url ?? "",
        headers: request.headers,
        body,
        text: body.toString("utf8"),
      };
      requests.push(received);
      const reply = respond(received, response);
      if (reply !== undefined) {
        response.writeHead(
          reply.status ?? 200,
          reply.headers ?? { "Content-Type": "application/json" },
        );
        response.end(reply.body);
      }
    });
  });
  servers.push(server);
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address() as AddressInfo;
  return { baseUrl: `http://127.0.0.1:${port}/engine-rest`, requests };
}

/** A stub that answers every call with the same JSON. */
export function jsonStub(body: unknown, status = 200): Promise<Stub> {
  return startStub(() => ({ status, body: JSON.stringify(body) }));
}
