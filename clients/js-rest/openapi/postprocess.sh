# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Run by tools/rest-client/generate.sh with the generated project's folder as the argument and the
# extension as the working directory. Plain text edits to what OpenAPI Generator 7.28.0 writes for
# typescript-fetch; each one fails unless its text is found exactly as often as stated, so that a
# generator update cannot slip past it. The hand-written code they call is src/dates.ts,
# src/errors.ts, src/http.ts and src/deployment.ts. What each edit fixes is in README.md, "Development".
set -euo pipefail
OUT="$1"
GEN="$OUT/src/generated"

mkdir -p "$GEN"
mv "$OUT/apis" "$OUT/models" "$OUT/runtime.ts" "$OUT/index.ts" "$GEN/"
# the generator's metadata and its ignore file are not part of the client
rm -rf "$OUT/.openapi-generator" "$OUT/.openapi-generator-ignore"
for leftover in "$OUT"/*; do
  [ "$leftover" = "$OUT/src" ] || { echo "postprocess: unexpected generator output: $leftover" >&2; exit 1; }
done

# replace <expected count> <old> <new> <file>...: the old text must occur exactly <expected count> times
# in all the files together
replace() {
  python3 - "$@" <<'PY'
import sys

count, old, new, *paths = sys.argv[1:]
texts = {path: open(path, encoding="utf-8").read() for path in paths}
found = sum(text.count(old) for text in texts.values())
if found != int(count):
    sys.exit(f"postprocess: expected {count} x {old!r} in {len(paths)} file(s), found {found}")
for path, text in texts.items():
    if old in text:
        with open(path, "w", encoding="utf-8") as out:
            out.write(text.replace(old, new))
PY
}

# replace_re <expected count> <pattern> <new> <file>...: as replace, for a Python regular expression
# (<new> may use \1 ...); the pattern must match exactly <expected count> times in all the files together
replace_re() {
  python3 - "$@" <<'PY'
import re
import sys

count, pattern, new, *paths = sys.argv[1:]
regex = re.compile(pattern)
texts = {path: open(path, encoding="utf-8").read() for path in paths}
found = sum(len(regex.findall(text)) for text in texts.values())
if found != int(count):
    sys.exit(f"postprocess: expected {count} x /{pattern}/ in {len(paths)} file(s), found {found}")
for path, text in texts.items():
    if regex.search(text):
        with open(path, "w", encoding="utf-8") as out:
            out.write(regex.sub(new, text))
PY
}

RUNTIME="$GEN/runtime.ts"

# the hand-written code the edits below call, and the types of the hooks they add
replace 1 'export const BASE_PATH: string = ' 'import { formatDate, parseEngineDate } from "../dates";
import { OperatonApiError, checkNotRedirected, checkVoidResponse, readBlob, readJson, readText, rememberSignal, type AnswerShape } from "../errors";
import {
    DEFAULT_TIMEOUT_MS,
    appendFilePart,
    callSignal,
    checkConfiguration,
    checkHeaders,
    describeFailure,
    jsonBody,
    keepCallGuards,
    mergeHeaders,
    missing,
    type NamedContent,
    pathParameter,
    queryValue,
    redactedConfiguration,
    withAuthentication,
    withoutContentTypeForForm,
} from "../http";

export { appendFilePart, checkVoidResponse, missing, pathParameter };
export type { NamedContent };

export const BASE_PATH: string = ' "$RUNTIME"

# configuration: a timeout; the apiKey setting is without effect (the document declares basic security only)
replace 1 '    apiKey?: string | Promise<string> | ((name: string) => string | Promise<string>); // parameter for apiKey security
' '    timeout?: number; // deadline of every call in milliseconds, 0 for none; default 30 seconds
' "$RUNTIME"
replace 1 '    get apiKey(): ((name: string) => string | Promise<string>) | undefined {
        const apiKey = this.configuration.apiKey;
        if (apiKey) {
            return typeof apiKey === '"'"'function'"'"' ? apiKey : () => apiKey;
        }
        return undefined;
    }

' '    get timeout(): number {
        return this.configuration.timeout ?? DEFAULT_TIMEOUT_MS;
    }

' "$RUNTIME"

# authentication: every operation built the basic header itself, with btoa (it refuses a password with a
# character beyond Latin-1) and without the bearer token, which no operation read; one hook in
# createFetchParams does both, as UTF-8
APIS=("$GEN"/apis/*Api.ts)
BASIC='        if (this.configuration && (this.configuration.username !== undefined || this.configuration.password !== undefined)) {
            headerParameters["Authorization"] = "Basic " + btoa((this.configuration.username || "") + ":" + (this.configuration.password || ""));
        }
'
replace 393 "$BASIC
" '' "${APIS[@]}"
replace 6 "$BASIC" '' "${APIS[@]}"
replace 1 '        const overriddenInit: RequestInit = {
            ...initParams,
            ...(await initOverrideFn({
                init: initParams,
                context,
            }))
        };
' '        const overriddenInit: RequestInit = {
            ...initParams,
            ...(await initOverrideFn({
                init: initParams,
                context,
            }))
        };
        // one deadline for the whole call (the token function, the request, the answer), with the signal of the caller
        const signal = callSignal(overriddenInit.signal, this.configuration.timeout);
        if (signal !== undefined) {
            overriddenInit.signal = signal;
        }
        // after the overrides, so that an override of the headers keeps the authentication
        try {
            overriddenInit.headers = await withAuthentication(overriddenInit.headers, {
                username: this.configuration.username,
                password: this.configuration.password,
                accessToken: this.configuration.accessToken,
            }, signal);
        } catch (e) {
            // decided by the signal of this call, not by the class of the error: a token function that
            // raised a TimeoutError of its own is not the deadline of the call
            if (signal !== undefined && signal.aborted && e === signal.reason) {
                const reason = e instanceof Error ? e : new Error(String(e));
                throw new FetchError(reason, `${context.method} ${context.path} failed: ${reason.name}: ${reason.message}`);
            }
            throw e;
        }
        overriddenInit.headers = withoutContentTypeForForm(overriddenInit.headers, overriddenInit.body);
' "$RUNTIME"

# settings that stay mutable after the construction (the parameters object, DefaultConfig.config) are checked again at each call
replace 1 '        let url = this.configuration.basePath + context.path;' '        checkConfiguration({ basePath: this.configuration.basePath, timeout: this.configuration.timeout, headers: this.configuration.headers, fetchApi: this.configuration.fetchApi });
        let url = this.configuration.basePath + context.path;' "$RUNTIME"
# after the pre middlewares: the headers are checked, and the deadline, the signal of the caller and the manual
# redirect are put back when a middleware returned an init of its own
replace 1 '        let response: Response | undefined = undefined;
        try {' '        fetchParams = { url: fetchParams.url, init: keepCallGuards(init, fetchParams.init) };
        checkHeaders(fetchParams.init.headers, this.configuration.fetchApi === undefined);
        let response: Response | undefined = undefined;
        try {' "$RUNTIME"
# a required parameter that is null, undefined or an empty string is an error before anything is sent, never an empty value
replace_re 298 "if \\(requestParameters\\['([A-Za-z0-9]+)'\\] == null\\) \\{" "if (runtime.missing(requestParameters['\\1'])) {" "${APIS[@]}"
replace_re 298 "was null or undefined when calling" "was null, undefined or empty when calling" "${APIS[@]}"

# every kind of answer is read to its end through one reader (a body that ends early is an OperatonApiError)
replace 1 '        const blob = await this.raw.blob();' '        const blob = await readBlob(this.raw);' "$RUNTIME"
replace 1 '        return await this.raw.text();' '        return await readText(this.raw);' "$RUNTIME"
# the signal of the call goes with the response: the reading of the body tells a cancellation from a cut-short answer
replace 1 '        return response;
    }

    /**
     * Create a shallow clone' '        rememberSignal(response, fetchParams.init.signal);
        return response;
    }

    /**
     * Create a shallow clone' "$RUNTIME"
# a fetch of the caller's own that followed a redirect: the write went to another URL, which is never a success
replace 1 '        for (const middleware of this.middleware) {
            if (middleware.post) {' '        await checkNotRedirected(fetchParams.url, response);
        for (const middleware of this.middleware) {
            if (middleware.post) {' "$RUNTIME"

# errors: status, body, type and message of the engine
replace 1 "throw new ResponseError(response, 'Response returned an error code');" 'throw await OperatonApiError.fromResponse(response);' "$RUNTIME"

# noImplicitOverride of the strict tsconfig: FetchError.cause overrides Error.cause
replace 1 'constructor(public cause: Error, msg?: string)' 'constructor(public override cause: Error, msg?: string)' "$RUNTIME"

# dates: the engine's one form on the way out, and no new Date(<string>) on the way in
replace 1 'export function serializeDateTime(value: Date): string {
    return value.toISOString();
}' 'export function serializeDateTime(value: Date): string {
    return formatDate(value);
}' "$RUNTIME"
replace 1 'export function parseDateTime(value: any): Date {
    return new Date(value);
}' 'export function parseDateTime(value: any): Date {
    return parseEngineDate(value);
}' "$RUNTIME"
replace 1 '    return new Date(value);
}

export function parseDateTime' '    return parseEngineDate(value);
}

export function parseDateTime' "$RUNTIME"

# configuration: the same refusals (incomplete credentials, an empty token, a timeout the platform cannot hold,
# a base URL with user info, a header value with a line break) for every way to build one
replace 1 '        const accessToken = this.configuration.accessToken;
        if (accessToken) {' '        const accessToken = this.configuration.accessToken;
        if (accessToken !== undefined) {' "$RUNTIME"

# the published declarations need no DOM lib: no WindowOrWorkerGlobalScope, no RequestCredentials
replace 1 'export type FetchAPI = WindowOrWorkerGlobalScope['"'"'fetch'"'"'];' 'export type FetchAPI = (url: string, init: RequestInit) => Promise<Response>;' "$RUNTIME"
replace 1 '    get credentials(): RequestCredentials | undefined {' "    get credentials(): 'omit' | 'same-origin' | 'include' | undefined {" "$RUNTIME"
replace 1 '    credentials?: RequestCredentials; //value for the credentials param we want to use on each request' '    credentials?: '"'"'omit'"'"' | '"'"'same-origin'"'"' | '"'"'include'"'"'; //value for the credentials param we want to use on each request' "$RUNTIME"
replace 1 'export type HTTPRequestInit = { headers?: HTTPHeaders; method: HTTPMethod; credentials?: RequestCredentials; body?: HTTPBody };' 'export type HTTPRequestInit = { headers?: HTTPHeaders; method: HTTPMethod; credentials?: '"'"'omit'"'"' | '"'"'same-origin'"'"' | '"'"'include'"'"'; body?: HTTPBody };' "$RUNTIME"

# redirects are not followed: a 3xx is an OperatonApiError (a redirect to a login page would turn a write into a
# reported success, a 301 a POST into a GET, a 307 would send the body and the headers to another host)
replace 1 '            credentials: this.configuration.credentials,
        };' '            credentials: this.configuration.credentials,
            redirect: '"'"'manual'"'"' as const,
        };' "$RUNTIME"

# one place writes a JSON body (a Date inside an untyped value in the engine's form, NaN and Infinity refused),
# one a query value, one a path parameter, one reads a JSON answer (an unreadable 2xx is an OperatonApiError)
replace 1 '          body = JSON.stringify(overriddenInit.body);' '          body = jsonBody(overriddenInit.body);' "$RUNTIME"
replace 1 '    return `${encodeURIComponent(fullKey)}=${encodeURIComponent(String(value))}`;
}' '    return `${encodeURIComponent(fullKey)}=${encodeURIComponent(queryValue(value))}`;
}' "$RUNTIME"
replace 1 '        return this.transformer(await this.raw.json());' '        return await readJson(this.raw, this.transformer, this.shape);' "$RUNTIME"
replace_re 292 "urlPath\\.replace\\('(\\{[A-Za-z-]+\\})', encodeURIComponent\\(String\\(requestParameters\\['([A-Za-z]+)'\\]\\)\\)\\)" "urlPath.replace('\\1', runtime.pathParameter('\\2', requestParameters['\\2']))" "${APIS[@]}"

# a FetchError says the method, the path and the reason; ResponseError, which no call throws, is removed
replace 1 'throw new FetchError(e, '"'"'The request failed and the interceptors did not return an alternative response'"'"');' 'throw new FetchError(e, describeFailure(fetchParams.url, fetchParams.init, e));' "$RUNTIME"
replace 1 'export class ResponseError extends Error {
    override name: "ResponseError" = "ResponseError";
    constructor(public response: Response, msg?: string) {
        super(msg);

        // restore prototype chain
        const actualProto = new.target.prototype;
        if (Object.setPrototypeOf) {
            Object.setPrototypeOf(this, actualProto);
        }
    }
}

' '// ResponseError is not here: no call throws it, an answer outside 2xx is an OperatonApiError

' "$RUNTIME"

# a calendar date (format: date) that does not exist raises, it is not an Invalid Date
replace 1 '            return new Date(NaN);
' '            throw new RangeError(`'"'"'${value}'"'"' is not a valid calendar date`);
' "$RUNTIME"

# values the document types as a bare object are any value (a string, number or boolean as well); as a query
# parameter the value is sent as it is (the generator spread it as an object, one parameter per character)
HISTORY_VARIABLE="$GEN/apis/HistoricVariableInstanceApi.ts"
replace 2 '    variableValue?: object;' '    variableValue?: any | null;' "$HISTORY_VARIABLE"
replace 2 "        if (requestParameters['variableValue'] != null) {
            for (let key of Object.keys(requestParameters['variableValue'])) {
                const value = (requestParameters['variableValue'] as any)[key];
                if (value != null) {
                    Object.defineProperty(queryParameters, key, { value, enumerable: true, writable: true, configurable: true });
                }
            }
        }
" "        if (requestParameters['variableValue'] != null) {
            queryParameters['variableValue'] = requestParameters['variableValue'];
        }
" "$HISTORY_VARIABLE"
replace 1 '    variableValue?: object;' '    variableValue?: any | null;' "$GEN/models/HistoricVariableInstanceQueryDto.ts"
replace 1 '    fieldValue?: object;' '    fieldValue?: any | null;' "$GEN/models/HistoricDetailDto.ts"
replace 1 '    value?: object;' '    value?: any | null;' "$GEN/models/HistoricDetailDto.ts"
replace 1 '    value?: object;' '    value?: any | null;' "$GEN/models/HistoricDecisionInputInstanceDto.ts"
replace 1 '    value?: object;' '    value?: any | null;' "$GEN/models/HistoricDecisionOutputInstanceDto.ts"

# the configuration does not show its password, token or header values: not in Object.keys, spread, JSON, text or inspect
replace 1 '    constructor(private configuration: ConfigurationParameters = {}) {}
' '    constructor(private configuration: ConfigurationParameters = {}) {
        checkConfiguration(configuration);
        Object.defineProperty(this, "configuration", { enumerable: false });
    }

    /** The JSON, text and inspect forms of a Configuration hold no password, token or header value. */
    toJSON(): Record<string, unknown> {
        // through the getters: the parameters may be another Configuration (DefaultConfig.config = ...)
        return redactedConfiguration({
            basePath: this.basePath,
            timeout: this.timeout,
            username: this.username,
            password: this.password,
            accessToken: this.configuration.accessToken,
            headers: this.headers,
        });
    }

    toString(): string {
        return `Configuration ${JSON.stringify(this.toJSON())}`;
    }

    [Symbol.for("nodejs.util.inspect.custom")](): string {
        return this.toString();
    }
