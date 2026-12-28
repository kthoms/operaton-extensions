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
    const read = await readBytes(response);
    const body = decodeBody(read.bytes, charsetOf(response));
    if (read.error !== undefined) {
      // the answer was cut short: the status stays, with the part that arrived and the read error
      return new OperatonApiError(response, body, {
        cause: read.error,
        summary: `the body was cut short: ${reasonText(read.error)}${body === "" ? "" : `; read so far: ${body.slice(0, 200)}`}`,
      });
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

/** What an operation's answer has to be: the shape of its result type. */
export type AnswerShape =
  "object" | "array" | "objects" | "strings" | "map" | "objectMap" | "string";

const callSignals = new WeakMap<Response, AbortSignal>();

/** Remembers the signal of the call that got the response, so that the reading of its body can tell a cancellation from a cut-short answer. */
export function rememberSignal(response: Response, signal: AbortSignal | null | undefined): void {
  if (signal !== null && signal !== undefined) callSignals.set(response, signal);
}

/**
 * The whole body of a 2xx answer, for every kind of result (binary, text, void, JSON). An answer that
 * ends early (fewer bytes than its `Content-Length`, a closed connection) is an {@link OperatonApiError}
 * with the status, the part that arrived as `body` and the read error as `cause`, never a result. The
 * deadline or the cancellation of the call that ends the reading is not that: its reason is thrown as
 * it is (a `TimeoutError`, the `AbortError` or the reason of the caller's signal).
 */
export async function readCompleteBytes(response: Response): Promise<Uint8Array> {
  const read = await readBytes(response);
  if (read.error === undefined) return read.bytes;
  const signal = callSignals.get(response);
  if (signal?.aborted === true) {
    throw signal.reason;
  }
  if (
    read.error instanceof DOMException &&
    (read.error.name === "TimeoutError" || read.error.name === "AbortError")
  ) {
    throw read.error;
  }
  throw new OperatonApiError(response, decodeBody(read.bytes, charsetOf(response)), {
    cause: read.error,
    summary: `the answer was cut short: ${reasonText(read.error)}`,
  });
}

/** The body of a binary answer: all bytes, the `Content-Type` as the type, an empty file for no bytes. */
export async function readBlob(response: Response): Promise<Blob> {
  const bytes = await readCompleteBytes(response);
  return new Blob([bytes as BlobPart], { type: response.headers.get("content-type") ?? "" });
}

/** The body of a text answer, as UTF-8. */
export async function readText(response: Response): Promise<string> {
  return new TextDecoder().decode(await readCompleteBytes(response));
}

/** What the body of an answer gave until it ended or failed: the bytes read, and the error if it failed. */
async function readBytes(response: Response): Promise<{ bytes: Uint8Array; error?: unknown }> {
  const chunks: Uint8Array[] = [];
  let length = 0;
  let error: unknown;
  if (response.body !== null) {
    const reader = response.body.getReader();
    try {
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        chunks.push(value);
        length += value.length;
      }
    } catch (failure) {
      error = failure;
    }
  }
  const bytes = new Uint8Array(length);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.length;
  }
  return error === undefined ? { bytes } : { bytes, error };
}

const WANTED: Record<AnswerShape, string> = {
  object: "an object",
  array: "an array",
  objects: "an array of objects",
  strings: "an array of strings",
  map: "an object (a map)",
  objectMap: "an object (a map) of objects",
  string: "a string",
};

function reasonText(error: unknown): string {
  return error instanceof Error
    ? error.message
    : typeof error === "string"
      ? error
      : "unknown error";
}

const isObject = (value: unknown): boolean =>
  typeof value === "object" && value !== null && !Array.isArray(value);

function describeShape(value: unknown): string {
  if (value === null) return "null";
  if (Array.isArray(value)) return "an array";
  return typeof value === "object" ? "an object" : `a ${typeof value}`;
}

function fits(value: unknown, shape: AnswerShape): boolean {
  switch (shape) {
    case "array":
      return Array.isArray(value);
    case "objects":
      return Array.isArray(value) && value.every(isObject);
    case "strings":
      return Array.isArray(value) && value.every((item) => typeof item === "string");
    case "string":
      return typeof value === "string";
    case "object":
    case "map":
      return isObject(value);
    case "objectMap":
      return isObject(value) && Object.values(value as Record<string, unknown>).every(isObject);
  }
}

