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
import { Configuration, type FetchAPI } from "./generated/index.js";
import { DEFAULT_TIMEOUT_MS, checkBasePath, checkKnownKeys } from "./http.js";

/** The REST API of a default Operaton installation. */
export const DEFAULT_BASE_URL = "http://localhost:8080/engine-rest";

export interface ClientOptions {
  /** The URL of the REST API, up to and including `/engine-rest`. Default {@link DEFAULT_BASE_URL}. */
  baseUrl?: string;
  /** HTTP basic authentication. Not together with `bearerToken`. */
  basic?: { username: string; password: string };
  /** A bearer token, or a function that returns the current one for each call. Not together with `basic`. */
  bearerToken?: string | (() => string | Promise<string>);
  /** Deadline of every call in milliseconds, reading the answer included; `0` for none. Default {@link DEFAULT_TIMEOUT_MS}. */
  timeout?: number;
  /** Headers sent with every call. */
  headers?: Record<string, string>;
  /** A replacement for the global `fetch`. */
  fetch?: FetchAPI;
}

/**
 * Builds the `Configuration` that every generated API class takes:
 * `new ProcessDefinitionApi(createConfiguration({ baseUrl, basic: { username, password } }))`.
 *
 * @throws TypeError or RangeError for an option that makes no sense (an unknown one, both kinds of authentication,
 *   incomplete credentials, an empty token, a timeout that is not an integer from 0 to 2147483647,
 *   a base URL with user info, a query or a fragment or that is not an http(s) URL, a header value
 *   with a line break). The message never shows the value.
 */
export function createConfiguration(options: ClientOptions = {}): Configuration {
  // a misspelled option (`bearertoken`, `token`, `accessToken`) would leave every call without authentication
  checkKnownKeys(
    options,
    ["baseUrl", "basic", "bearerToken", "timeout", "headers", "fetch"],
    "createConfiguration",
    "options",
  );
  const baseUrl = (options.baseUrl ?? DEFAULT_BASE_URL).replace(/\/+$/, "");
  // refuses a base URL with user info, a query or a fragment, and one that is not http(s), without showing it
  checkBasePath(baseUrl);
  if (options.basic !== undefined && options.bearerToken !== undefined) {
    throw new TypeError("configure basic authentication or a bearer token, not both");
  }
  const basic: unknown = options.basic;
  if (basic !== undefined && (typeof basic !== "object" || basic === null)) {
    throw new TypeError("basic must be { username, password }");
  }
  const credentials = basic as { username?: unknown; password?: unknown } | undefined;
  if (
    credentials !== undefined &&
    (typeof credentials.username !== "string" || typeof credentials.password !== "string")
  ) {
    throw new TypeError("basic authentication needs both username and password, as strings");
  }
  const token = options.bearerToken;
  // the configuration refuses the rest (incomplete basic credentials, an empty token, a timeout the
  // platform cannot hold, a header value with a line break): the same checks for every way to build one
  return new Configuration({
    basePath: baseUrl,
    timeout: options.timeout ?? DEFAULT_TIMEOUT_MS,
    ...(options.headers === undefined ? {} : { headers: options.headers }),
    ...(options.fetch === undefined ? {} : { fetchApi: options.fetch }),
    ...(credentials === undefined
      ? {}
      : { username: credentials.username as string, password: credentials.password as string }),
    ...(token === undefined ? {} : { accessToken: token }),
  });
}
