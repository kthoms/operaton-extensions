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
import { OperatonApiError, readJson } from "../errors";
import {
    DEFAULT_TIMEOUT_MS,
    appendFilePart,
    checkConfiguration,
    checkTimeout,
    describeFailure,
    jsonBody,
    type NamedContent,
    pathParameter,
    queryValue,
    withAuthentication,
    withoutContentTypeForForm,
    withTimeout,
} from "../http";

export { appendFilePart, pathParameter };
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
        // after the overrides, so that an override of the headers keeps the authentication
        checkTimeout(this.configuration.timeout);
        overriddenInit.headers = await withAuthentication(overriddenInit.headers, {
            username: this.configuration.username,
            password: this.configuration.password,
            accessToken: this.configuration.accessToken,
        }, this.configuration.timeout);
        overriddenInit.headers = withoutContentTypeForForm(overriddenInit.headers, overriddenInit.body);
' "$RUNTIME"

# timeout: also covers reading the answer, and combines with the signal of the caller
replace 1 'response = await (this.configuration.fetchApi || fetch)(fetchParams.url, fetchParams.init);' 'response = await (this.configuration.fetchApi || fetch)(fetchParams.url, withTimeout(fetchParams.init, this.configuration.timeout));' "$RUNTIME"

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
replace 1 '    constructor(private configuration: ConfigurationParameters = {}) {}
' '    constructor(private configuration: ConfigurationParameters = {}) {
        checkConfiguration(configuration);
    }
' "$RUNTIME"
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
replace 1 '        return this.transformer(await this.raw.json());' '        return this.transformer(await readJson(this.raw));' "$RUNTIME"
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
