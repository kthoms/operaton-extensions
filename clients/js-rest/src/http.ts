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
import { formatDate, parseEngineDate } from "./dates.js";

const DATE_TIME_START = /^[+-]?\d{4,6}-\d{2}-\d{2}T/;
const ISO_DATE_TIME = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:?\d{2})$/;

/** The timeout of a call in milliseconds when none is configured. */
export const DEFAULT_TIMEOUT_MS = 30_000;

/** The largest delay a timer of Node.js (and of browsers) can hold; a larger one fires after 1 ms. */
export const MAX_TIMEOUT_MS = 2_147_483_647;

/**
 * The one signal of a call: the deadline (`0` means none) and the signal the caller passed, whichever
 * ends first. It is made when the call starts and covers the token function, the request and the
 * reading of the answer, so the times do not add up.
 */
export function callSignal(
  signal: AbortSignal | null | undefined,
  timeoutMs: number,
): AbortSignal | undefined {
  checkTimeout(timeoutMs);
  const deadline = timeoutMs === 0 ? undefined : AbortSignal.timeout(timeoutMs);
  if (signal && deadline) return AbortSignal.any([signal, deadline]);
  return signal ?? deadline;
}

/**
 * The init a `pre` middleware returned, with what every call has put back: the deadline and the signal
 * of the caller (combined with one the middleware set), and the manual redirect, unless the middleware
 * chose a `redirect` itself.
 */
export function keepCallGuards(own: RequestInit, returned: RequestInit): RequestInit {
  const signals = [own.signal, returned.signal].filter(
    (signal, index, all): signal is AbortSignal =>
      signal !== null && signal !== undefined && all.indexOf(signal) === index,
  );
  const signal = signals.length > 1 ? AbortSignal.any(signals) : signals[0];
  return {
    ...returned,
    // a middleware can replace a header (its own `Authorization` wins) but cannot lose one by returning an init without it
    headers: mergeHeaders(headersToRecord(own.headers), headersToRecord(returned.headers)),
    redirect: returned.redirect ?? "manual",
    ...(signal === undefined ? {} : { signal }),
  };
}

/** As `new Headers(...)` reads them: names compared without regard to case, the values of a repeated name joined with ", ". */
function headersToRecord(headers: HeadersInit | undefined): Record<string, string> {
  const joined = new Map<string, [string, string]>();
  for (const [name, value] of headerEntries(headers)) {
    const key = name.toLowerCase();
    const known = joined.get(key);
    joined.set(key, [
      known?.[0] ?? name,
      known === undefined ? String(value) : `${known[1]}, ${String(value)}`,
    ]);
  }
  return Object.fromEntries(joined.values());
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

// a token: printable ASCII only (a bearer token is base64url, a JWT or an opaque ASCII string)
const TOKEN = /^[\x20-\x7e]+$/;

/** Refuses a bearer token that is not printable ASCII, without showing it. */
export function checkToken(token: unknown): void {
  if (typeof token !== "string" || !TOKEN.test(token)) {
    throw new TypeError(
      "the bearer token must be a non-empty string of printable ASCII characters (no line break, no other control character); the value is not shown",
    );
  }
}

const HEADER_NAME = /^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$/;
// a header value: visible ASCII, space, tab and the Latin-1 range; no line break or other control character
const HEADER_VALUE = /^[\t\x20-\x7e\x80-\xff]*$/;

// headers the platform's `fetch` drops without a word (`Host`, `Content-Length` of a GET) or fails on with an unclear
// message; measured on Node 24. `Connection: close` works and is allowed. Not applied to a `fetch` of the caller's own.
const PLATFORM_HEADERS = new Set([
  "host",
  "content-length",
  "transfer-encoding",
  "keep-alive",
  "upgrade",
  "expect",
]);

/** Refuses a header name or value `fetch` would reject, without showing the value (it may be a secret). */
export function checkHeader(name: string, value: unknown, platform = true): void {
  if (!HEADER_NAME.test(name)) {
    throw new TypeError(`'${name.replace(/[^\x20-\x7e]/g, "?")}' is not a valid header name`);
  }
  if (platform && PLATFORM_HEADERS.has(name.toLowerCase())) {
    throw new TypeError(
      `the header '${name}' cannot be set: the platform's fetch ignores it or fails on it, and the client sets it itself`,
    );
  }
  if (typeof value !== "string" || !HEADER_VALUE.test(value)) {
    throw new TypeError(
      `the value of the header '${name}' is not a string of printable characters (no line break or other control character); the value is not shown`,
    );
  }
}

export function checkHeaders(headers: HeaderValues, platform = true): void {
  for (const [name, value] of headerEntries(headers)) {
    checkHeader(name, value, platform);
  }
}

/** The pairs of any headers value; an object that is none of `Headers`, an array of pairs or a plain object is refused. */
function headerEntries(headers: HeaderValues): [string, unknown][] {
  if (headers === undefined) return [];
  if (headers instanceof Headers) return [...headers.entries()];
  if (Array.isArray(headers)) return headers;
  const proto: unknown = Object.getPrototypeOf(headers);
  if (typeof headers !== "object" || (proto !== Object.prototype && proto !== null)) {
    throw new TypeError(
      "the headers must be a Headers object, an array of [name, value] pairs or a plain object",
    );
  }
  return Object.entries(headers);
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
  fetchApi?: unknown;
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
      checkToken(accessToken);
    }
  }
  if (parameters.headers !== undefined) {
    if (typeof parameters.headers !== "object" || parameters.headers === null) {
      throw new TypeError("headers must be an object of header names and values");
    }
    checkHeaders(parameters.headers as Record<string, string>, parameters.fetchApi === undefined);
  }
}

