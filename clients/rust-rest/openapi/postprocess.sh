# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
#
# Run by tools/rest-client/generate.sh with the generated project's folder as the argument and the
# extension as the working directory. Plain text edits to what OpenAPI Generator 7.28.0 writes for
# rust (library reqwest, async); each one fails unless its text is found exactly as often as stated,
# so that a generator update cannot slip past it. The hand-written code they call is in src/dates.rs,
# src/error.rs, src/http.rs, src/upload.rs and src/configuration.rs. What each edit fixes is in
# README.md, "Development". The templates in openapi/templates/ replace the generated configuration,
# error type and license header.
OUT="$1"
GEN="$OUT/src/output"

# the generated crate becomes the module `output` of the hand-written crate: only sources are kept
mkdir -p "$GEN"
mv "$OUT/src/apis" "$OUT/src/models" "$GEN/"
mv "$OUT/src/lib.rs" "$GEN/mod.rs"
for leftover in "$OUT"/* "$OUT"/.[!.]*; do
  case "$leftover" in
    "$OUT/src" | "$OUT/Cargo.toml" | "$OUT/README.md" | "$OUT/git_push.sh" | "$OUT/.gitignore" | "$OUT/.travis.yml" | "$OUT/.openapi-generator" | "$OUT/.openapi-generator-ignore") ;;
    *) echo "postprocess: unexpected generator output: $leftover" >&2; exit 1 ;;
  esac
done
rm -rf "$OUT/Cargo.toml" "$OUT/README.md" "$OUT/git_push.sh" "$OUT/.gitignore" "$OUT/.travis.yml" "$OUT/.openapi-generator" "$OUT/.openapi-generator-ignore"
[ "$(ls "$OUT/src")" = "output" ] || { echo "postprocess: unexpected generator output in src/" >&2; exit 1; }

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

# regex_replace <expected count> <pattern> <replacement> <file>...: as replace, with a regular expression
# (Python syntax, multi-line) and a replacement that may use \1, \2, ...
regex_replace() {
  python3 - "$@" <<'PY'
import re
import sys

count, pattern, repl, *paths = sys.argv[1:]
regex = re.compile(pattern, re.MULTILINE)
texts = {path: open(path, encoding="utf-8").read() for path in paths}
found = sum(len(regex.findall(text)) for text in texts.values())
if found != int(count):
    sys.exit(f"postprocess: expected {count} x /{pattern}/ in {len(paths)} file(s), found {found}")
for path, text in texts.items():
    new = regex.sub(lambda m: m.expand(repl), text)
    if new != text:
        with open(path, "w", encoding="utf-8") as out:
            out.write(new)
PY
}

APIS=("$GEN"/apis/*_api.rs)
[ "${#APIS[@]}" -eq 52 ] || { echo "postprocess: expected 52 api files, found ${#APIS[@]}" >&2; exit 1; }
MODEL_FILES=()
for f in "$GEN"/models/*.rs; do [ "$(basename "$f")" = mod.rs ] || MODEL_FILES+=("$f"); done
[ "${#MODEL_FILES[@]}" -eq 209 ] || { echo "postprocess: expected 209 model files, found ${#MODEL_FILES[@]}" >&2; exit 1; }

# ---- requests: basic authentication, bearer token and timeout in one place (src/http.rs)
replace 399 '    let req = req_builder.build()?;
    let resp = configuration.client.execute(req).await?;
' '    let resp = crate::http::send(configuration, req_builder).await?;
' "${APIS[@]}"
replace 399 '    if let Some(ref auth_conf) = configuration.basic_auth {
        req_builder = req_builder.basic_auth(auth_conf.0.to_owned(), auth_conf.1.to_owned());
    };
' '' "${APIS[@]}"

# ---- path parameters: one segment each; empty, "." and ".." are refused (src/error.rs PathParameterError)
regex_replace 0 'crate::apis::urlencode\((?!params\.)' '' "${APIS[@]}"
regex_replace 292 'crate::apis::urlencode\(params\.([A-Za-z0-9_]+)\)' 'crate::apis::path_segment(&params.\1)?' "${APIS[@]}"
! grep -q 'urlencode' "${APIS[@]}" || { echo "postprocess: a path parameter is not encoded by path_segment" >&2; exit 1; }

# ---- required query parameters: an empty string is refused (src/error.rs QueryParameterError);
# the six required ones are 5 strings and the integer resourceType, whose text is never empty
regex_replace 6 '^    req_builder = req_builder\.query\(&\[\("([A-Za-z]+)", &params\.((?:r#)?[a-z0-9_]+)\.to_string\(\)\)\]\);' '    req_builder = req_builder.query(&[("\1", &crate::apis::required_query("\1", params.\2.to_string())?)]);' "${APIS[@]}"

# ---- answers that cannot be read: status, URL and body in the error, the parser's error as its cause
replace 399 '    let status = resp.status();
' '    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
' "${APIS[@]}"
regex_replace 259 'serde_json::from_str\(&content\)\.map_err\(Error::from\)' 'serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e))' "${APIS[@]}"
regex_replace 514 'return Err\(Error::from\(serde_json::Error::custom\((.*)\)\)\),$' 'return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(\1))),' "${APIS[@]}"

# ---- an untyped value in a query (the document says "object"): a string is sent as it is, not as JSON text
replace 2 '&serde_json::to_string(param_value)?)]);' '&crate::http::query_value(param_value)?)]);' "$GEN/apis/historic_variable_instance_api.rs"

# ---- errors: every answer outside 2xx is read in one place (src/http.rs): status, headers, the
# part of the body that arrives, the read error as the cause; its typed body is the variant of the
# error enum that the document names for exactly this status (never chosen by trial)
regex_replace 399 '        let content = resp\.text\(\)\.await\?;
        let entity: Option<[A-Za-z0-9]+> = serde_json::from_str\(&content\)\.ok\(\);
        Err\(Error::ResponseError\(ResponseContent \{ status, content, entity \}\)\)' '        Err(crate::http::error_response(resp).await)' "${APIS[@]}"
python3 - "$GEN" <<'PY'
import glob
import re
import sys

enums = 0
variants = 0
for path in sorted(glob.glob(f"{sys.argv[1]}/apis/*_api.rs")):
    text = open(path, encoding="utf-8").read()
    out = []
    for match in re.finditer(r"pub enum ([A-Za-z0-9]+Error) \{\n((?:    [A-Za-z0-9]+\(.*\),\n)+)\}\n", text):
        name = match.group(1)
        arms, seen = [], set()
        for variant in re.finditer(r"^    (Status([0-9]+))\((.*)\),$", match.group(2), re.M):
            if variant.group(2) in seen:
                sys.exit(f"postprocess: {name}: status {variant.group(2)} twice")
            seen.add(variant.group(2))
            arms.append(f"            {variant.group(2)} => crate::http::parse_model(body).ok().map(Self::{variant.group(1)}),")
        if "    UnknownValue(serde_json::Value),\n" not in match.group(2):
            sys.exit(f"postprocess: {name}: no UnknownValue variant")
        enums += 1
        variants += len(arms)
        out.append(
            f"\nimpl crate::error::ErrorEntity for {name} {{\n"
            "    fn from_status(status: u16, body: &str) -> Option<Self> {\n"
            "        match status {\n" + "\n".join(arms) + "\n"
            "            _ => None,\n        }\n    }\n}\n"
        )
    open(path, "w", encoding="utf-8").write(text + "".join(out))
if (enums, variants) != (399, 1255):
    sys.exit(f"postprocess: expected 399 error enums with 1255 status variants, found {enums} and {variants}")
PY

# ---- dates, query and form: the engine's one form, three fraction digits, offset without a colon
replace 109 '&param_value.to_rfc3339()' '&crate::dates::format_date(param_value)?' "${APIS[@]}"
replace 1 'multipart_form.text("deployment-activation-time", param_value.to_string())' 'multipart_form.text("deployment-activation-time", crate::dates::format_date(&param_value)?)' "${APIS[@]}"

# ---- dates, body and answers: serde with the engine's form (it reads +0200, +02:00, Z, 0 to 9 digits)
DOUBLE='#\[serde\(rename = "([^"]+)", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none"\)\]
    pub ([A-Za-z0-9_#]+): Option<Option<chrono::DateTime<chrono::FixedOffset>>>,'
regex_replace 120 "$DOUBLE" '#[serde(rename = "\1", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub \2: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,' "${MODEL_FILES[@]}"
replace 1 '    #[serde(rename = "data-collection-start-date", skip_serializing_if = "Option::is_none")]
    pub data_collection_start_date: Option<chrono::DateTime<chrono::FixedOffset>>,' '    #[serde(rename = "data-collection-start-date", default, with = "crate::dates::option", skip_serializing_if = "Option::is_none")]
    pub data_collection_start_date: Option<chrono::DateTime<chrono::FixedOffset>>,' "${MODEL_FILES[@]}"
# no other date-time is left on its default serde form
python3 - "$GEN" <<'PY'
import re
import sys
import pathlib

root = pathlib.Path(sys.argv[1])
fields = 0
for path in sorted(root.glob("models/*.rs")):
    lines = path.read_text(encoding="utf-8").splitlines()
    for number, line in enumerate(lines):
        if "chrono::DateTime" in line:
            fields += 1
            if "crate::dates::" not in lines[number - 1]:
                sys.exit(f"postprocess: {path}:{number + 1}: a date-time field with the default serde form")
if fields != 121:
    sys.exit(f"postprocess: expected 121 date-time fields in the models, found {fields}")
for path in sorted(root.glob("apis/*.rs")):
    text = path.read_text(encoding="utf-8")
    for bad in ("to_rfc3339", "to_rfc2822", "to_string()` for dates"):
        if bad in text:
            sys.exit(f"postprocess: {path}: still has {bad}")
PY

# ---- unknown enum values: kept as text instead of failing the whole answer (so no Copy)
regex_replace 54 '#\[derive\(Clone, Copy, (Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize\)\]
pub enum [A-Za-z0-9_]+ \{
(?:    #\[serde\(rename = "[^"\n]*"\)\]
    [A-Za-z0-9_]+,
)+)\}' '#[derive(Clone, \1    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}' "${MODEL_FILES[@]}"
python3 - "$GEN" <<'PY'
import pathlib
import sys

for path in sorted(pathlib.Path(sys.argv[1]).glob("models/*.rs")):
    text = path.read_text(encoding="utf-8")
    if text.count("pub enum ") != text.count("    Unknown(String),"):
        sys.exit(f"postprocess: {path}: an enum without the Unknown variant")
PY

# ---- uploads: a file with its name, from a file or from memory (src/upload.rs)
replace 6 'use tokio::fs::File as TokioFile;
use tokio_util::codec::{BytesCodec, FramedRead};
' '' "${APIS[@]}"
replace 6 'Option<std::path::PathBuf>' 'Option<crate::upload::Upload>' "${APIS[@]}"
regex_replace 6 'if let Some\(ref param_value\) = params\.([a-z_]+) \{
                let file = TokioFile::open\(param_value\)\.await\?;
                let stream = FramedRead::new\(file, BytesCodec::new\(\)\);
                let file_name = param_value\.file_name\(\)\.map\(\|n\| n\.to_string_lossy\(\)\.to_string\(\)\)\.unwrap_or_default\(\);
                let file_part = reqwest::multipart::Part::stream\(reqwest::Body::wrap_stream\(stream\)\)\.file_name\(file_name\);
                multipart_form = multipart_form\.part\("([a-z]+)", file_part\);
    \}' 'if let Some(param_value) = params.\1 {
        multipart_form = multipart_form.part("\2", param_value.into_part()?);
    }' "${APIS[@]}"

# ---- 204: for these operations the document lists 200 with a body and 204 without one, or (the
# three marked "undocumented") only 200, while every engine minor answers 204 to a job without a
# failure, a job log of a creation entry and an external task log of a creation entry. The answer
# is an Option, None for "no content": never an error, never an empty string that looks like content
python3 - "$GEN" <<'PY'
import sys

# api module: [(function, the success arm of text/plain is `return Ok(content)`)]
OPERATIONS = {
    "message_api": [("deliver_message", False)],
    "task_api": [("complete", False), ("submit", False)],
    "filter_api": [("execute_filter_single_result", False), ("post_execute_filter_single_result", False)],
    "external_task_api": [("get_external_task_error_details", True)],
    "job_api": [("get_stacktrace", True)],  # undocumented 204
    "historic_job_log_api": [("get_stacktrace_historic_job_log", True)],  # undocumented 204
    "historic_external_task_log_api": [("get_error_details_historic_external_task_log", True)],  # undocumented 204
}


def edit(body, name, old, new, count=1):
    found = body.count(old)
    if found != count:
        sys.exit(f"postprocess: {name}: expected {count} x {old!r}, found {found}")
    return body.replace(old, new)


done = 0
for api, operations in OPERATIONS.items():
    path = f"{sys.argv[1]}/apis/{api}.rs"
    text = open(path, encoding="utf-8").read()
    for name, text_ok in operations:
        start = text.find(f"\npub async fn {name}(")
        if start < 0:
            sys.exit(f"postprocess: {name} is not in {api}")
        end = text.index("\n}\n", start)
        body = text[start:end]
        error = body.split("Error<", 1)[1].split(">", 1)[0]
        body = edit(body, name, f", Error<{error}>> {{", f", Error<{error}>> {{", 1)
        head, tail = body.split(") -> Result<", 1)
        result, rest = tail.split(f", Error<{error}>>", 1)
        body = head + ") -> Result<Option<" + result + ">, Error<" + error + ">>" + rest
        body = edit(body, name, "    if !status.is_client_error() && !status.is_server_error() {\n        let content =",
                    "    if !status.is_client_error() && !status.is_server_error() {\n        if status == reqwest::StatusCode::NO_CONTENT {\n            return Ok(None);\n        }\n        let content =")
        body = edit(body, name, "ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)),",
                    "ContentType::Json => serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e)).map(Some),")
        body = edit(body, name, "ContentType::Text => return Ok(content),", "ContentType::Text => return Ok(Some(content)),", 1 if text_ok else 0)
        text = text[:start] + body + text[end:]
        done += 1
    open(path, "w", encoding="utf-8").write(text)
if done != 9:
    sys.exit(f"postprocess: expected 9 operations with an optional answer, found {done}")
PY

# ---- 204 of the nine diagram operations (document: 200 with an image next to 204 without one): the
# result is an Option<reqwest::Response> like the other 204 operations, None for "no content"
python3 - "$GEN" <<'PY'
import sys

OPERATIONS = {
    "decision_definition_api": [
        "get_decision_definition_diagram", "get_decision_definition_diagram_by_key",
        "get_decision_definition_diagram_by_key_and_tenant",
    ],
    "decision_requirements_definition_api": [
        "get_decision_requirements_definition_diagram_by_id", "get_decision_requirements_definition_diagram_by_key",
        "get_decision_requirements_definition_diagram_by_key_and_tenant_id",
    ],
    "process_definition_api": [
        "get_process_definition_diagram", "get_process_definition_diagram_by_key",
        "get_process_definition_diagram_by_key_and_tenant_id",
    ],
}
done = 0
for api, names in OPERATIONS.items():
    path = f"{sys.argv[1]}/apis/{api}.rs"
    text = open(path, encoding="utf-8").read()
    for name in names:
        start = text.find(f"\npub async fn {name}(")
        if start < 0:
            sys.exit(f"postprocess: {name} is not in {api}")
        end = text.index("\n}\n", start)
        body = text[start:end]
        for old, new in [
            (") -> Result<reqwest::Response, Error<", ") -> Result<Option<reqwest::Response>, Error<"),
            ("        Ok(resp)\n", "        if status == reqwest::StatusCode::NO_CONTENT {\n            return Ok(None);\n        }\n        Ok(Some(resp))\n"),
        ]:
            if body.count(old) != 1:
                sys.exit(f"postprocess: {name}: expected 1 x {old!r}, found {body.count(old)}")
            body = body.replace(old, new)
        text = text[:start] + body + text[end:]
        done += 1
    open(path, "w", encoding="utf-8").write(text)
if done != 9:
    sys.exit(f"postprocess: expected 9 diagram operations, found {done}")
PY

# ---- forms: the document gives the rendered and deployed forms as application/xhtml+xml, which the
# generator treats as a download; they are text, as the stack traces (text/plain) are
python3 - "$GEN" <<'PY'
import re
import sys

OPERATIONS = {
    "process_definition_api": [
        "get_deployed_start_form", "get_deployed_start_form_by_key", "get_deployed_start_form_by_key_and_tenant_id",
        "get_rendered_start_form", "get_rendered_start_form_by_key", "get_rendered_start_form_by_key_and_tenant_id",
    ],
    "task_api": ["get_deployed_form", "get_rendered_form"],
}
for api, names in OPERATIONS.items():
    path = f"{sys.argv[1]}/apis/{api}.rs"
    text = open(path, encoding="utf-8").read()
    for name in names:
        regex = re.compile(
            rf"(pub async fn {name}\([^)]*\) -> Result<)reqwest::Response(, Error<[A-Za-z0-9]+>> \{{.*?)"
            r"        Ok\(resp\)\n(.*?\n\}\n)",
            re.DOTALL,
        )
        text, found = regex.subn(r"\1String\2        Ok(crate::http::read_text(resp, status, &url).await?)\n\3", text, count=1)
        if found != 1:
            sys.exit(f"postprocess: expected 1 x {name} returning a Response in {api}, found {found}")
    open(path, "w", encoding="utf-8").write(text)
PY

# ---- the lists of the tests, read from the generated functions, so that they cannot differ from the
# API: the sweep (every GET operation without required parameters, tests/sweep) and the path
# parameter table (every operation with a path parameter, called with "", "." and "..",
# tests/paths)
mkdir -p "$OUT/tests/sweep" "$OUT/tests/paths"
python3 - "$GEN" "$OUT/tests/sweep/operations.rs" "$OUT/tests/paths/operations.rs" <<'PY'
import pathlib
import re
import sys

HEADER = """// Copyright 2026 the Operaton Extensions contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.
"""


signature = re.compile(
    r"^pub async fn ([a-z0-9_]+)\(configuration: &configuration::Configuration(, params: ([A-Za-z0-9]+))?\) -> Result<",
    re.MULTILINE,
)
get, paths = [], []
required_of = {}
for path in sorted(pathlib.Path(sys.argv[1]).glob("apis/*_api.rs")):
    text = path.read_text(encoding="utf-8")
    for match in signature.finditer(text):
        function, params = match.group(1), match.group(3)
        body = text[match.end() : text.index("\n}\n", match.end())]
        fields = []
        if params:
            struct = re.search(r"pub struct " + params + r" \{\n(.*?)\n\}\n", text, re.S)
            if struct is None:
                sys.exit(f"postprocess: {path.name}: {params} not found")
            fields = re.findall(r"^    pub ((?:r#)?[a-z0-9_]+): (.+?),?$", struct.group(1), re.M)
        uri = re.search(r'format!\("\{\}([^"]*)"', body)
        if uri is None:
            sys.exit(f"postprocess: {path.name}: {function} has no plain path")
        if "reqwest::Method::GET" in body and all(kind.startswith("Option<") for _, kind in fields):
            get.append((path.stem, function, uri.group(1), params))
        segments = re.findall(r"path_segment\(&params\.([a-z0-9_]+)\)", body)
        if segments:
            for field, kind in fields:
                if field in segments and kind != "String":
                    sys.exit(f"postprocess: {path.name}: the path parameter {field} of {function} is {kind}")
            paths.append((path.stem, function, params, segments))
            required_of[params] = [(name, kind) for name, kind in fields if not kind.startswith("Option<")]

if not 80 <= len(get) <= 100:
    sys.exit(f"postprocess: expected about 85 GET operations without required parameters, found {len(get)}")
if sum(len(segments) for *_, segments in paths) != 292:
    sys.exit("postprocess: expected 292 path parameters in the operations")

lines = [
    HEADER,
    "//! Generated by `openapi/postprocess.sh`: every `GET` operation of the API without required parameters,",
    "//! called with no optional parameter. Do not edit.",
    "",
    "#![allow(deprecated)]",
    "",
    "use operaton_rest_client::{apis, Configuration, Error};",
    "",
    "/// What a call answered: nothing to report, or the HTTP status (when there was one) and the error.",
    "pub type Outcome = Result<(), (Option<u16>, String)>;",
    "",
    "/// One operation of the sweep.",
    "pub struct Operation {",
    "    /// Module and function of the generated code.",
    "    pub function: &'static str,",
    "    /// The path of the operation.",
    "    pub path: &'static str,",
    "}",
    "",
    "fn outcome<T, E>(result: Result<T, Error<E>>) -> Outcome {",
    "    result.map(|_| ()).map_err(|error| (error.status().map(|status| status.as_u16()), error.to_string()))",
    "}",
    "",
    "/// Calls every operation of the list once and returns what each answered.",
    "pub async fn call_all(configuration: &Configuration) -> Vec<(Operation, Outcome)> {",
    "    let mut results = Vec::new();",
]
for module, function, uri, params in get:
    argument = f", apis::{module}::{params}::default()" if params else ""
    lines.append(
        f'    results.push((Operation {{ function: "{module}::{function}", path: "{uri}" }}, '
        f"outcome(apis::{module}::{function}(configuration{argument}).await)));"
    )
lines += ["    results", "}", ""]
pathlib.Path(sys.argv[2]).write_text("\n".join(lines), encoding="utf-8")

lines = [
    HEADER,
    "//! Generated by `openapi/postprocess.sh`: every operation with a path parameter, called with one",
    "//! path parameter set to the value given and the others valid. Do not edit.",
    "",
    "#![allow(deprecated, clippy::all)]",
    "",
    "use operaton_rest_client::{apis, Configuration, Error};",
    "",
    "/// One call: the operation, the path parameter that was set, and what the call answered.",
    "pub struct Call {",
    "    /// Module and function of the generated code.",
    "    pub function: &'static str,",
    "    /// The field of the parameters that held the value.",
    "    pub field: &'static str,",
    "    /// True when the call was refused before anything was sent, as a path parameter error.",
    "    pub refused: bool,",
    "}",
    "",
    "fn refused<T, E>(result: Result<T, Error<E>>) -> bool {",
    "    matches!(result, Err(Error::PathParameter(_)))",
    "}",
    "",
    "/// Calls every operation with a path parameter once per path parameter, with `value` in it.",
    "pub async fn call_all(configuration: &Configuration, value: &str) -> Vec<Call> {",
    "    let mut calls = Vec::new();",
]
for module, function, params, segments in paths:
    for field in segments:
        lines.append("    {")
        arguments = ", ".join(
            ("value" if name == field else '"x"') + ".to_owned()" if kind == "String" else "0"
            for name, kind in required_of[params]
        )
        lines.append(f"        let params = apis::{module}::{params}::new({arguments});")
        lines.append(
            f'        calls.push(Call {{ function: "{module}::{function}", field: "{field}", '
            f"refused: refused(apis::{module}::{function}(configuration, params).await) }});"
        )
        lines.append("    }")
lines += ["    calls", "}", ""]
pathlib.Path(sys.argv[3]).write_text("\n".join(lines), encoding="utf-8")
PY

# ---- the operations whose answer may be "no content" (tests/no_content): derived from the document,
# so that an operation that a later document gives a 204 next to its 200 cannot keep a result type
# that has no room for "nothing". Every operation that the document gives both a 2xx with a body and
# a 204 must return an Option in the generated code (the three that every engine minor answers with
# 204 without documenting it are in the list above); the test calls each of them with a stub that
# answers 204
mkdir -p "$OUT/tests/no_content"
python3 - "$GEN" "$OUT/../openapi.json" "$OUT/tests/no_content/operations.rs" <<'PY'
import json
import pathlib
import re
import sys

document = json.load(open(sys.argv[2], encoding="utf-8"))
documented = set()
for item in document["paths"].values():
    for method, operation in item.items():
        if method not in ("get", "post", "put", "delete"):
            continue
        codes = operation["responses"]
        if "204" in codes and any(c.startswith("2") and c != "204" for c in codes):
            documented.add(re.sub(r"(?<!^)(?=[A-Z])", "_", operation["operationId"]).lower())

signature = re.compile(
    r"^pub async fn ([a-z0-9_]+)\(configuration: &configuration::Configuration(, params: ([A-Za-z0-9]+))?\) -> Result<(Option<)?",
    re.MULTILINE,
)
optional, found = [], set()
for path in sorted(pathlib.Path(sys.argv[1]).glob("apis/*_api.rs")):
    text = path.read_text(encoding="utf-8")
    for match in signature.finditer(text):
        function, params, is_option = match.group(1), match.group(3), match.group(4)
        found.add(function)
        if not is_option:
            continue
        fields = []
        if params:
            struct = re.search(r"pub struct " + params + r" \{\n(.*?)\n\}\n", text, re.S)
            fields = re.findall(r"^    pub ((?:r#)?[a-z0-9_]+): (.+?),?$", struct.group(1), re.M)
        required = [kind for _, kind in fields if not kind.startswith("Option<")]
        optional.append((path.stem, function, params, required))
missing = documented - found
if missing:
    sys.exit(f"postprocess: documented 204 operations that are not generated: {sorted(missing)}")
without_option = documented - {function for _, function, _, _ in optional}
if without_option:
    sys.exit(f"postprocess: operations with a 200 and a 204 whose result is not an Option: {sorted(without_option)}")
if len(optional) != 18 or len(documented) != 15:
    sys.exit(f"postprocess: expected 15 documented and 18 optional results, found {len(documented)} and {len(optional)}")
header = open(f"{sys.argv[1]}/apis/mod.rs", encoding="utf-8").read().split("\n\n", 1)[0]
lines = [
    header,
    "",
    "//! Generated by `openapi/postprocess.sh`: every operation whose answer may be no content (the 15 that the",
    "//! document gives a 204 next to a 2xx with a body, and the three that every engine answers with 204",
    "//! without saying so), called with a stub that answers 204. Do not edit.",
    "",
    "#![allow(deprecated, clippy::all)]",
    "",
    "use operaton_rest_client::{apis, Configuration};",
    "",
    "/// The operations that answered `Ok(None)` and those that did not.",
    "pub async fn call_all(configuration: &Configuration) -> Vec<(&'static str, bool)> {",
    "    let mut results = Vec::new();",
]
for module, function, params, required in optional:
    arguments = ""
    if params:
        if required:
            args = ", ".join('"x".to_owned()' if kind == "String" else "0" for kind in required)
            arguments = f", apis::{module}::{params}::new({args})"
        else:
            arguments = f", apis::{module}::{params}::default()"
    lines.append(
        f'    results.push(("{module}::{function}", matches!(apis::{module}::{function}(configuration{arguments}).await, Ok(None))));'
    )
lines += ["    results", "}", ""]
pathlib.Path(sys.argv[3]).write_text("\n".join(lines), encoding="utf-8")
PY

# ---- models that carry a password do not show it in their Debug form: every field whose name
# contains "password" is printed as [REDACTED] (the set of models is asserted)
python3 - "$GEN" <<'PY'
import glob
import os
import re
import sys

found = {}
for path in sorted(glob.glob(f"{sys.argv[1]}/models/*.rs")):
    if os.path.basename(path) == "mod.rs":
        continue
    text = open(path, encoding="utf-8").read()
    for struct in re.finditer(r"pub struct (\w+) \{(.*?)\n\}\n", text, re.S):
        fields = re.findall(r"^    pub (\w+): ", struct.group(2), re.M)
        if any("password" in field.lower() for field in fields):
            found[path] = (struct.group(1), fields)
expected = {"basic_user_credentials_dto", "password_policy_request_dto", "user_credentials_dto"}
actual = {os.path.basename(path)[:-3] for path in found}
if actual != expected:
    sys.exit(f"postprocess: models with a password field: expected {sorted(expected)}, found {sorted(actual)}")
for path, (name, fields) in found.items():
    text = open(path, encoding="utf-8").read()
    derive = re.search(r"#\[derive\(([^)]*)\)\]\npub struct " + name + " ", text)
    if derive is None or "Debug" not in derive.group(1):
        sys.exit(f"postprocess: {path}: no derive(Debug) before {name}")
    without = ", ".join(d for d in (x.strip() for x in derive.group(1).split(",")) if d != "Debug")
    text = text.replace(derive.group(0), f"#[derive({without})]\npub struct {name} ", 1)
    lines = []
    for field in fields:
        if "password" in field.lower():
            lines.append(f'            .field("{field}", &self.{field}.as_ref().map(|_| "[REDACTED]"))')
        else:
            lines.append(f'            .field("{field}", &self.{field})')
    text += (
        f"\nimpl std::fmt::Debug for {name} {{\n"
        "    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {\n"
        f'        f.debug_struct("{name}")\n' + "\n".join(lines) + "\n            .finish()\n    }\n}\n"
    )
    open(path, "w", encoding="utf-8").write(text)
PY

# ---- a 2xx answer is read strictly (not UTF-8 or another charset: unreadable) and an operation
# without a return value that is answered with HTML is an error (a login page)
replace 259 '        let content = resp.text().await?;
        match content_type {' '        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {' "${APIS[@]}"
replace 114 '    if !status.is_client_error() && !status.is_server_error() {
        Ok(())
    } else {' '    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {' "${APIS[@]}"

# ---- an operation that returns a model reads an object: a JSON array ("[]", "["x"]") would be read
# by a derived struct as a sequence of its fields, so it is refused wherever a model is due, at the
# top and nested (`http::parse_model`, src/strict.rs)
python3 - "$GEN" <<'PY'
import glob
import re
import sys

found = 0
for path in sorted(glob.glob(sys.argv[1] + "/apis/*_api.rs")):
    text = open(path, encoding="utf-8").read()
    parts = re.split(r"(?m)^(?=pub async fn )", text)
    for index, part in enumerate(parts):
        if re.match(r"pub async fn [a-z0-9_]+\([^\n]*\) -> Result<(Option<)?models::", part):
            count = part.count("serde_json::from_str(&content)")
            if count != 1:
                sys.exit(f"postprocess: {path}: expected one JSON read in a model operation, found {count}")
            parts[index] = part.replace("serde_json::from_str(&content)", "crate::http::parse_model(&content)")
            found += 1
    open(path, "w", encoding="utf-8").write("".join(parts))
if found != 163:
    sys.exit(f"postprocess: expected 163 operations that return a model, found {found}")
PY

# ---- the same for the answers that are lists, maps or untyped values (96 reads): every JSON answer
# is read by `http::parse_model`, which also refuses an array where a nested model is due
replace 96 'serde_json::from_str(&content)' 'crate::http::parse_model(&content)' "${APIS[@]}"

# ---- the headers of an unreadable answer are in its error
replace 773 'Error::unreadable(status, &url, &content,' 'Error::unreadable(status, &url, &headers, &content,' "${APIS[@]}"

# ---- the parameters of an operation: a struct without a required parameter implements `Default`
# (`GetTasksParams { assignee: Some(a), ..Default::default() }`); a struct with a required parameter
# (a path parameter, or a required query parameter) does not, so that a required value cannot be
# left out by accident: it has `new(required...)` and is written
# `CompleteParams { complete_task_dto: Some(d), ..CompleteParams::new(id) }`.
python3 - "$GEN" <<'PY'
import glob
import re
import sys

counts = {"default": 0, "new": 0, "required": 0}
pattern = re.compile(r"#\[derive\(Clone, Debug\)\]\n(pub struct (\w+Params) \{\n(.*?)\n\}\n)", re.S)


def rewrite(path):
    def edit(match):
        struct, name, body = match.group(1), match.group(2), match.group(3)
        fields = re.findall(r"^    pub ((?:r#)?[a-z0-9_]+): (.+?),?$", body, re.M)
        required = [(f, k) for f, k in fields if not k.startswith("Option<")]
        for _, kind in required:
            if kind not in ("String", "i32"):
                sys.exit(f"postprocess: {path}: the required parameter of {name} has the unexpected type {kind}")
        counts["required"] += len(required)
        if not required:
            counts["default"] += 1
            return "#[derive(Clone, Debug, Default)]\n" + struct
        counts["new"] += 1
        arguments = ", ".join(f"{f}: {k}" for f, k in required)
        optional = [f"{f}: None" for f, k in fields if k.startswith("Option<")]
        init = ", ".join([f for f, _ in required] + optional)
        return (
            "#[derive(Clone, Debug)]\n" + struct
            + f"\nimpl {name} {{\n"
            + "    /// The parameters with the required ones given and every optional one unset.\n"
            + f"    pub fn new({arguments}) -> Self {{\n        Self {{ {init} }}\n    }}\n}}\n"
        )

    text = open(path, encoding="utf-8").read()
    open(path, "w", encoding="utf-8").write(pattern.sub(edit, text))


for path in sorted(glob.glob(sys.argv[1] + "/apis/*_api.rs")):
    rewrite(path)
if (counts["default"], counts["new"], counts["required"]) != (145, 238, 298):
    sys.exit(f"postprocess: expected 145 parameter structs with Default and 238 with new() over 298 required parameters, found {counts}")
PY

# ---- models/mod.rs has no template of its own for the header (CODE-2): it gets the one of the
# other files
HEADER_LINES=13
! grep -q 'Licensed under' "$GEN/models/mod.rs" || { echo "postprocess: models/mod.rs has a header: remove this step" >&2; exit 1; }
[ "$(head -n "$HEADER_LINES" "$GEN/apis/mod.rs" | grep -c '^//')" -eq "$HEADER_LINES" ] || { echo "postprocess: the header of apis/mod.rs is not $HEADER_LINES comment lines" >&2; exit 1; }
{ head -n "$HEADER_LINES" "$GEN/apis/mod.rs"; echo; cat "$GEN/models/mod.rs"; } > "$GEN/models/mod.rs.new"
mv "$GEN/models/mod.rs.new" "$GEN/models/mod.rs"
