# Copyright 2026 the Operaton Extensions contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#
# Run by tools/rest-client/generate.sh with the generated project's folder as the argument and the
# extension as the working directory. Plain text edits to what OpenAPI Generator 7.28.0 writes for
# csharp (library httpclient); each one fails unless its text is found exactly as often as stated, so
# that a generator update cannot slip past it. The hand-written code they call is in
# src/Kthoms.Operaton.RestClient/*.cs. What each edit fixes is in README.md, "Development".
OUT="$1"
PROJECT="$OUT/src/Kthoms.Operaton.RestClient"
GEN="$PROJECT/output"

# the generated sources go to their own folder, "output"; the project file, the solution, the README, the
# CI and git scripts of the generator and its metadata are not part of the client
mkdir -p "$GEN"
mv "$PROJECT/Api" "$PROJECT/Client" "$PROJECT/Model" "$GEN/"
rm -rf "$OUT/.openapi-generator" "$OUT/.openapi-generator-ignore" "$OUT/.gitignore" "$OUT/api" \
  "$OUT/README.md" "$OUT/appveyor.yml" "$OUT/git_push.sh" "$OUT/Kthoms.Operaton.RestClient.sln" \
  "$PROJECT/Kthoms.Operaton.RestClient.csproj"
for leftover in "$OUT"/* "$OUT"/.[!.]* "$PROJECT"/*; do
  [ -e "$leftover" ] || continue
  case "$leftover" in "$OUT/src" | "$GEN" | "$PROJECT") ;; *) echo "postprocess: unexpected generator output: $leftover" >&2; exit 1 ;; esac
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

# replace_re <expected count> <regular expression> <new> <file>...: as replace, for text that varies
replace_re() {
  python3 - "$@" <<'PY'
import re
import sys

count, pattern, new, *paths = sys.argv[1:]
regex = re.compile(pattern, re.DOTALL)
found = 0
for path in paths:
    text = open(path, encoding="utf-8").read()
    text, n = regex.subn(lambda _m: new, text)
    found += n
    if n:
        with open(path, "w", encoding="utf-8") as out:
            out.write(text)
if found != int(count):
    sys.exit(f"postprocess: expected {count} x /{pattern}/ in {len(paths)} file(s), found {found}")
PY
}

CLIENT="$GEN/Client"
APIS=("$GEN"/Api/*Api.cs)
MODELS=("$GEN"/Model/*.cs)

# names: the generator escapes the properties "version" and "configuration" as reserved words (VarVersion,
# VarConfiguration); they are named as in the engine's API
replace_re 44 '\bVarVersion\b' 'Version' "${MODELS[@]}"
replace_re 33 '\bvarVersion\b' 'version' "${MODELS[@]}"
replace_re 12 '\bVarConfiguration\b' 'Configuration' "${MODELS[@]}"
replace_re 9 '\bvarConfiguration\b' 'configuration' "${MODELS[@]}"

# retries: Polly's policy was a static setting that turned an exception into a "successful" empty answer; the
# client has no retries (a handler of the caller's HttpClient does them), and so no Polly dependency
rm "$CLIENT/RetryConfiguration.cs"
replace 1 'using Polly;
' '' "$CLIENT/ApiClient.cs"
replace 1 '                HttpResponseMessage response;
                if (RetryConfiguration.AsyncRetryPolicy != null)
                {
                    var policy = RetryConfiguration.AsyncRetryPolicy;
                    var policyResult = await policy
                        .ExecuteAndCaptureAsync(() => _httpClient.SendAsync(req, finalToken))
                        .ConfigureAwait(false);
                    response = (policyResult.Outcome == OutcomeType.Successful) ?
                        policyResult.Result : new HttpResponseMessage()
                        {
                            ReasonPhrase = policyResult.FinalException.ToString(),
                            RequestMessage = req
                        };
                }
                else
                {
                    response = await _httpClient.SendAsync(req, finalToken).ConfigureAwait(false);
                }
' '                HttpResponseMessage response = await _httpClient.SendAsync(req, finalToken).ConfigureAwait(false);
' "$CLIENT/ApiClient.cs"

# json: the settings of the client (dates, date-like strings, enums, nulls) are in OperatonJson, for the calls,
# for the answers and for the ToJson of the models
replace_re 2 'new JsonSerializerSettings\s*\{[^;]*?OverrideSpecifiedNames = false\s*\}\s*\}\s*\};' 'OperatonJson.CreateSettings();' "$CLIENT/ApiClient.cs"
replace 209 'Newtonsoft.Json.JsonConvert.SerializeObject(this, Newtonsoft.Json.Formatting.Indented)' 'Newtonsoft.Json.JsonConvert.SerializeObject(this, Newtonsoft.Json.Formatting.Indented, Kthoms.Operaton.RestClient.OperatonJson.CreateSettings())' "${MODELS[@]}"
replace 2 'Newtonsoft.Json.JsonConvert.SerializeObject(obj)' 'Newtonsoft.Json.JsonConvert.SerializeObject(obj, Kthoms.Operaton.RestClient.OperatonJson.CreateSettings())' "$CLIENT/ClientUtils.cs"

# enums: an unknown value of an answer reads as null (as 0 for a required one) instead of failing the whole answer
replace 54 '[JsonConverter(typeof(StringEnumConverter))]' '[JsonConverter(typeof(Kthoms.Operaton.RestClient.OperatonEnumConverter))]' "${MODELS[@]}"

# dates: every date-time in a query parameter and in a form field goes through the one formatter
replace 1 'return dateTime.ToString((configuration ?? GlobalConfiguration.Instance).DateTimeFormat);' 'return Kthoms.Operaton.RestClient.OperatonDates.Format(dateTime);' "$CLIENT/ClientUtils.cs"
replace 1 'return dateTimeOffset.ToString((configuration ?? GlobalConfiguration.Instance).DateTimeFormat);' 'return Kthoms.Operaton.RestClient.OperatonDates.Format(dateTimeOffset);' "$CLIENT/ClientUtils.cs"

# errors: status, body, type and message of the engine; an answer that cannot be read keeps its status
replace_re 1 'public static readonly ExceptionFactory DefaultExceptionFactory = \(methodName, response\) =>\s*\{.*?return null;\s*\};' 'public static readonly ExceptionFactory DefaultExceptionFactory = (methodName, response) =>
            Kthoms.Operaton.RestClient.OperatonApiException.FromResponse(methodName, response);' "$CLIENT/Configuration.cs"
replace 1 '            catch (Exception e)
            {
                throw new ApiException(500, e.Message);
            }' '            catch (Exception e)
            {
                throw await Kthoms.Operaton.RestClient.OperatonApiException.UnreadableAsync(response, type, e).ConfigureAwait(false);
            }' "$CLIENT/ApiClient.cs"

# answers (rules 17, 25, 26, 30): a 2xx answer is read in one place, strictly: bytes are decoded with the charset of the answer
# (UTF-8 without one; an unknown charset or an invalid byte is an error, not a replacement character), a result that is
# empty or null for an operation with a result is an error, valid JSON that does not fit the type is an error, and a web page
# (text/html) for an operation without a result is an error (a login page: the engine never answers HTML there)
replace 1 '            // at this point, it must be a model (json)
            try
            {
                return JsonConvert.DeserializeObject(await response.Content.ReadAsStringAsync().ConfigureAwait(false), type, _serializerSettings);
            }
            catch (Exception e)
            {
                throw await Kthoms.Operaton.RestClient.OperatonApiException.UnreadableAsync(response, type, e).ConfigureAwait(false);
            }' '            // a model, a list, a map, a text or an untyped value (json): read strictly, see OperatonJson.ReadAsync
            return await Kthoms.Operaton.RestClient.OperatonJson.ReadAsync(response, type, _serializerSettings).ConfigureAwait(false);' "$CLIENT/ApiClient.cs"
replace 1 '            if (type == typeof(string) || type.Name.StartsWith("System.Nullable")) // return primitive type
            {
                return Convert.ChangeType(await response.Content.ReadAsStringAsync().ConfigureAwait(false), type);
            }

' '' "$CLIENT/ApiClient.cs"
replace 1 '            if (type.Name.StartsWith("System.Nullable`1[[System.DateTime")) // return a datetime object
            {
                return DateTime.Parse(await response.Content.ReadAsStringAsync().ConfigureAwait(false), null, System.Globalization.DateTimeStyles.RoundtripKind);
            }

' '' "$CLIENT/ApiClient.cs"
replace 1 '            if (type == typeof(byte[])) // return byte array' '            if (type == typeof(object) && Kthoms.Operaton.RestClient.OperatonJson.IsWebPage(response))
            {
                throw await Kthoms.Operaton.RestClient.OperatonApiException.UnreadableAsync(response, type, new InvalidOperationException("the answer is a web page (text/html) where the engine answers none, a login page or a proxy")).ConfigureAwait(false);
            }

            if (type == typeof(byte[])) // return byte array' "$CLIENT/ApiClient.cs"
# the raw text of an answer (also of an error) is decoded tolerantly: it is never dropped
replace 1 '            string rawContent = await response.Content.ReadAsStringAsync().ConfigureAwait(false);' '            string rawContent = await Kthoms.Operaton.RestClient.OperatonJson.ReadLenientAsync(response).ConfigureAwait(false);' "$CLIENT/ApiClient.cs"

# the answer is read in full under the deadline and the cancellation of the call, and what was read of a body that is cut short is kept
# (the status of an error survives it, the read error is the cause); an HttpClient of the caller's own that follows redirects
# (it cannot be inspected) is detected after the call: the answer's URL differs from the request's, and that is the API error
replace 1 '                HttpResponseMessage response = await _httpClient.SendAsync(req, finalToken).ConfigureAwait(false);' '                // the handler of an HttpClient that follows redirects changes the RequestUri of the request itself: remember the one asked for
                var requestedUri = req.RequestUri;
                HttpResponseMessage response = await _httpClient.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, finalToken).ConfigureAwait(false);
                await Kthoms.Operaton.RestClient.OperatonJson.BufferAsync(response, requestedUri, finalToken).ConfigureAwait(false);' "$CLIENT/ApiClient.cs"

replace 1 '            return transformed;
        }' '            Kthoms.Operaton.RestClient.OperatonJson.CarryReadError(response, transformed);
            return transformed;
        }' "$CLIENT/ApiClient.cs"

# settings without an effect are removed (a setting that does nothing is a trap): the API keys (the engine has none), the date format
# (dates are always written in the engine's form), the folder for downloads as streams (downloads are FileParameter) and the server
# list of the document (the base URL is the one setting). Every removal is counted.
python3 - "$CLIENT" <<'PY'
import re
import sys

client = sys.argv[1]


def read(name):
    return open(f"{client}/{name}", encoding="utf-8").read()


def write(name, text):
    open(f"{client}/{name}", "w", encoding="utf-8").write(text)


def remove_members(text, signature, expected):
    """Removes the members whose declaration line matches, with their doc comments and attributes, and their body."""
    lines = text.split("\n")
    regex = re.compile(signature)
    found = 0
    i = 0
    while i < len(lines):
        if not regex.match(lines[i]):
            i += 1
            continue
        start = i
        while start > 0 and lines[start - 1].strip().startswith(("///", "[")):
            start -= 1
        end = i
        if "{ get; }" not in lines[i] and not lines[i].rstrip().endswith(";"):
            depth, seen = 0, False
            for j in range(i, len(lines)):
                depth += lines[j].count("{") - lines[j].count("}")
                seen = seen or "{" in lines[j]
                if seen and depth == 0:
                    end = j
                    break
        # the blank line after the member goes with it
        if end + 1 < len(lines) and lines[end + 1].strip() == "":
            end += 1
        del lines[start:end + 1]
        found += 1
        i = start
    if found != expected:
        sys.exit(f"postprocess: expected {expected} x /{signature}/, found {found}")
    return "\n".join(lines)


def remove_lines(text, pattern, expected):
    lines = text.split("\n")
    kept = [line for line in lines if not re.search(pattern, line)]
    if len(lines) - len(kept) != expected:
        sys.exit(f"postprocess: expected {expected} line(s) /{pattern}/, found {len(lines) - len(kept)}")
    return "\n".join(kept)


def remove_statement(text, start_pattern, expected):
    """Removes a statement that starts on a line and ends on the first line `};` at the same indentation."""
    lines = text.split("\n")
    found = 0
    i = 0
    while i < len(lines):
        m = re.match(start_pattern, lines[i])
        if not m:
            i += 1
            continue
        indent = re.match(r" *", lines[i]).group(0)
        end = next(j for j in range(i, len(lines)) if lines[j] == indent + "};")
        del lines[i:end + 1]
        found += 1
    if found != expected:
        sys.exit(f"postprocess: expected {expected} x /{start_pattern}/, found {found}")
    return "\n".join(lines)


text = read("Configuration.cs")
for signature, count in [
    (r" +private IDictionary<string, string> _apiKey;", 1),
    (r" +private IDictionary<string, string> _apiKeyPrefix;", 1),
    (r" +private string _dateTimeFormat = ", 1),
    (r" +private string _tempFolderPath = ", 1),
    (r" +private IList<IReadOnlyDictionary<string, object>> _servers;", 1),
    (r" +private IReadOnlyDictionary<string, List<IReadOnlyDictionary<string, object>>> _operationServers;", 1),
    (r" +public virtual IDictionary<string, string> ApiKeyPrefix\s*$", 1),
    (r" +public virtual IDictionary<string, string> ApiKey\s*$", 1),
    (r" +public virtual string DateTimeFormat\s*$", 1),
    (r" +public virtual string TempFolderPath\s*$", 1),
    (r" +public virtual IList<IReadOnlyDictionary<string, object>> Servers\s*$", 1),
    (r" +public virtual IReadOnlyDictionary<string, List<IReadOnlyDictionary<string, object>>> OperationServers\s*$", 1),
    (r" +public string GetServerUrl\(", 2),
    (r" +public string GetOperationServerUrl\(", 2),
    (r" +private string GetServerUrl\(", 1),
    (r" +public string GetApiKeyWithPrefix\(", 1),
    (r" +public void AddApiKey\(", 1),
    (r" +public void AddApiKeyPrefix\(", 1),
    (r" +public Configuration\($", 1),
]:
    text = remove_members(text, signature, count)
text = remove_lines(text, r"^\s+(ApiKey|ApiKeyPrefix) = new ConcurrentDictionary<string, string>\(\);", 2)
text = remove_statement(text, r" +Servers = new List<", 1)
text = remove_statement(text, r" +OperationServers = new Dictionary<", 1)
for pattern, count in [
    (r"Dictionary<string, string> apiKey(Prefix)? = first\.", 2),
    (r"foreach \(var kvp in second\.ApiKey(Prefix)?\)", 2),
    (r"^\s+ApiKey(Prefix)? = apiKey(Prefix)?,", 2),
    (r"TempFolderPath = second\.", 1),
    (r"DateTimeFormat = second\.", 1),
]:
    text = remove_lines(text, pattern, count)
write("Configuration.cs", text)

text = read("IReadableConfiguration.cs")
for signature in [
    r" +IDictionary<string, string> ApiKey \{ get; \}",
    r" +IDictionary<string, string> ApiKeyPrefix \{ get; \}",
    r" +string DateTimeFormat \{ get; \}",
    r" +string TempFolderPath \{ get; \}",
    r" +IReadOnlyDictionary<string, List<IReadOnlyDictionary<string, object>>> OperationServers \{ get; \}",
    r" +string GetApiKeyWithPrefix\(string apiKeyIdentifier\);",
    r" +string GetOperationServerUrl\(string operation, int index\);",
]:
    text = remove_members(text, signature, 1)
write("IReadableConfiguration.cs", text)

text = read("GlobalConfiguration.cs")
write("GlobalConfiguration.cs", remove_members(text, r" +public GlobalConfiguration\(IDictionary", 1))

text = read("ClientUtils.cs")
old = "dateOnly.ToString((configuration ?? GlobalConfiguration.Instance).DateTimeFormat)"
if text.count(old) != 1:
    sys.exit("postprocess: DateOnly format not found once")
write("ClientUtils.cs", text.replace(old, 'dateOnly.ToString("yyyy-MM-dd", System.Globalization.CultureInfo.InvariantCulture)'))

text = read("ApiClient.cs")
text, n = re.subn(r"            // TODO: \? if \(type\.IsAssignableFrom\(typeof\(Stream\)\)\).*?return stream;\n            \}\n\n", "", text, flags=re.S)
if n != 1:
    sys.exit(f"postprocess: the Stream branch of Deserialize was found {n} times")
write("ApiClient.cs", text)
PY

# models that carry a password do not show it in their text form (every property whose name contains "password")
python3 - "$GEN/Model" <<'PY'
import glob
import re
import sys

regex = re.compile(r'sb\.Append\("  (\w*[Pp]assword\w*): "\)\.Append\(\1\)')
total = 0
for path in glob.glob(sys.argv[1] + "/*.cs"):
    text = open(path, encoding="utf-8").read()
    text, n = regex.subn(lambda m: 'sb.Append("  %s: ").Append(%s == null ? "null" : "***")' % (m.group(1), m.group(1)), text)
    total += n
    if n:
        open(path, "w", encoding="utf-8").write(text)
if total != 4:
    sys.exit(f"postprocess: expected 4 password properties in the models' ToString, found {total}")
PY

# the secrets of the configuration are not serialized (Newtonsoft.Json or System.Text.Json)
python3 - "$CLIENT/Configuration.cs" <<'PY'
import re
import sys

path = sys.argv[1]
text = open(path, encoding="utf-8").read()
regex = re.compile(r"^( +)(public virtual (?:IDictionary<string, string> (?:DefaultHeaders?)|string (?:Username|Password|AccessToken))\b)", re.M)
text, n = regex.subn(lambda m: m.group(1) + "[Newtonsoft.Json.JsonIgnore, System.Text.Json.Serialization.JsonIgnore]\n" + m.group(1) + m.group(2), text)
if n != 5:
    sys.exit(f"postprocess: expected 5 secret properties in Configuration, found {n}")
open(path, "w", encoding="utf-8").write(text)
PY

# base URL: every way to set one (the generated configuration and the constructors of the generated client) is checked
# as the factory checks it: http or https, no user info, query or fragment
replace 1 'set { _basePath = value; }' 'set { _basePath = Kthoms.Operaton.RestClient.OperatonBaseUrl.Validate(value); }' "$CLIENT/Configuration.cs"
replace 2 '            _baseUrl = basePath;' '            _baseUrl = Kthoms.Operaton.RestClient.OperatonBaseUrl.Validate(basePath);' "$CLIENT/ApiClient.cs"

# timeout: 30 seconds instead of 100
replace 1 'Timeout = TimeSpan.FromSeconds(100);' 'Timeout = Kthoms.Operaton.RestClient.OperatonRestApi.DefaultTimeout;' "$CLIENT/Configuration.cs"

# authentication: the document declares basic only; AccessToken was read by no operation, now it is the bearer token.
# One hook checks the credentials (both parts of basic, a token without blank or control characters, not both) and
# adds the token; default headers are checked without echoing a value
replace 1 '            List<Tuple<HttpContent, string, string>> contentList = new List<Tuple<HttpContent, string, string>>();' '            Kthoms.Operaton.RestClient.OperatonAuthentication.Apply(request, configuration);

            List<Tuple<HttpContent, string, string>> contentList = new List<Tuple<HttpContent, string, string>>();' "$CLIENT/ApiClient.cs"
replace 1 'request.Headers.Add(headerParam.Key, headerParam.Value);' 'Kthoms.Operaton.RestClient.OperatonAuthentication.AddDefaultHeader(request, headerParam.Key, headerParam.Value);' "$CLIENT/ApiClient.cs"

# path parameters: one segment each, percent-encoded; empty, "." and ".." are refused (the HTTP stack resolves them away)
replace 1 'Uri.EscapeDataString(parameter.Value)' 'Kthoms.Operaton.RestClient.OperatonPath.Segment(parameter.Key, parameter.Value)' "$CLIENT/WebRequestPathBuilder.cs"

# redirects are not followed: a 3xx is an error with its status and headers (the caller's own HttpClient decides itself)
replace 1 '_httpClientHandler = new HttpClientHandler();' '_httpClientHandler = new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false };' "$CLIENT/ApiClient.cs"

# timeout: a value the platform cannot represent is refused
replace 1 'public virtual TimeSpan Timeout { get; set; }' 'public virtual TimeSpan Timeout
        {
            get => _timeout;
            set => _timeout = Kthoms.Operaton.RestClient.OperatonRestApi.RequireTimeout(value);
        }

        private TimeSpan _timeout;' "$CLIENT/Configuration.cs"

# uploads: a part has the file name it was given; a stream without a name is refused instead of sent as "no_name_provided"
replace 1 'public string Name { get; set; } = "no_name_provided";' 'public string Name { get; set; } = string.Empty;' "$CLIENT/FileParameter.cs"
replace 1 '            if (content is FileStream fs)
            {
                Name = fs.Name;
            }
            Content = content;' '            if (content is not FileStream fs)
            {
                throw new ArgumentException("a stream without a file name cannot be uploaded: the engine keeps the name as the name of the resource. Use new FileParameter(name, stream), or OperatonFile.FromBytes, FromText or FromPath.", nameof(content));
            }
            Name = Kthoms.Operaton.RestClient.OperatonFile.RequireName(Path.GetFileName(fs.Name));
            Content = content;' "$CLIENT/FileParameter.cs"
replace 1 '            if (content is not FileStream fs)' '            ArgumentNullException.ThrowIfNull(content);
            if (content is not FileStream fs)' "$CLIENT/FileParameter.cs"
replace 3 '            Content = content;
        }' '            Content = content ?? throw new ArgumentNullException(nameof(content));
        }' "$CLIENT/FileParameter.cs"
replace 2 '            Name = filename;' '            Name = Kthoms.Operaton.RestClient.OperatonFile.RequireName(filename);' "$CLIENT/FileParameter.cs"
replace 1 '                    foreach (var file in fileParam.Value)
                    {
                        var content = new StreamContent(file.Content);' '                    foreach (var file in fileParam.Value)
                    {
                        Kthoms.Operaton.RestClient.OperatonFile.RequireName(file.Name);
                        var content = new StreamContent(file.Content);' "$CLIENT/ApiClient.cs"

# a downloaded file has no name to keep: the answer's stream is wrapped without the check of an upload (its name is
# empty unless the engine names it, and an upload of it is refused)
replace 1 '        public static implicit operator FileParameter(Stream s) => new FileParameter(s);' '        public static implicit operator FileParameter(Stream s) => new FileParameter(s);

        internal static FileParameter OfAnswer(Stream content) => new FileParameter("answer", content) { Name = string.Empty };' "$CLIENT/FileParameter.cs"
replace 1 'return new FileParameter(await response.Content.ReadAsStreamAsync().ConfigureAwait(false));' 'return FileParameter.OfAnswer(await response.Content.ReadAsStreamAsync().ConfigureAwait(false));' "$CLIENT/ApiClient.cs"

# forms: the document gives the rendered and the deployed forms as application/xhtml+xml, which the generator
# types as a file (FileParameter); they are text, as the stack traces (text/plain) are
python3 - "$GEN/Api" <<'PY'
import re
import sys

OPERATIONS = {
    "ProcessDefinitionApi": [
        "GetDeployedStartForm", "GetDeployedStartFormByKey", "GetDeployedStartFormByKeyAndTenantId",
        "GetRenderedStartForm", "GetRenderedStartFormByKey", "GetRenderedStartFormByKeyAndTenantId",
    ],
    "TaskApi": ["GetDeployedForm", "GetRenderedForm"],
}


def sub(text, pattern, new, expected, what):
    text, found = re.subn(pattern, new, text)
    if found != expected:
        sys.exit(f"postprocess: expected {expected} x {what}, found {found}")
    return text


for api, names in OPERATIONS.items():
    path = f"{sys.argv[1]}/{api}.cs"
    text = open(path, encoding="utf-8").read()
    for n in names:
        text = sub(
            text,
            rf"(public [^\n]*ApiResponse<FileParameter> {n}WithHttpInfo\([^\n]*\n(?:(?!\n        public )[\s\S])*?Client\.Get<)FileParameter(>)",
            r"\1string\2", 1, f"{n} sync request in {api}")
        text = sub(
            text,
            rf"(public [^\n]*ApiResponse<FileParameter>> {n}WithHttpInfoAsync\([^\n]*\n(?:(?!\n        public )[\s\S])*?AsynchronousClient\.GetAsync<)FileParameter(>)",
            r"\1string\2", 1, f"{n} async request in {api}")
        text = sub(text, rf"\bFileParameter ({n}\()", r"string \1", 2, f"{n} returning a FileParameter in {api}")
        text = sub(text, rf"\bTask<FileParameter> ({n}Async\()", r"Task<string> \1", 2, f"{n}Async in {api}")
        text = sub(text, rf"ApiResponse<FileParameter> ({n}WithHttpInfo\()", r"ApiResponse<string> \1", 2, f"{n}WithHttpInfo in {api}")
        text = sub(text, rf"ApiResponse<FileParameter>> ({n}WithHttpInfoAsync\()", r"ApiResponse<string>> \1", 2, f"{n}WithHttpInfoAsync in {api}")
        text = sub(text, rf"ApiResponse<FileParameter> (localVarResponse = (?:await )?{n}WithHttpInfo(?:Async)?\()", r"ApiResponse<string> \1", 2, f"{n} result variable in {api}")
    open(path, "w", encoding="utf-8").write(text)
PY

# every source file is marked as generated, carries the license header of the repository, and has the
# nullable annotations on (its code is not checked for nullability: the project's setting does not reach it); the
# warnings about the deprecated members of the document are off in it, a caller still gets them
HEADER='// <auto-generated/>
// Copyright 2026 the Operaton Extensions contributors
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

#nullable enable annotations

// the generated models use their own deprecated properties (the case management ones of the engine)
#pragma warning disable CS0612, CS0618
'
FILES=0
while IFS= read -r -d '' file; do
  header="$HEADER"
  # the models do not mark their optional properties as nullable, so a caller with nullable checks on would get a warning
  # for every null it passes: their code is not annotated at all
  case "$file" in "$GEN"/Model/*) header="${HEADER/'#nullable enable annotations'/'#nullable disable'}" ;; esac
  { printf '%s\n' "$header"; cat "$file"; } >"$file.tmp"
  mv "$file.tmp" "$file"
  FILES=$((FILES + 1))
done < <(find "$GEN" -name '*.cs' -print0 | sort -z)
[ "$FILES" -gt 250 ] || { echo "postprocess: only $FILES generated files, expected more than 250" >&2; exit 1; }