function charsetOf(response: Response): string {
  const found = /;\s*charset\s*=\s*"?([^";\s]+)"?/i.exec(
    response.headers.get("content-type") ?? "",
  );
  return found?.[1] ?? "utf-8";
}

/**
 * Reads the body of a 2xx answer as the operation's result: decodes it (UTF-8, or the declared
 * charset; bytes that are not valid in it, and a charset that is unknown, are errors), parses it as
 * JSON, checks that it has the shape of the result type (an object, an array, a map, a string) and
 * runs the transformer of the generated code. Anything that fails (a login page answered with 200,
 * a truncated answer, `null` or `{}` where a list is due, a date that is none) raises an
 * {@link OperatonApiError} with the status, the URL and the body, and the original error as `cause`;
 * never a bare `SyntaxError` or `TypeError`, and never an empty result made of an answer that was not
 * understood.
 */
export async function readJson<T = unknown>(
  response: Response,
  transformer: (json: unknown) => T = (json) => json as T,
  shape?: AnswerShape,
): Promise<T> {
  const bytes = await readCompleteBytes(response);
  const charset = charsetOf(response);
  let body: string;
  try {
    body = new TextDecoder(charset, { fatal: true }).decode(bytes);
  } catch (error) {
    throw new OperatonApiError(response, new TextDecoder().decode(bytes), {
      cause: error,
      summary: `the answer cannot be decoded as ${charset}`,
    });
  }
  let json: unknown;
  try {
    json = JSON.parse(body) as unknown;
  } catch (error) {
    throw new OperatonApiError(response, body, {
      cause: error,
      summary: `the answer is not JSON: ${body === "" ? "no body" : body.slice(0, 200)}`,
    });
  }
  if (shape !== undefined && !fits(json, shape)) {
    throw new OperatonApiError(response, body, {
      cause: new TypeError(`expected ${WANTED[shape]}, got ${describeShape(json)}`),
      summary: `the answer does not fit the result type: expected ${WANTED[shape]}, got ${describeShape(json)}`,
    });
  }
  try {
    return transformer(json);
  } catch (error) {
    throw new OperatonApiError(response, body, {
      cause: error,
      summary: `the answer does not fit the result type: ${error instanceof Error ? error.message : String(error)}`,
    });
  }
}

/**
 * An operation without a return value answered 2xx with an HTML page is not a success: the engine
 * never answers HTML there, a gateway in front of it does (a login page, an error page). It raises
 * an {@link OperatonApiError}. Binary and text operations cannot be checked this way.
 */
export async function checkVoidResponse(response: Response): Promise<void> {
  // read to the end: a body that ends early is an error, and the connection is released
  const bytes = await readCompleteBytes(response);
  const type = response.headers.get("content-type") ?? "";
  if (/^(?:text\/html|application\/xhtml\+xml)\b/i.test(type)) {
    const body = decodeBody(bytes, charsetOf(response));
    throw new OperatonApiError(response, body, {
      summary: `an answer without content was expected, got ${type}: ${body.slice(0, 200)}`,
    });
  }
}

/**
 * The body of an error answer as text, never dropped: decoded with the answer's charset, else as
 * UTF-8, with replacement characters for what is not valid (a gateway answers an error page in
 * latin-1; an unknown charset is read as UTF-8).
 */
function decodeBody(bytes: Uint8Array, charset: string): string {
  try {
    return new TextDecoder(charset).decode(bytes);
  } catch {
    // an unknown charset label: the body is still kept, as UTF-8
    return new TextDecoder().decode(bytes);
  }
}

/**
 * The engine never answers with a redirect to a success. A `fetch` of the caller's own that follows
 * redirects (the client asks for `redirect: "manual"`, which it may ignore) hands back the answer of
 * another URL: a write may have been sent there, to a login page or another host. That is an
 * {@link OperatonApiError}, never a result.
 */
export async function checkNotRedirected(requestUrl: string, response: Response): Promise<void> {
  if (response.url === "") return;
  let moved = response.redirected;
  if (!moved) {
    try {
      moved = new URL(response.url).href !== new URL(requestUrl).href;
    } catch {
      moved = response.url !== requestUrl;
    }
  }
  if (!moved) return;
  const read = await readBytes(response.clone());
  throw new OperatonApiError(response, decodeBody(read.bytes, charsetOf(response)), {
    summary: `the request to ${new URL(requestUrl).pathname} was answered by another URL (a followed redirect), which is never accepted: a write may have been sent there`,
  });
}