' "$RUNTIME"

# a trailing slash of the base path would give //version
replace 1 '        return this.configuration.basePath != null ? this.configuration.basePath : BASE_PATH;' '        return (this.configuration.basePath != null ? this.configuration.basePath : BASE_PATH).replace(/\/+$/, "");' "$RUNTIME"

# headers: names compared without regard to case, the operation'"'"'s win (a configured content-type is not sent twice)
replace 1 '        const headers = Object.assign({}, this.configuration.headers, context.headers);' '        const headers = mergeHeaders(this.configuration.headers, context.headers);' "$RUNTIME"

# a 2xx answer is read in one place: decoded, parsed, checked for the shape of the result type, transformed;
# whatever fails is an OperatonApiError. The shape comes from the call of each operation
replace 1 '    constructor(public raw: Response, private transformer: ResponseTransformer<T> = (jsonValue: any) => jsonValue) {}' '    constructor(public raw: Response, private transformer: ResponseTransformer<T> = (jsonValue: any) => jsonValue, private shape?: AnswerShape) {}' "$RUNTIME"
replace_re 163 "\\(jsonValue\\) => ([A-Za-z0-9]+FromJSON)\\(jsonValue\\)\\);" "(jsonValue) => \\1(jsonValue), 'object');" "${APIS[@]}"
replace_re 73 "\\(jsonValue\\) => jsonValue\\.map\\(([A-Za-z0-9]+)\\)\\);" "(jsonValue) => jsonValue.map(\\1), 'objects');" "${APIS[@]}"
replace_re 10 "\\(jsonValue\\) => runtime\\.mapValues\\(jsonValue, ([A-Za-z0-9]+)\\)\\);" "(jsonValue) => runtime.mapValues(jsonValue, \\1), 'objectMap');" "${APIS[@]}"
replace 4 'JSONApiResponse<string>(response)' "JSONApiResponse<string>(response, undefined, 'string')" "${APIS[@]}"
python3 - "$GEN" <<'PY'
import glob
import re
import sys

