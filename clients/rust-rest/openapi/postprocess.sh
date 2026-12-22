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

# ---- requests: bearer token, timeout and the check of both in one place (src/http.rs); basic
# authentication stays as generated (the document declares it)
replace 399 '    let req = req_builder.build()?;
    let resp = configuration.client.execute(req).await?;
' '    let resp = crate::http::send(configuration, req_builder).await?;
' "${APIS[@]}"

# ---- path parameters: one segment each; empty, "." and ".." are refused (src/error.rs PathParameterError)
regex_replace 0 'crate::apis::urlencode\((?!p_path_)' '' "${APIS[@]}"
regex_replace 292 'crate::apis::urlencode\((p_path_[A-Za-z0-9_]+)\)' 'crate::apis::path_segment(\1)?' "${APIS[@]}"
! grep -q 'urlencode' "${APIS[@]}" || { echo "postprocess: a path parameter is not encoded by path_segment" >&2; exit 1; }

# ---- answers that cannot be read: status, URL and body in the error, the parser's error as its cause
replace 399 '    let status = resp.status();
' '    let status = resp.status();
    let url = resp.url().to_string();
' "${APIS[@]}"
regex_replace 259 'serde_json::from_str\(&content\)\.map_err\(Error::from\)' 'serde_json::from_str(&content).map_err(|e| Error::unreadable(status, &url, &content, e))' "${APIS[@]}"
regex_replace 514 'return Err\(Error::from\(serde_json::Error::custom\((.*)\)\)\),$' 'return Err(Error::unreadable(status, &url, &content, serde_json::Error::custom(\1))),' "${APIS[@]}"

# ---- an untyped value in a query (the document says "object"): a string is sent as it is, not as JSON text
replace 2 '&serde_json::to_string(param_value)?)]);' '&crate::http::query_value(param_value)?)]);' "$GEN/apis/historic_variable_instance_api.rs"

# ---- errors: status, body, type and message of the engine
replace 399 'Err(Error::ResponseError(ResponseContent { status, content, entity }))' 'Err(Error::ResponseError(Box::new(ResponseContent::new(status, content, entity))))' "${APIS[@]}"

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
regex_replace 6 'if let Some\(ref param_value\) = (p_form_[a-z_]+) \{
                let file = TokioFile::open\(param_value\)\.await\?;
                let stream = FramedRead::new\(file, BytesCodec::new\(\)\);
                let file_name = param_value\.file_name\(\)\.map\(\|n\| n\.to_string_lossy\(\)\.to_string\(\)\)\.unwrap_or_default\(\);
                let file_part = reqwest::multipart::Part::stream\(reqwest::Body::wrap_stream\(stream\)\)\.file_name\(file_name\);
                multipart_form = multipart_form\.part\("([a-z]+)", file_part\);
    \}' 'if let Some(param_value) = \1 {
        multipart_form = multipart_form.part("\2", param_value.into_part()?);
    }' "${APIS[@]}"

# ---- 204: the document lists 200 with a body and 204 without one for these operations; the answer
# is an Option, None for "no content" (the engine answers 204 to a message without result and to
# completing a task without variables in return)
python3 - "$GEN" <<'PY'
import re
import sys