function basicCredentials(username: string, password: string): string {
  const bytes = new TextEncoder().encode(`${username}:${password}`);
  return btoa(String.fromCharCode(...bytes));
}

/**
 * Waits for the work, or for the signal of the call: the token function cannot be cancelled, the wait
 * can. The function is not called for a call that is over already, and a rejection that comes after
 * the call ended is handled here, never left unhandled.
 */
function untilDone<T>(work: () => Promise<T> | T, signal: AbortSignal | undefined): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    if (signal?.aborted === true) {
      reject(signal.reason as Error);
      return;
    }
    const onAbort = (): void => {
      reject(signal?.reason as Error);
    };
    signal?.addEventListener("abort", onAbort, { once: true });
    new Promise<T>((done) => {
      done(work());
    })
      .then(resolve, reject)
      .finally(() => {
        signal?.removeEventListener("abort", onAbort);
      });
  });
}

/**
 * Adds the `Authorization` header of the configuration's `username` and `password` (basic) or
 * `accessToken` (bearer), unless the request already has one. Runs after the per-call overrides,
 * so that an override of `headers` does not drop the authentication. The headers of the request are
 * checked here too (a value with a line break is refused without being shown). A token function has
 * the deadline and the cancellation of the call: one that does not answer in time ends the call.
 */
export async function withAuthentication(
  headers: HeaderValues,
  credentials: Credentials,
  signal?: AbortSignal,
): Promise<HeadersInit | undefined> {
  checkConfiguration(credentials);
  checkHeaders(headers, false); // the headers of the platform are checked in the one place that knows the fetch
  const { username, password, accessToken } = credentials;
  if (hasHeader(headers, "Authorization")) {
    return headers;
  }
  if (username !== undefined && password !== undefined) {
    return withHeader(headers, "Authorization", `Basic ${basicCredentials(username, password)}`);
  }
  if (accessToken !== undefined) {
    const token: unknown = await untilDone(accessToken, signal);
    checkToken(token);
    if (typeof token !== "string") throw new TypeError("unreachable: checkToken refused it");
    return withHeader(headers, "Authorization", `Bearer ${token}`);
  }
  return headers;
}

/**
 * The `Content-Type` of a body is the one the body has, whatever a default header, a header of one call or
 * a middleware says. A multipart body (`FormData`) and a form (`URLSearchParams`) get theirs (with the
 * boundary) from `fetch`: one configured for every call (`application/json`) would replace it and the
 * body would have no boundary. A body that is a string is JSON (the only text this client writes): a
 * `Content-Type` that says something else (`text/plain`, a form type) would label it wrongly, so such a
 * call is refused by the name of the header, before anything is sent.
 */