# the operations without a type of their own (JSONApiResponse<any>): the shape is that of the declared result
total = 0
pattern = re.compile(
    r"(async \w+Raw\([^)]*\): Promise<runtime\.ApiResponse<)([^\n]*?)(>> \{(?:(?!\n    \}\n)[\s\S])*?)JSONApiResponse<any>\(response\)"
)


def shape(match):
    global total
    declared = match.group(2)
    if declared == "Array<string>":
        kind = "strings"
    elif declared == "object":
        kind = "object"
    elif declared == "Array<object>" or declared.startswith("Array<{"):
        kind = "objects"
    else:
        kind = None
    if kind is None:
        sys.exit(f"postprocess: unknown result type {declared!r} of an untyped JSON answer")
    total += 1
    return f"{match.group(1)}{declared}{match.group(3)}JSONApiResponse<any>(response, undefined, '{kind}')"


for path in sorted(glob.glob(f"{sys.argv[1]}/apis/*Api.ts")):
    text = open(path, encoding="utf-8").read()
    new = pattern.sub(shape, text)
    if new != text:
        open(path, "w", encoding="utf-8").write(new)
if total != 9:
    sys.exit(f"postprocess: expected 9 untyped JSON answers, found {total}")
PY

# an operation without a return value that is answered 2xx with an HTML page (a login page) is an error
replace 114 '        return new runtime.VoidApiResponse(response);' '        await runtime.checkVoidResponse(response);

        return new runtime.VoidApiResponse(response);' "${APIS[@]}"

