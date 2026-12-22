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
/** The body of an answer outside 2xx, read by {@link OperatonApiError.fromResponse}. */

function isJson(contentType: string | null): boolean {
  return contentType !== null && /^application\/(?:[^;\s]+\+)?json\b/i.test(contentType);
}

/**
 * The error of a call the engine answered with a status outside 2xx. It carries the status, the
 * complete body as text and, when the body is the engine's error
 * (`{"type": "RestException", "message": "…"}`), its `type` and `message`.
 * `ParseExceptionDto` and other extended answers keep their extra fields in {@link json}.
 *
 * An answer with a 3xx status is this error too (redirects are not followed): `status` and the
 * `Location` header in {@link headers} say where the engine, or a proxy in front of it, sent the call.
 * So is a 2xx answer whose body cannot be read as JSON (see {@link readJson}).
 *
 * Failures before an answer (no connection, timeout, abort) are not this error: they are the
 * generated `FetchError`, whose `cause` is the `TimeoutError` of the deadline or the `AbortError`
 * of the caller's signal. The outcome of a call that ended this way is unknown: the engine may
 * have processed it.
 */
export class OperatonApiError extends Error {
  override readonly name = "OperatonApiError";
  /** The HTTP status. */
  readonly status: number;
  readonly statusText: string;
  readonly url: string;
  /** The response headers. Not enumerable: `console.error(error)` does not print `set-cookie`. */
  declare readonly headers: Headers;
  /** The complete body as text, empty when the engine sent none. */
  readonly body: string;
  /** The body parsed, when it is JSON. */
  readonly json: unknown;
  /** The engine's `type` of the error (for example `RestException`, `InvalidRequestException`). */
  readonly type: string | undefined;
  /** The engine's own `message`; this error's `message` adds the status. */
  readonly engineMessage: string | undefined;

  constructor(
    response: { status: number; statusText: string; url: string; headers: Headers },
    body: string,
    options: { json?: unknown; cause?: unknown; summary?: string } = {},
  ) {
    const json = options.json;
    const record =
      typeof json === "object" && json !== null ? (json as Record<string, unknown>) : {};
    const type = typeof record.type === "string" ? record.type : undefined;
    const engineMessage = typeof record.message === "string" ? record.message : undefined;
    const summary =
      options.summary ?? engineMessage ?? (body === "" ? "no body" : body.slice(0, 200));
    super(
      `${response.status} ${response.statusText}`.trim() +
        `${response.url === "" ? "" : ` for ${response.url}`}: ${summary}`,
      options.cause === undefined ? undefined : { cause: options.cause },
    );
    this.status = response.status;
    this.statusText = response.statusText;
    this.url = response.url;
    Object.defineProperty(this, "headers", { value: response.headers, enumerable: false });
    this.body = body;
    this.json = json;
    this.type = type;
    this.engineMessage = engineMessage;
  }

  /**
   * Reads the answer's body and builds the error. A body that cannot be read, or that says it is
   * JSON and is not, does not hide the status: the error is raised with that failure as its `cause`.
   */
  static async fromResponse(response: Response): Promise<OperatonApiError> {
    let body = "";
    try {
      body = await response.text();
    } catch (error) {
      return new OperatonApiError(response, body, { cause: error });
    }
    if (!isJson(response.headers.get("content-type")) || body === "") {
      return new OperatonApiError(response, body);
    }
    try {
      return new OperatonApiError(response, body, { json: JSON.parse(body) as unknown });
    } catch (error) {
      return new OperatonApiError(response, body, { cause: error });
    }
  }
}

/**
 * Reads the body of a 2xx answer as JSON. A body that is not JSON (the login page of a gateway
 * answered with 200, a truncated answer) raises an {@link OperatonApiError} with the status, the
 * URL and the body, and the parser's `SyntaxError` as `cause`, not a bare `SyntaxError`.
 */
export async function readJson(response: Response): Promise<unknown> {
  const body = await response.text();
  try {
    return JSON.parse(body) as unknown;
  } catch (error) {
    throw new OperatonApiError(response, body, {
      cause: error,
      summary: `the answer is not JSON: ${body === "" ? "no body" : body.slice(0, 200)}`,
    });
  }
}