export function withoutContentTypeForForm(
  headers: HeaderValues,
  body: unknown,
): HeadersInit | undefined {
  if (
    (typeof FormData !== "undefined" && body instanceof FormData) ||
    (typeof URLSearchParams !== "undefined" && body instanceof URLSearchParams)
  ) {
    return withoutHeader(headers, "Content-Type");
  }
  if (typeof body === "string" && hasHeader(headers, "Content-Type")) {
    const given = headerEntries(headers).find(
      ([name]) => name.toLowerCase() === "content-type",
    )?.[1];
    if (
      typeof given === "string" &&
      !/^application\/(?:[\w.+-]+\+)?json[ \t]*(?:;.*)?$/i.test(given)
    ) {
      throw new RangeError(
        "the 'Content-Type' header says something other than JSON, but the body is JSON: nothing was sent",
      );
    }
  }
  return headers;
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
      // a name or a text with a lone surrogate would be stored as U+FFFD by the engine: `a\ud800` as a
      // variable name would address another variable
      assertWellFormed(key, "a field name in the body");
      if (typeof written === "string")
        assertWellFormed(written, `the text at '${key}' in the body`);
      // Date.prototype.toJSON has already run when the replacer sees the value: read the original
      const original = this[key];
      if (isDate(original)) {
        return formatDate(original);
      }
      // an object with its own toJSON (dayjs, Luxon, moment, Temporal): an ISO date-time in the engine's form, or a refusal
      if (
        typeof original === "object" &&
        original !== null &&
        typeof (original as { toJSON?: unknown }).toJSON === "function"
      ) {
        if (written === null) {
          throw new RangeError(
            `cannot send the object at '${key}': its toJSON gave null (an invalid date?)`,
          );
        }
        if (typeof written === "string" && DATE_TIME_START.test(written)) {
          if (!ISO_DATE_TIME.test(written)) {
            throw new RangeError(
              `cannot send the date-time at '${key}': it is not in a form the engine takes (an ISO date-time with a zone offset or Z, a four-digit year, no zone name)`,
            );
          }
          return formatDate(parseEngineDate(written));
        }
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

/** A query value, also each one of a list: a `Date` in the engine's form, NaN and Infinity refused, as in {@link jsonBody}. */
export function queryValue(value: unknown): string {
  if (isDate(value)) {
    return formatDate(value);
  }
  if (typeof value === "number" && !Number.isFinite(value)) {
    throw new RangeError(`cannot send ${String(value)} as a query parameter`);
  }
  const text = String(value);
  assertWellFormed(text, "a query parameter");
  return text;
}

/** A text of a form field (`formParams.append`): a lone surrogate is refused as everywhere else. */
export function formText(name: string, value: unknown): unknown {
  if (typeof value === "string") assertWellFormed(value, `the form field '${name}'`);
  return value;
}

/**
 * A lone surrogate (half of a pair: `"\ud800"`) cannot be written as UTF-8: `encodeURIComponent` throws on
 * it, `JSON.stringify` writes an escape the engine reads as U+FFFD, a form or a `Blob` writes U+FFFD
 * itself. A name that ends in one (`a\ud800`) would address another variable. It is refused before
 * anything is sent; the text itself is not shown.
 */
export function assertWellFormed(text: string, where: string): void {
  for (let index = 0; index < text.length; index++) {
    const unit = text.charCodeAt(index);
    if (unit >= 0xd800 && unit <= 0xdbff) {
      const next = text.charCodeAt(index + 1);
      if (next >= 0xdc00 && next <= 0xdfff) {
        index++;
        continue;
      }
      throw new RangeError(
        `${where} holds a lone surrogate (U+${unit.toString(16).toUpperCase()} at index ${index}), which cannot be sent as UTF-8`,
      );
    }
    if (unit >= 0xdc00 && unit <= 0xdfff) {
      throw new RangeError(
        `${where} holds a lone surrogate (U+${unit.toString(16).toUpperCase()} at index ${index}), which cannot be sent as UTF-8`,
      );
    }
  }
}

/**
 * A value of a path parameter. `.` and `..` (and the empty string) would be resolved by the URL
 * parser: `DELETE /process-instance/1/variables/..` becomes `DELETE /process-instance/1/`, which
 * deletes the instance. They are refused; every other character is percent-encoded and stays in its
 * one segment.
 */
export function pathParameter(name: string, value: unknown): string {
  const text = String(value);
  assertWellFormed(text, `the path parameter '${name}'`);
  if (text === "" || text === "." || text === "..") {
    throw new RangeError(
      `the path parameter '${name}' must not be empty, '.' or '..': the URL would address another resource`,
    );
  }
  return encodeURIComponent(text);
}

function reasonOf(error: unknown): string {
  if (!(error instanceof Error)) return String(error);
  const code = (error as { code?: unknown }).code;
  const own = error.message !== "" ? error.message : typeof code === "string" ? code : "";
  const nested =
    error instanceof AggregateError
      ? error.errors.map((inner: unknown) => reasonOf(inner)).filter((text) => text !== "")
      : [];
  const parts = [own, ...nested].filter((text) => text !== "");
  return parts.length > 0 ? parts.join("; ") : error.name;
}

/**
 * What `FetchError` says: the method, the path (no query, no user info) and the reason. The reason
 * is the message of the cause, or its `code`, or the reasons of the several causes the platform
 * wraps (`localhost` is tried on IPv4 and IPv6: connection refused twice).
 */
export function describeFailure(url: string, init: RequestInit, error: Error): string {
  let path = "the engine";
  try {
    path = new URL(url).pathname;
  } catch {
    // an unparseable URL is not shown: it may hold credentials
  }
  const cause = error.cause === undefined ? "" : ` (${reasonOf(error.cause)})`;
  return `${init.method ?? "GET"} ${path} failed: ${error.name}: ${error.message}${cause}`;
}

/** The headers of a call: the configured ones and those of the operation, names compared without regard to case; the operation's win. */
export function mergeHeaders(
  configured: Record<string, string> | undefined,
  perCall: Record<string, string> | undefined,
): Record<string, string> {
  const merged = new Map<string, [string, string]>();
  for (const source of [configured, perCall]) {
    for (const [name, value] of Object.entries(source ?? {})) {
      merged.set(name.toLowerCase(), [name, value]);
    }
  }
  return Object.fromEntries(merged.values());
}

/** What a configuration says of itself in text and JSON: no password, token or header value. */
export function redactedConfiguration(parameters: {
  basePath?: string;
  timeout?: number;
  username?: unknown;
  password?: unknown;
  accessToken?: unknown;
  headers?: Record<string, string>;
}): Record<string, unknown> {
  return {
    basePath: parameters.basePath,
    timeout: parameters.timeout,
    basic:
      parameters.username === undefined && parameters.password === undefined
        ? undefined
        : "[redacted]",
    bearerToken: parameters.accessToken === undefined ? undefined : "[redacted]",
    headers: parameters.headers === undefined ? undefined : Object.keys(parameters.headers),
  };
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
 * Whether the name holds what the engine takes for an RFC 2047 encoded word: at the start of the name or
 * after ASCII white space, up to the first `?=` (the text may hold a `?`, not ASCII white space; U+00A0 and
 * U+3000 are not white space to the engine). The engine decodes
 * the charsets its Java runtime knows, which are more than `TextDecoder` knows (UTF-32, IBM037,
 * x-MacRoman), so the charset is not looked at: a word with an unknown one, which the engine would leave
 * alone, is refused as well. A word in the middle of a token (`a=?UTF-8?Q?b?=`) or with a space inside is
 * left alone by the engine and accepted.
 */
function holdsEncodedWord(name: string): boolean {
  return /(?:^|[ \t\n\v\f\r])=\?[^?\t\n\v\f\r ]+\?[qb]\?[^\t\n\v\f\r ]*?\?=/i.test(name);
}

/**
 * A file name arrives at the engine unchanged or is refused. Inner spaces, umlauts, other Unicode and
 * single quotes arrive as they are. A control character cannot be written into the part header and a
 * double quote is written as `%22` by `FormData`, so the engine would store another name: both are refused.
 */
function checkFileName(field: string, name: string): void {
  // the engine cuts a leading or trailing space off, decodes an encoded word (`=?UTF-8?Q?a=20b?=`) and
  // makes a blank name empty: such a name would be stored as another name
  if (name !== name.replace(/^ +| +$/g, "")) {
    throw new RangeError(
      `'${field}': the file name starts or ends with a space, which the engine would cut off`,
    );
  }
  if (holdsEncodedWord(name)) {
    throw new RangeError(
      `'${field}': the file name holds an encoded word (=?charset?Q?...?=), which the engine can decode into another name`,
    );
  }
  if (/[\ud800-\udbff](?![\udc00-\udfff])|(?<![\ud800-\udbff])[\udc00-\udfff]/.test(name)) {
    throw new RangeError(
      `'${field}': the file name holds a lone surrogate, which would be sent as U+FFFD`,
    );
  }
  if (Array.from(name).some((char) => char.charCodeAt(0) < 0x20 || char.charCodeAt(0) === 0x7f)) {
    throw new RangeError(`'${field}': the file name contains a control character`);
  }
  if (name.includes('"')) {
    throw new RangeError(
      `'${field}': the file name contains a double quote, which a multipart form cannot carry unchanged (it would arrive as %22)`,
    );
  }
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
    checkFileName(field, name);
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
    checkFileName(field, name);
    if (typeof content === "string") assertWellFormed(content, `the content of '${field}'`);
    form.append(field, new Blob([content as BlobPart]), name);
    return;
  }
  throw new TypeError(`'${field}' must be a File or { name, content }, not ${typeof value}`);
}

/** A required parameter that was left out: null, undefined or an empty string (a `0` or `false` is a value). */
export function missing(value: unknown): boolean {
  return value === null || value === undefined || value === "";
}

function describeValue(value: unknown): string {
  if (value === null) return "null";
  if (Array.isArray(value)) return "an array";
  return typeof value === "object" ? "an object" : `a ${typeof value}`;
}

/**
 * A request (the parameters of an operation, a model in a request body) holds only fields that exist: a
 * field the operation or the model does not know (a misspelled `assigneee`, a `processDefinitionkey`
 * inside a query) would otherwise vanish without a trace and the engine would act on the rest of the
 * request: no filter, or a query that matches everything. The compiler finds that only in an object
 * literal. The error names the field and the operation or model, never the value. A field whose value is
 * `undefined` is the same as a field left out and passes, as it does for the generated type. Only own
 * enumerable fields count: methods and getters of a class are not fields.
 */
export function checkKnownKeys(
  value: unknown,
  known: readonly string[],
  what: string,
  kind: "operation" | "model" | "options",
): void {
  if (value === null || value === undefined) return;
  if (typeof value !== "object" || Array.isArray(value)) {
    throw new TypeError(`${what}: expected an object, got ${describeValue(value)}`);
  }
  for (const key of Object.keys(value)) {
    if (!known.includes(key) && (value as Record<string, unknown>)[key] !== undefined) {
      throw new RangeError(
        kind === "options"
          ? `'${key}' is not an option of ${what} (a misspelled option would be dropped silently, a bearer token among them)`
          : `'${key}' is not a field of ${kind === "operation" ? `the request of ${what}` : `the model ${what}`}; nothing was sent (a misspelled field would be dropped silently)`,
      );
    }
  }
}

/** A model in a request body: an object with known fields only (see {@link checkKnownKeys}). */
export function checkRequestModel(value: unknown, known: readonly string[], model: string): void {
  checkKnownKeys(value, known, model, "model");
}

/** The parameters of an operation: an object with the fields of the operation only (see {@link checkKnownKeys}). */
export function checkRequestParameters(
  value: unknown,
  known: readonly string[],
  operation: string,
): void {
  checkKnownKeys(value, known, operation, "operation");
}

/** A model in an answer is an object: `[]`, `["x"]`, a string or a number where one is due is unreadable. */
export function checkModel(json: unknown, model: string): void {
  if (typeof json !== "object" || json === null || Array.isArray(json)) {
    throw new TypeError(`${model}: expected an object, got ${describeValue(json)}`);
  }
}

/** A list of models in an answer (or a request) is an array. */
export function checkList<T = unknown>(value: unknown, field: string): T[] {
  if (!Array.isArray(value)) {
    throw new TypeError(`'${field}': expected an array, got ${describeValue(value)}`);
  }
  return value as T[];
}

/** A map is an object: an array, a string or a number where one is due is unreadable. */
export function checkMap(value: unknown): Record<string, unknown> {
  if (typeof value !== "object" || value === null || Array.isArray(value)) {
    throw new TypeError(`expected an object (a map), got ${describeValue(value)}`);
  }
  return value as Record<string, unknown>;
}