# each value of a list parameter goes through the same query writer as a single value
replace 1 'encodeURIComponent(String(singleValue))' 'encodeURIComponent(queryValue(singleValue))' "$RUNTIME"

# uploads: a part has its file name, and a Blob without one is refused instead of sent as "blob"
replace 5 "formParams.append('data', requestParameters['data'] as any);" "runtime.appendFilePart(formParams, 'data', requestParameters['data']);" "${APIS[@]}"
replace 1 "formParams.append('content', requestParameters['content'] as any);" "runtime.appendFilePart(formParams, 'content', requestParameters['content']);" "${APIS[@]}"
replace 5 '    data?: Blob | null;' '    data?: Blob | runtime.NamedContent | null;' "${APIS[@]}"
replace 1 '    content?: Blob | null;' '    content?: Blob | runtime.NamedContent | null;' "${APIS[@]}"

# forms: the document gives the rendered and deployed forms as application/xhtml+xml, which the generator
# treats as a download (Blob); they are text, as the stack traces (text/plain) are
python3 - "$GEN" <<'PY'
import re
import sys

OPERATIONS = {
    "ProcessDefinitionApi": [
        "getDeployedStartForm", "getDeployedStartFormByKey", "getDeployedStartFormByKeyAndTenantId",
        "getRenderedStartForm", "getRenderedStartFormByKey", "getRenderedStartFormByKeyAndTenantId",
    ],
    "TaskApi": ["getDeployedForm", "getRenderedForm"],
}
for api, names in OPERATIONS.items():
    path = f"{sys.argv[1]}/apis/{api}.ts"
    text = open(path, encoding="utf-8").read()
    for name in names:
        raw = re.compile(
            rf"(async {name}Raw\([^)]*\): Promise<runtime\.ApiResponse<)runtime\.HttpFile(>> \{{[^}}]*?)"
            r"return new runtime\.BlobApiResponse\(response\);"
        )
        text, found = raw.subn(r"\1string\2return new runtime.TextApiResponse(response);", text)
        if found != 1:
            sys.exit(f"postprocess: expected 1 x {name}Raw returning a Blob in {api}, found {found}")
        wrapper = re.compile(rf"(async {name}\([^)]*\): Promise<)runtime\.HttpFile[^>]*>( \{{)")
        text, found = wrapper.subn(r"\1string>\2", text)
        if found != 1:
            sys.exit(f"postprocess: expected 1 x {name} returning a Blob in {api}, found {found}")
    open(path, "w", encoding="utf-8").write(text)
