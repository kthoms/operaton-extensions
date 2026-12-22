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
/** Hooks that the generated runtime calls (see openapi/postprocess.sh): checks, timeout, authentication, uploads, JSON bodies. */
import { formatDate } from "./dates.js";

/** The timeout of a call in milliseconds when none is configured. */
export const DEFAULT_TIMEOUT_MS = 30_000;

/** The largest delay a timer of Node.js (and of browsers) can hold; a larger one fires after 1 ms. */
export const MAX_TIMEOUT_MS = 2_147_483_647;

/**
 * Adds a deadline to a request that also covers reading the answer. A signal the caller passed
 * stays in effect: the request ends at whichever comes first. `0` means no deadline.
 */
export function withTimeout(init: RequestInit, timeoutMs: number): RequestInit {
  checkTimeout(timeoutMs);
  if (timeoutMs === 0) {
    return init;
  }
  const deadline = AbortSignal.timeout(timeoutMs);
  const signal = init.signal ? AbortSignal.any([init.signal, deadline]) : deadline;
  return { ...init, signal };
}

/**
 * Refuses a timeout that the platform cannot represent, before the request is made: it must be an
 * integer from 0 to 2147483647 milliseconds (a larger value overflows the timer and fires at once).
 */
export function checkTimeout(timeoutMs: unknown): void {
  if (
    typeof timeoutMs !== "number" ||
    !Number.isInteger(timeoutMs) ||
    timeoutMs < 0 ||
    timeoutMs > MAX_TIMEOUT_MS
  ) {
    throw new RangeError(
      `timeout must be a whole number of milliseconds from 0 (none) to ${MAX_TIMEOUT_MS}, not ${String(timeoutMs)}`,
    );
  }
}

/**
 * Refuses a base URL that cannot be the address of the REST API. The message never contains the URL,
 * because it may carry credentials.
 */