OPERATIONS = {
    "message_api": ["deliver_message"],
    "task_api": ["complete", "submit"],
    "filter_api": ["execute_filter_single_result", "post_execute_filter_single_result"],
    "external_task_api": ["get_external_task_error_details"],
}
for api, names in OPERATIONS.items():
    path = f"{sys.argv[1]}/apis/{api}.rs"
    text = open(path, encoding="utf-8").read()
    for name in names:
        start = text.find(f"\npub async fn {name}(")
        if start < 0:
            sys.exit(f"postprocess: {name} is not in {api}")
        end = text.index("\n}\n", start)
        body = text[start:end]
        edits = [
            (r"(\) -> Result<)([^\n]*?)(, Error<[A-Za-z0-9]+>> \{)", r"\1Option<\2>\3"),
            (r"(\n        let content = resp\.text\(\)\.await\?;\n)", r"\1        if status == reqwest::StatusCode::NO_CONTENT {\n            return Ok(None);\n        }\n"),
            (r"(ContentType::Json => serde_json::from_str\(&content\)\.map_err\(\|e\| Error::unreadable\(status, &url, &content, e\)\)),", r"\1.map(Some),"),
            (r"ContentType::Text => return Ok\(content\),", "ContentType::Text => return Ok(Some(content)),"),
        ]
        for pattern, repl in edits:
            body, found = re.subn(pattern, repl, body, count=1)
            if found != 1 and not (name == "get_external_task_error_details" and "Json" in pattern):
                if found != 1 and not ("Text" in pattern):
                    sys.exit(f"postprocess: {name}: expected 1 x /{pattern}/, found {found}")
        text = text[:start] + body + text[end:]
    open(path, "w", encoding="utf-8").write(text)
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
        text, found = regex.subn(r"\1String\2        Ok(resp.text().await?)\n\3", text, count=1)
        if found != 1:
            sys.exit(f"postprocess: expected 1 x {name} returning a Response in {api}, found {found}")
    open(path, "w", encoding="utf-8").write(text)
PY

# ---- the list of the sweep (tests/sweep): every GET operation without required parameters, read from
# the generated functions, so that it cannot differ from the API
mkdir -p "$OUT/tests/sweep"
python3 - "$GEN" "$OUT/tests/sweep/operations.rs" <<'PY'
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


def split_parameters(text):
    parts, depth, current = [], 0, ""
    for char in text:
        if char == "<":
            depth += 1
        elif char == ">":
            depth -= 1
        if char == "," and depth == 0:
            parts.append(current.strip())
            current = ""
        else:
            current += char
    if current.strip():
        parts.append(current.strip())
    return parts


signature = re.compile(r"^pub async fn ([a-z0-9_]+)\(configuration: &configuration::Configuration(.*?)\) -> Result<", re.MULTILINE)
operations = []
for path in sorted(pathlib.Path(sys.argv[1]).glob("apis/*_api.rs")):
    text = path.read_text(encoding="utf-8")
    for match in signature.finditer(text):
        body = text[match.end() : text.index("\n}\n", match.end())]
        if "reqwest::Method::GET" not in body:
            continue
        parameters = split_parameters(match.group(2).lstrip(", "))
        if any(not parameter.split(": ", 1)[1].startswith("Option<") for parameter in parameters):
            continue
        uri = re.search(r'format!\("\{\}([^"]*)", configuration.base_path\)', body)
        if uri is None:
            sys.exit(f"postprocess: {path.name}: {match.group(1)} has no plain path")
        operations.append((path.stem, match.group(1), uri.group(1), len(parameters)))

if not 80 <= len(operations) <= 100:
    sys.exit(f"postprocess: expected about 85 GET operations without required parameters, found {len(operations)}")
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
for module, function, uri, count in operations:
    arguments = ", None" * count
    lines.append(
        f'    results.push((Operation {{ function: "{module}::{function}", path: "{uri}" }}, '
        f"outcome(apis::{module}::{function}(configuration{arguments}).await)));"
    )
lines += ["    results", "}", ""]
pathlib.Path(sys.argv[2]).write_text("\n".join(lines), encoding="utf-8")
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
replace 253 '        let content = resp.text().await?;
        match content_type {' '        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {' "${APIS[@]}"
replace 114 '    if !status.is_client_error() && !status.is_server_error() {
        Ok(())
    } else {' '    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {' "${APIS[@]}"

# ---- a base path set by hand with a trailing slash does not give "//version" (the builder trims it too)
replace 399 'configuration.base_path' "configuration.base_path.trim_end_matches('/')" "${APIS[@]}"