PY

# three text operations answer 204 (no content) on every engine, although the document lists only 200: a job
# without a failure, and a creation entry of the historic job log and of the historic external task log. The
# client returns undefined for them, never an error and never an empty string that looks like content
python3 - "$GEN" <<'PY'
import re
import sys

OPERATIONS = {
    "JobApi": "getStacktrace",
    "HistoricJobLogApi": "getStacktraceHistoricJobLog",
    "HistoricExternalTaskLogApi": "getErrorDetailsHistoricExternalTaskLog",
}
for api, name in OPERATIONS.items():
    path = f"{sys.argv[1]}/apis/{api}.ts"
    text = open(path, encoding="utf-8").read()
    raw = re.compile(
        rf"(async {name}Raw\([^)]*\): Promise<runtime\.ApiResponse<)string(>> \{{\n[^\n]*\n"
        r"        const response = await this\.request\(requestOptions, initOverrides\);\n)"
    )
    text, found = raw.subn(
        r"\1string | undefined\2\n"
        "        if (response.status === 204) {\n"
        "            // undocumented, but what the engine answers: there is nothing to return\n"
        "            return new runtime.VoidApiResponse(response) as unknown as runtime.ApiResponse<string | undefined>;\n"
        "        }\n",
        text,
    )
    if found != 1:
        sys.exit(f"postprocess: expected 1 x {name}Raw in {api}, found {found}")
    wrapper = re.compile(rf"(async {name}\([^)]*\): Promise<)string(> \{{)")
    text, found = wrapper.subn(r"\1string | undefined\2", text)
    if found != 1:
        sys.exit(f"postprocess: expected 1 x {name} in {api}, found {found}")
    open(path, "w", encoding="utf-8").write(text)
PY

# every source file carries the license header of the repository
HEADER='/*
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
 */'
FILES=0
while IFS= read -r -d '' file; do
  { printf '%s\n' "$HEADER"; cat "$file"; } >"$file.tmp"
  mv "$file.tmp" "$file"
  FILES=$((FILES + 1))
done < <(find "$GEN" -name '*.ts' -print0 | sort -z)
[ "$FILES" -gt 200 ] || { echo "postprocess: only $FILES generated files, expected more than 200" >&2; exit 1; }