export function checkBasePath(basePath: unknown): void {
  if (typeof basePath !== "string") {
    throw new TypeError("baseUrl must be a string");
  }
  let url: URL;
  try {
    url = new URL(basePath);
  } catch {
    // the error of the URL parser carries the input (a possible password): it is not kept as the cause
    throw new TypeError("baseUrl is not a URL (the value is not shown: it may hold credentials)");
  }
  if (url.protocol !== "http:" && url.protocol !== "https:") {
    throw new TypeError("baseUrl must be an http(s) URL");
  }
  const authority = basePath.replace(/^[a-z][a-z0-9+.-]*:\/\//i, "").split(/[/?#]/)[0] ?? "";
  if (authority.includes("@") || url.username !== "" || url.password !== "") {
    throw new TypeError(
      "baseUrl must not contain user info (user:password@host): use the 'basic' option for credentials",
    );
  }
  if (/[?#]/.test(basePath)) {
    throw new TypeError(
      "baseUrl must not contain a query or a fragment: it is the address of the REST API only",
    );
  }
}

const HEADER_NAME = /^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$/;
// a header value: visible ASCII, space, tab and the Latin-1 range; no line break or other control character
const HEADER_VALUE = /^[\t\x20-\x7e\x80-\xff]*$/;

/** Refuses a header name or value `fetch` would reject, without showing the value (it may be a secret). */
export function checkHeader(name: string, value: unknown): void {
  if (!HEADER_NAME.test(name)) {
    throw new TypeError(`'${name.replace(/[^\x20-\x7e]/g, "?")}' is not a valid header name`);
  }
  if (typeof value !== "string" || !HEADER_VALUE.test(value)) {
    throw new TypeError(
      `the value of the header '${name}' is not a string of printable characters (no line break or other control character); the value is not shown`,
    );
  }
}

function checkHeaders(headers: HeaderValues): void {
  if (headers === undefined) return;
  const entries =
    headers instanceof Headers
      ? [...headers.entries()]
      : Array.isArray(headers)
        ? headers
        : Object.entries(headers);
  for (const [name, value] of entries) {
    checkHeader(name, value);
  }
}

type HeaderValues = HeadersInit | undefined;

function hasHeader(headers: HeaderValues, name: string): boolean {
  if (headers === undefined) return false;
  if (headers instanceof Headers) return headers.has(name);
  const wanted = name.toLowerCase();
  const names = Array.isArray(headers) ? headers.map(([key]) => key) : Object.keys(headers);
  return names.some((key) => key.toLowerCase() === wanted);
}

function withHeader(headers: HeaderValues, name: string, value: string): HeadersInit {
  if (headers instanceof Headers) {
    const copy = new Headers(headers);
    copy.set(name, value);
    return copy;
  }
  if (Array.isArray(headers)) {
    return [...headers, [name, value]];
  }
  return { ...headers, [name]: value };
}

function withoutHeader(headers: HeaderValues, name: string): HeadersInit | undefined {
  if (headers === undefined) return undefined;
  const wanted = name.toLowerCase();
  if (headers instanceof Headers) {
    const copy = new Headers(headers);
    copy.delete(name);
    return copy;
  }
  if (Array.isArray(headers)) {
    return headers.filter(([key]) => key.toLowerCase() !== wanted);
  }
  return Object.fromEntries(
    Object.entries(headers).filter(([key]) => key.toLowerCase() !== wanted),
  );
}

/** The settings of the generated `Configuration` that make an `Authorization` header. */
export interface Credentials {
  username?: string;
  password?: string;
  accessToken?: (name?: string, scopes?: string[]) => string | Promise<string>;
}

/**
 * Refuses an incomplete or malformed configuration where `new Configuration(...)` is called, so that
 * no way to build a client leads to an unauthenticated call that was meant to be authenticated, to a
 * credential in an error message, or to a timeout the platform cannot hold.
 */
export function checkConfiguration(parameters: {
  basePath?: unknown;
  username?: unknown;
  password?: unknown;
  accessToken?: unknown;
  timeout?: unknown;
  headers?: unknown;
}): void {
  if (parameters.basePath !== undefined && parameters.basePath !== null) {
    checkBasePath(parameters.basePath);
  }
  if (parameters.timeout !== undefined) {
    checkTimeout(parameters.timeout);
  }
  const { username, password, accessToken } = parameters;
  if (username !== undefined || password !== undefined) {
    if (typeof username !== "string" || typeof password !== "string") {
      throw new TypeError("basic authentication needs both username and password, as strings");
    }
    if (username === "") {
      throw new TypeError("the user name for basic authentication must not be empty");
    }
    if (username.includes(":")) {
      throw new RangeError("a user name for basic authentication cannot contain ':'");
    }
    if (accessToken !== undefined) {
      throw new TypeError(
        "configure basic authentication (username, password) or a bearer token, not both",
      );
    }
  }
  if (accessToken !== undefined) {
    const usable =
      typeof accessToken === "function" ||
      accessToken instanceof Promise ||
      (typeof accessToken === "string" && accessToken !== "");
    if (!usable) {
      throw new TypeError(
        "the bearer token must be a non-empty string or a function that returns one",
      );
    }
    if (typeof accessToken === "string") {
      checkHeader("Authorization", accessToken);
    }
  }
  if (parameters.headers !== undefined) {
    if (typeof parameters.headers !== "object" || parameters.headers === null) {
      throw new TypeError("headers must be an object of header names and values");
    }
    checkHeaders(parameters.headers as Record<string, string>);
  }
}

function basicCredentials(username: string, password: string): string {
  const bytes = new TextEncoder().encode(`${username}:${password}`);
  return btoa(String.fromCharCode(...bytes));
}

async function within<T>(work: Promise<T> | T, timeoutMs: number, what: string): Promise<T> {
  if (timeoutMs === 0) {
    return work;
  }
  let timer: ReturnType<typeof setTimeout> | undefined;
  const deadline = new Promise<never>((_resolve, reject) => {
    timer = setTimeout(() => {
      reject(new DOMException(`${what} did not answer within ${timeoutMs} ms`, "TimeoutError"));
    }, timeoutMs);
  });
  try {
    return await Promise.race([work, deadline]);
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Adds the `Authorization` header of the configuration's `username` and `password` (basic) or
 * `accessToken` (bearer), unless the request already has one. Runs after the per-call overrides,
 * so that an override of `headers` does not drop the authentication. The headers of the request are
 * checked here too (a value with a line break is refused without being shown). A token function has
 * the deadline of the call; one that does not answer raises a `TimeoutError`.
 */
export async function withAuthentication(
  headers: HeaderValues,
  credentials: Credentials,
  timeoutMs: number = DEFAULT_TIMEOUT_MS,
): Promise<HeadersInit | undefined> {
  checkConfiguration(credentials);
  checkHeaders(headers);
  const { username, password, accessToken } = credentials;
  if (hasHeader(headers, "Authorization")) {
    return headers;
  }
  if (username !== undefined && password !== undefined) {
    return withHeader(headers, "Authorization", `Basic ${basicCredentials(username, password)}`);
  }
  if (accessToken !== undefined) {
    const token: unknown = await within(accessToken(), timeoutMs, "the bearer token function");
    if (typeof token !== "string" || token === "") {
      throw new TypeError("the bearer token must be a non-empty string");
    }
    checkHeader("Authorization", token);
    return withHeader(headers, "Authorization", `Bearer ${token}`);
  }
  return headers;
}

/**
 * A multipart body gets its `Content-Type` (with the boundary) from `fetch`: one configured for
 * every call (`application/json`) would replace it and the body would have no boundary.
 */
export function withoutContentTypeForForm(
  headers: HeaderValues,
  body: unknown,
): HeadersInit | undefined {
  return typeof FormData !== "undefined" && body instanceof FormData
    ? withoutHeader(headers, "Content-Type")
    : headers;
}

function isDate(value: unknown): value is Date {
  return Object.prototype.toString.call(value) === "[object Date]";
}

/**
 * The one place where a JSON body is written. A `Date` anywhere in it (the `value` of a variable
 * and other untyped fields) is written in the engine's form; `JSON.stringify` would write
 * `…Z`, which the engine refuses. NaN and Infinity are refused: `JSON.stringify` writes them
 * as `null`. A `BigInt` is refused by `JSON.stringify` itself.
 */
export function jsonBody(value: unknown): string | undefined {
  return JSON.stringify(
    value,
    function (this: Record<string, unknown>, key: string, written: unknown) {
      // Date.prototype.toJSON has already run when the replacer sees the value: read the original
      const original = this[key];
      if (isDate(original)) {
        return formatDate(original);
      }
      if (typeof written === "number" && !Number.isFinite(written)) {
        throw new RangeError(
          `cannot send ${String(written)} (at '${key}'): JSON has no such number`,
        );
      }
      return written;
    },
  );
}

/** A query value: NaN and Infinity are refused, as in {@link jsonBody}. */
export function queryValue(value: unknown): string {
  if (typeof value === "number" && !Number.isFinite(value)) {
    throw new RangeError(`cannot send ${String(value)} as a query parameter`);
  }
  return String(value);
}

/**
 * A value of a path parameter. `.` and `..` (and the empty string) would be resolved by the URL
 * parser: `DELETE /process-instance/1/variables/..` becomes `DELETE /process-instance/1/`, which
 * deletes the instance. They are refused; every other character is percent-encoded and stays in its
 * one segment.
 */
export function pathParameter(name: string, value: unknown): string {
  const text = String(value);
  if (text === "" || text === "." || text === "..") {
    throw new RangeError(
      `the path parameter '${name}' must not be empty, '.' or '..': the URL would address another resource`,
    );
  }
  return encodeURIComponent(text);
}

/** What `FetchError` says: the method, the path (no query, no user info) and why. */
export function describeFailure(url: string, init: RequestInit, error: Error): string {
  let path = "the engine";
  try {
    path = new URL(url).pathname;
  } catch {
    // an unparseable URL is not shown: it may hold credentials
  }
  const cause = error.cause instanceof Error ? ` (${error.cause.message})` : "";
  return `${init.method ?? "GET"} ${path} failed: ${error.name}: ${error.message}${cause}`;
}

/** What an upload accepts besides a `File`: a name and the content. */
export interface NamedContent {
  name: string;
  content: string | Blob | ArrayBuffer | ArrayBufferView;
}

function isBlob(value: unknown): value is Blob {
  return typeof Blob !== "undefined" && value instanceof Blob;
}

/**
 * Appends a file part under its own file name. A plain `Blob` has no name and would be sent as
 * `blob`, which the engine stores as the name of the deployed resource: it is refused.
 */
export function appendFilePart(
  form: { append(name: string, value: Blob, fileName?: string): unknown },
  field: string,
  value: unknown,
): void {
  if (isBlob(value)) {
    const name = (value as { name?: unknown }).name;
    if (typeof name !== "string" || name === "") {
      throw new TypeError(
        `'${field}' is a Blob without a file name, which would be sent as 'blob'. ` +
          "Pass a File (new File([content], 'process.bpmn')) or { name: 'process.bpmn', content }.",
      );
    }
    form.append(field, value, name);
    return;
  }
  if (typeof value === "object" && value !== null && "name" in value && "content" in value) {
    const { name, content } = value;
    if (typeof name !== "string" || name === "") {
      throw new TypeError(`'${field}': the file name must be a non-empty string`);
    }
    if (
      typeof content !== "string" &&
      !isBlob(content) &&
      !(content instanceof ArrayBuffer) &&
      !ArrayBuffer.isView(content)
    ) {
      throw new TypeError(
        `'${field}': the content must be a string, a Blob, an ArrayBuffer or a typed array, not ${content === null ? "null" : typeof content}`,
      );
    }
    form.append(field, new Blob([content as BlobPart]), name);
    return;
  }
  throw new TypeError(`'${field}' must be a File or { name, content }, not ${typeof value}`);
}
