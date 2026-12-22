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
# The script sets no shell options itself: generate.sh runs it as `bash -euo pipefail postprocess.sh`, which is what stops the run at the
# first failed edit. Run it by hand the same way, never as plain `bash postprocess.sh`.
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

# enums: an unknown value of an answer reads as null for an optional property (a required one fails the answer, loudly) instead of failing the whole answer
replace 54 '[JsonConverter(typeof(StringEnumConverter))]' '[JsonConverter(typeof(Kthoms.Operaton.RestClient.OperatonEnumConverter))]' "${MODELS[@]}"

# dates: every date-time in a query parameter and in a form field goes through the one formatter
replace 1 'return dateTime.ToString((configuration ?? GlobalConfiguration.Instance).DateTimeFormat);' 'return Kthoms.Operaton.RestClient.OperatonDates.Format(dateTime);' "$CLIENT/ClientUtils.cs"
replace 1 'return dateTimeOffset.ToString((configuration ?? GlobalConfiguration.Instance).DateTimeFormat);' 'return Kthoms.Operaton.RestClient.OperatonDates.Format(dateTimeOffset);' "$CLIENT/ClientUtils.cs"

# errors: status, body, type and message of the engine; an answer that cannot be read keeps its status
replace_re 1 'public static readonly ExceptionFactory DefaultExceptionFactory = \(methodName, response\) =>\s*\{.*?return null;\s*\};' 'public static readonly ExceptionFactory DefaultExceptionFactory = (methodName, response) =>
            Kthoms.Operaton.RestClient.OperatonApiException.FromResponse(methodName, response);' "$CLIENT/Configuration.cs"

# answers: a 2xx answer is read in one place, strictly: bytes are decoded with the charset of the answer
# (UTF-8 without one; an unknown charset or an invalid byte is an error, not a replacement character), a result that is
# empty or null for an operation with a result is an error, valid JSON that does not fit the type is an error, and a web page
# (text/html) for an operation without a result is an error (a login page: the engine never answers HTML there)
replace_re 1 'internal async Task<object> Deserialize\(HttpResponseMessage response, Type type\)\n        \{\n.*?\n        \}\n' 'internal async Task<object> Deserialize(HttpResponseMessage response, Type type)
        {
            return await Kthoms.Operaton.RestClient.OperatonJson.ReadAnswerAsync(response, type, _serializerSettings).ConfigureAwait(false);
        }
' "$CLIENT/ApiClient.cs"
# the raw text of an answer (also of an error) is decoded tolerantly: it is never dropped
replace 1 '            string rawContent = await response.Content.ReadAsStringAsync().ConfigureAwait(false);' '            string rawContent = await Kthoms.Operaton.RestClient.OperatonJson.ReadLenientAsync(response).ConfigureAwait(false);' "$CLIENT/ApiClient.cs"

# the answer is read in full under the deadline and the cancellation of the call, and what was read of a body that is cut short is kept
# (the status of an error survives it, the read error is the cause); an HttpClient of the caller's own that follows redirects
# (it cannot be inspected) is detected after the call: the answer's URL differs from the request's, and that is the API error
replace 1 '                HttpResponseMessage response = await _httpClient.SendAsync(req, finalToken).ConfigureAwait(false);' '                HttpResponseMessage response = await _httpClient.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, finalToken).ConfigureAwait(false);
                await Kthoms.Operaton.RestClient.OperatonJson.BufferAsync(response, requestedMethod, requestedUri, finalToken).ConfigureAwait(false);' "$CLIENT/ApiClient.cs"
# the handler of an HttpClient that follows redirects changes the method and the RequestUri of the request itself: remember the ones asked
# for (the timeout message needs the URL too, and never the one a redirect led to)
replace 1 '            var finalToken = cancellationToken;
' '            var finalToken = cancellationToken;
            var requestedMethod = req.Method;
            var requestedUri = req.RequestUri;
' "$CLIENT/ApiClient.cs"
replace 1 'throw new TaskCanceledException($"[{req.Method}] {req.RequestUri} was timeout.",' 'throw new TaskCanceledException($"[{requestedMethod}] {Kthoms.Operaton.RestClient.OperatonApiException.Describe(requestedUri)} was timeout.",' "$CLIENT/ApiClient.cs"
# a call the caller cancelled ends with the caller's own token in the exception, not with the linked one of the call
replace 1 '                    throw new TaskCanceledException($"[{requestedMethod}] {Kthoms.Operaton.RestClient.OperatonApiException.Describe(requestedUri)} was timeout.",
                        new TimeoutException(original.Message, original));
                }
                throw;' '                    throw new TaskCanceledException($"[{requestedMethod}] {Kthoms.Operaton.RestClient.OperatonApiException.Describe(requestedUri)} was timeout.",
                        new TimeoutException(original.Message, original));
                }
                if (cancellationToken.IsCancellationRequested && original.CancellationToken != cancellationToken)
                {
                    throw new OperationCanceledException(original.Message, original, cancellationToken);
                }
                throw;' "$CLIENT/ApiClient.cs"
# a file or bytes that were downloaded are not also kept as a text (a second copy of the whole file)
replace 1 'string rawContent = await Kthoms.Operaton.RestClient.OperatonJson.ReadLenientAsync(response).ConfigureAwait(false);' 'string rawContent = responseData is Kthoms.Operaton.RestClient.Client.FileParameter || responseData is byte[]
                ? null
                : await Kthoms.Operaton.RestClient.OperatonJson.ReadLenientAsync(response).ConfigureAwait(false);' "$CLIENT/ApiClient.cs"

replace 1 '            return transformed;
        }' '            Kthoms.Operaton.RestClient.OperatonJson.CarryReadError(response, transformed);
            return transformed;
        }' "$CLIENT/ApiClient.cs"

# settings without an effect are removed (a setting that does nothing is a trap): the API keys (the engine has none), the date format
# (dates are always written in the engine's form), the folder for downloads as streams (downloads are FileParameter) and the server
# list of the document (the base URL is the one setting). Every removal is counted.
python3 - "$CLIENT" <<'PY'
import glob
import os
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

text = read("ClientUtils.cs")
old = "dateOnly.ToString((configuration ?? GlobalConfiguration.Instance).DateTimeFormat)"
if text.count(old) != 1:
    sys.exit("postprocess: DateOnly format not found once")
text = text.replace(old, "Kthoms.Operaton.RestClient.OperatonDates.RefuseDate(dateOnly)")
anchor = "            if (obj is bool boolean)\n"
if text.count(anchor) != 1:
    sys.exit("postprocess: the boolean branch of ParameterToString was not found once")
text = text.replace(anchor, "            if (obj is TimeOnly timeOnly)\n                return Kthoms.Operaton.RestClient.OperatonDates.RefuseDate(timeOnly);\n" + anchor)
write("ClientUtils.cs", text)

# one way to configure: OperatonClientOptions and OperatonClient are the only entry. What the generated code offers
# besides is removed where it does not act on every call, not repaired: the proxy, the client certificates, the certificate
# callback and the default credentials (OperatonClientOptions.ConfigureHandler does them), the cookies (the handler keeps none), the
# global configuration, the older name of the default headers, every constructor of the generated clients (they need a configuration
# of their own, leave the 100 seconds of HttpClient on, or cannot work), the debug report and the version constants (they say 1.0.0).
# The base URL, the timeout, the credentials, the user agent and the default headers are read from the configuration on every call.
api_dir = os.path.join(os.path.dirname(client), "Api")

def regex_once(text, pattern):
    text, found = re.subn(pattern, "", text)
    if found != 1:
        sys.exit(f"postprocess: expected /{pattern[:60]}/ once, found {found}")
    return text


text = read("Configuration.cs")
text = remove_lines(text, r"// ReSharper disable once InconsistentNaming", 1)
for signature, count in [
    (r" +private bool _useDefaultCredentials", 1),
    (r" +public virtual bool UseDefaultCredentials\s*$", 1),
    (r" +public virtual WebProxy Proxy ", 1),
    (r" +public X509CertificateCollection ClientCertificates ", 1),
    (r" +public RemoteCertificateValidationCallback RemoteCertificateValidationCallback ", 1),
    (r" +public static string ToDebugReport\(", 1),
    (r" +public const string Version = ", 1),
    (r" +public const string ISO8601_DATETIME_FORMAT = ", 1),
    (r" +public static IReadableConfiguration MergeConfigurations\(", 1),
    (r" +public virtual IDictionary<string, string> DefaultHeader\s*$", 1),
]:
    text = remove_members(text, signature, count)
text = remove_lines(text, r"^\s+Proxy = null;$", 1)
text = regex_once(text, r"        #region Constants\n\s*#endregion Constants\n\n")
if text.count('UserAgent = "OpenAPI-Generator/1.0.0/csharp";') != 1:
    sys.exit("postprocess: the default user agent was not found once")
text = text.replace('UserAgent = "OpenAPI-Generator/1.0.0/csharp";', 'UserAgent = "Kthoms.Operaton.RestClient";')
write("Configuration.cs", text)

text = read("IReadableConfiguration.cs")
for signature in [
    r" +WebProxy Proxy \{ get; \}",
    r" +X509CertificateCollection ClientCertificates \{ get; \}",
    r" +bool UseDefaultCredentials \{ get; \}",
    r" +RemoteCertificateValidationCallback RemoteCertificateValidationCallback \{ get; \}",
    r" +IDictionary<string, string> DefaultHeader \{ get; \}",
]:
    text = remove_members(text, signature, 1)
write("IReadableConfiguration.cs", text)

os.remove(f"{client}/GlobalConfiguration.cs")

text = read("RequestOptions.cs")
text = remove_members(text, r" +public List<Cookie> Cookies ", 1)
text = remove_lines(text, r"^\s+Cookies = new List<Cookie>\(\);$", 1)
write("RequestOptions.cs", text)

text = read("ApiResponse.cs")
text = remove_members(text, r" +(public )?List<Cookie> Cookies ", 2)
write("ApiResponse.cs", text)

text = read("ApiClient.cs")
for signature, count in [
    (r" +private static readonly HttpRequestOptionsKey<List<Cookie>> _httpOptionsCookieContainerKey", 1),
    (r" +private readonly string _baseUrl;", 1),
    (r" +private readonly HttpClientHandler _httpClientHandler;", 1),
    (r" +private readonly bool _disposeClient;", 1),
    (r" +public ApiClient\(\) :", 1),
    (r" +public ApiClient\(string basePath\)", 1),
    (r" +public ApiClient\(HttpClient client, HttpClientHandler handler = null\) :", 1),
    (r" +public ApiClient\(HttpClient client, string basePath, HttpClientHandler handler = null\)", 1),
    (r" +public void Dispose\(\)", 1),
]:
    text = remove_members(text, signature, count)


def exact(text, old, new, expected):
    if text.count(old) != expected:
        sys.exit(f"postprocess: expected {expected} x {old[:70]!r}, found {text.count(old)}")
    return text.replace(old, new)


def regex(text, pattern, new, expected):
    text, found = re.subn(pattern, lambda m: new, text, flags=re.S)
    if found != expected:
        sys.exit(f"postprocess: expected {expected} x /{pattern[:70]}/, found {found}")
    return text


text = exact(text, "public partial class ApiClient : IDisposable, ISynchronousClient", "internal partial class ApiClient : ISynchronousClient", 1)
text = exact(text, "        private readonly HttpClient _httpClient;\n", """        private readonly HttpClient _httpClient;

        /// <summary>The client of <see cref="OperatonClient"/>: the HTTP client is the caller's or the one it created and disposes.</summary>
        internal ApiClient(HttpClient client)
        {
            _httpClient = client ?? throw new ArgumentNullException(nameof(client));
        }
""", 1)
text = exact(text, "var config = configuration ?? GlobalConfiguration.Instance;", "var config = configuration ?? throw new ArgumentNullException(nameof(configuration));", 14)
text = regex(text, r"\n {16}if \(configuration\.Proxy != null\).*?(?=\n {16}InterceptRequest\(req\);)", "", 1)
text = regex(text, r"\n {12}// TODO provide an alternative that allows cookies per request.*?options\.Cookies\);\n {12}\}\n", "\n", 1)
text = regex(text, r"\n {12}if \(_httpClientHandler != null && response != null\).*?catch \(PlatformNotSupportedException\) \{ \}\n {12}\}\n", "\n", 1)
text = remove_lines(text, r"^\s+Cookies = new List<Cookie>\(\)$", 1)
write("ApiClient.cs", text)

# a user agent in the default headers replaces the client's own instead of being sent in addition
text = read("ApiClient.cs")
text = exact(text, "if (configuration.UserAgent != null)", 'if (configuration.UserAgent != null && !Kthoms.Operaton.RestClient.OperatonAuthentication.HasHeader(configuration.DefaultHeaders, "User-Agent"))', 1)
text = exact(text, 'request.Headers.TryAddWithoutValidation("User-Agent", configuration.UserAgent);', 'Kthoms.Operaton.RestClient.OperatonAuthentication.AddHeader(request, "User-Agent", configuration.UserAgent);', 1)
write("ApiClient.cs", text)

files = sorted(glob.glob(api_dir + "/*.cs"))
for path in files:
    text = open(path, encoding="utf-8").read()
    for signature in [
        r" +public \w+Api\(\)",
        r" +public \w+Api\(string basePath\)",
        r" +public \w+Api\(Kthoms\.Operaton\.RestClient\.Client\.Configuration configuration\)",
        r" +public \w+Api\(HttpClient client, HttpClientHandler handler = null\)",
        r" +public \w+Api\(HttpClient client, string basePath, HttpClientHandler handler = null\)",
        r" +public \w+Api\(HttpClient client, Kthoms\.Operaton\.RestClient\.Client\.Configuration configuration, HttpClientHandler handler = null\)",
        r" +public void Dispose\(\)",
        r" +public Kthoms\.Operaton\.RestClient\.Client\.ApiClient ApiClient \{ get; set; \}",
    ]:
        text = remove_members(text, signature, 1)
    text, found = re.subn(r"(public partial class \w+Api) : IDisposable, ", r"\1 : ", text)
    if found != 1:
        sys.exit(f"postprocess: {path} has {found} IDisposable class declarations")
    open(path, "w", encoding="utf-8").write(text)
if len(files) < 40:
    sys.exit(f"postprocess: only {len(files)} API classes")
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

# basic credentials are one value: user name and password change together (SetCredentials), so a call never reads the user name of one
# pair with the password of another; the properties only read it, and every operation builds its header from one read
replace 1 '        public virtual string Username { get; set; }' '        public string? Username => credentials?.Username;' "$CLIENT/Configuration.cs"
replace 1 '        public virtual string Password { get; set; }' '        public string? Password => credentials?.Password;

        private volatile Kthoms.Operaton.RestClient.BasicCredentials credentials;

        /// <summary>
        /// Sets user name and password together, for the calls that start afterwards (a call reads the pair once): a user name that is not
        /// empty and a password that is not null (an empty one is valid). A call that runs is not changed.
        /// </summary>
        /// <param name="username">The user name.</param>
        /// <param name="password">The password; sent as UTF-8.</param>
        public void SetCredentials(string username, string password)
        {
            credentials = Kthoms.Operaton.RestClient.BasicCredentials.Create(username, password);
        }

        /// <summary>Removes the basic credentials, for the calls that start afterwards.</summary>
        public void ClearCredentials()
        {
            credentials = null;
        }

        /// <summary>The pair as it is now, one read.</summary>
        internal Kthoms.Operaton.RestClient.BasicCredentials Basic => credentials;' "$CLIENT/Configuration.cs"
replace_re 798 'if \(!string\.IsNullOrEmpty\(this\.Configuration\.Username\) \|\| !string\.IsNullOrEmpty\(this\.Configuration\.Password\) && !localVarRequestOptions\.HeaderParameters\.ContainsKey\("Authorization"\)\)\n +\{\n +localVarRequestOptions\.HeaderParameters\.Add\("Authorization", "Basic " \+ Kthoms\.Operaton\.RestClient\.Client\.ClientUtils\.Base64Encode\(this\.Configuration\.Username \+ ":" \+ this\.Configuration\.Password\)\);' 'if (Kthoms.Operaton.RestClient.OperatonAuthentication.BasicHeader(this.Configuration) is { } basicHeader && !localVarRequestOptions.HeaderParameters.ContainsKey("Authorization"))
            {
                localVarRequestOptions.HeaderParameters.Add("Authorization", basicHeader);' "$GEN/Api/"*.cs

# the properties that are null when not set say so, and the doc comments say what they are (the two credentials only read)
replace 1 '        /// Gets or sets the username (HTTP basic authentication).' '        /// Gets the username (HTTP basic authentication), null when none is set; set with <see cref="SetCredentials"/>.' "$CLIENT/Configuration.cs"
replace 1 '        /// Gets or sets the password (HTTP basic authentication).' '        /// Gets the password (HTTP basic authentication), null when none is set; set with <see cref="SetCredentials"/>.' "$CLIENT/Configuration.cs"
replace 1 '        public virtual string AccessToken { get; set; }' '        public virtual string? AccessToken { get; set; }' "$CLIENT/Configuration.cs"
replace 1 '        public virtual string UserAgent { get; set; }' '        public virtual string? UserAgent { get; set; }' "$CLIENT/Configuration.cs"
replace 1 '        string AccessToken { get; }' '        string? AccessToken { get; }' "$CLIENT/IReadableConfiguration.cs"
replace 1 '        string UserAgent { get; }' '        string? UserAgent { get; }' "$CLIENT/IReadableConfiguration.cs"
replace 1 '        string Username { get; }' '        string? Username { get; }' "$CLIENT/IReadableConfiguration.cs"
replace 1 '        string Password { get; }' '        string? Password { get; }' "$CLIENT/IReadableConfiguration.cs"
# RawContent is null for a download (the bytes are in Data: no second copy as text)
replace 1 '        string RawContent { get; }' '        string? RawContent { get; }' "$CLIENT/ApiResponse.cs"
replace 1 '        public string RawContent { get; }' '        public string? RawContent { get; }' "$CLIENT/ApiResponse.cs"
replace 2 'T data, string rawContent)' 'T data, string? rawContent)' "$CLIENT/ApiResponse.cs"
replace 1 '/// The raw content of this response' '/// The raw content of this response as text; null for a download (a file or bytes: the content is in <c>Data</c>)' "$CLIENT/ApiResponse.cs"

# Multimap: the three members the generator leaves as "not implemented" work (e.Headers.ToList() threw)
python3 - "$CLIENT/Multimap.cs" <<'PY'
import sys

path = sys.argv[1]
text = open(path, encoding="utf-8").read()


def exact(old, new):
    global text
    if text.count(old) != 1:
        sys.exit(f"postprocess: expected 1 x {old[:70]!r} in Multimap.cs, found {text.count(old)}")
    text = text.replace(old, new)


exact("""        public bool Contains(KeyValuePair<TKey, IList<TValue>> item)
        {
            throw new NotImplementedException();
        }""", """        public bool Contains(KeyValuePair<TKey, IList<TValue>> item)
        {
            return _dictionary.TryGetValue(item.Key, out var values) && System.Linq.Enumerable.SequenceEqual(values, item.Value);
        }""")
exact("""        public void CopyTo(KeyValuePair<TKey, IList<TValue>>[] array, int arrayIndex)
        {
            throw new NotImplementedException();
        }""", """        public void CopyTo(KeyValuePair<TKey, IList<TValue>>[] array, int arrayIndex)
        {
            ((ICollection<KeyValuePair<TKey, IList<TValue>>>)_dictionary).CopyTo(array, arrayIndex);
        }""")
exact("""        public bool Remove(KeyValuePair<TKey, IList<TValue>> item)
        {
            throw new NotImplementedException();
        }""", """        public bool Remove(KeyValuePair<TKey, IList<TValue>> item)
        {
            return Contains(item) && _dictionary.Remove(item.Key);
        }""")
text = text.replace("""        /// <exception cref="NotImplementedException">Method needs to be implemented</exception>\n""", "")
if "NotImplementedException" in text:
    sys.exit("postprocess: Multimap.cs still has a NotImplementedException")
open(path, "w", encoding="utf-8").write(text)
PY
# no generated source may throw NotImplementedException
if grep -rl "NotImplementedException" "$GEN"; then echo "postprocess: a generated source throws NotImplementedException" >&2; exit 1; fi

# the names of the headers of an answer are looked up without regard to case (an error answer too)
replace 1 'new ApiResponse<T>(response.StatusCode, new Multimap<string, string>(), result, rawContent)' 'new ApiResponse<T>(response.StatusCode, new Multimap<string, string>(StringComparer.OrdinalIgnoreCase), result, rawContent)' "$CLIENT/ApiClient.cs"

# every setting of the configuration is read once per call: the user agent and the timeout were read twice, so a change in between gave a
# header without a value or a timeout of 0 (cancelled at once)
replace 1 '            if (configuration.UserAgent != null && !Kthoms.Operaton.RestClient.OperatonAuthentication.HasHeader(configuration.DefaultHeaders, "User-Agent"))
            {
                Kthoms.Operaton.RestClient.OperatonAuthentication.AddHeader(request, "User-Agent", configuration.UserAgent);' '            var userAgent = configuration.UserAgent;
            if (userAgent != null && !Kthoms.Operaton.RestClient.OperatonAuthentication.HasHeader(configuration.DefaultHeaders, "User-Agent"))
            {
                Kthoms.Operaton.RestClient.OperatonAuthentication.AddHeader(request, "User-Agent", userAgent);' "$CLIENT/ApiClient.cs"
replace 1 '                if (configuration.Timeout > TimeSpan.Zero)
                {
                    timeoutTokenSource = new CancellationTokenSource(configuration.Timeout);' '                var timeout = configuration.Timeout;
                if (timeout > TimeSpan.Zero)
                {
                    timeoutTokenSource = new CancellationTokenSource(timeout);' "$CLIENT/ApiClient.cs"

# text that cannot be sent as it is (a lone surrogate would arrive as U+FFFD, another text) is refused in a path, a query, a form and a body
replace 1 '            builder.AddQueryParameters(options.QueryParameters);' '            builder.AddQueryParameters(options.QueryParameters);

            foreach (var formParameter in options.FormParameters)
            {
                Kthoms.Operaton.RestClient.OperatonText.RequireWellFormed(formParameter.Key, "form field name");
                Kthoms.Operaton.RestClient.OperatonText.RequireWellFormed(formParameter.Value, "form field " + formParameter.Key);
            }' "$CLIENT/ApiClient.cs"
replace 1 '                        request.Content = new StringContent(serializer.Serialize(options.Data), new UTF8Encoding(),
                            "application/json");' '                        var json = serializer.Serialize(options.Data);
                        Kthoms.Operaton.RestClient.OperatonText.RequireWellFormed(json, "body");
                        request.Content = new StringContent(json, new UTF8Encoding(), "application/json");' "$CLIENT/ApiClient.cs"
replace 1 '                        queryPairs.Add(HttpUtility.UrlEncode(parameter.Key) + "=" + HttpUtility.UrlEncode(value));' '                        Kthoms.Operaton.RestClient.OperatonText.RequireWellFormed(parameter.Key, "query parameter name");
                        Kthoms.Operaton.RestClient.OperatonText.RequireWellFormed(value, "query parameter " + parameter.Key);
                        queryPairs.Add(HttpUtility.UrlEncode(parameter.Key) + "=" + HttpUtility.UrlEncode(value));' "$CLIENT/WebRequestPathBuilder.cs"


# a result that may be absent says so: the operations the document lists with a 204 next to a typed 2xx (and the three text operations,
# which the document lists with a 200 only and every engine answers with a 204 for) return null then; their result types are nullable
python3 - "$GEN/Api" "$OUT/../openapi.json" <<'PY'
import glob
import json
import os
import re
import sys

api_dir, document = sys.argv[1], sys.argv[2]
if not os.path.exists(document):
    sys.exit(f"postprocess: the OpenAPI document is not at {document} (generate.sh puts it beside the output folder)")
doc = json.load(open(document, encoding="utf-8"))
names = []
for path, operations in doc["paths"].items():
    for verb, operation in operations.items():
        if not isinstance(operation, dict) or "responses" not in operation:
            continue
        codes = operation["responses"]
        typed = [c for c in codes if c.startswith("2") and c != "204" and codes[c].get("content")]
        if "204" in codes and typed:
            names.append(operation["operationId"][0].upper() + operation["operationId"][1:])
documented = len(names)
names += ["GetStacktrace", "GetStacktraceHistoricJobLog", "GetErrorDetailsHistoricExternalTaskLog"]
if documented != 15:
    sys.exit(f"postprocess: expected 15 operations with a 204 next to a typed result in the document, found {documented}")

TYPE = r"(?P<t>[\w.]+(?:<[^\n()]*?>)?)"
done = set()
for path in sorted(glob.glob(api_dir + "/*.cs")):
    text = open(path, encoding="utf-8").read()
    original = text
    for n in names:
        patterns = [
            (rf"(Task<){TYPE}(> {n}Async\()", r"\1\g<t>?\3"),
            (rf"(Task<[\w.]*ApiResponse<){TYPE}(>> {n}WithHttpInfoAsync\()", r"\1\g<t>?\3"),
        ]
        for pattern, replacement in patterns:
            text, count = re.subn(pattern, replacement, text)
            if count:
                done.add(n)
    if text != original:
        open(path, "w", encoding="utf-8").write(text)
if done != set(names):
    sys.exit(f"postprocess: no result type found for {sorted(set(names) - done)}")
with open(os.path.join(os.path.dirname(api_dir), "no-content-operations.txt"), "w", encoding="utf-8") as f:
    f.write("# the operations whose result may be absent (a 204 where the document has a typed result; the last three are text operations that\n"
            "# the document lists with a 200 only): written by openapi/postprocess.sh from the document, read by the unit tests\n")
    f.write("\n".join(sorted(names)) + "\n")
PY

# the secrets of the configuration are not serialized (Newtonsoft.Json or System.Text.Json)
python3 - "$CLIENT/Configuration.cs" <<'PY'
import re
import sys

path = sys.argv[1]
text = open(path, encoding="utf-8").read()
regex = re.compile(r"^( +)(public (?:virtual )?(?:IDictionary<string, string> (?:DefaultHeaders)|string\?? (?:Username|Password|AccessToken))\b)", re.M)
text, n = regex.subn(lambda m: m.group(1) + "[Newtonsoft.Json.JsonIgnore, System.Text.Json.Serialization.JsonIgnore]\n" + m.group(1) + m.group(2), text)
if n != 4:
    sys.exit(f"postprocess: expected 4 secret properties in Configuration, found {n}")
open(path, "w", encoding="utf-8").write(text)
PY

# base URL: the setting of the generated configuration is checked as the factory checks it (http or https, no user info, query or
# fragment, no white space around it); every call reads it, so a change of it later acts
replace 1 'set { _basePath = value; }' 'set { _basePath = Kthoms.Operaton.RestClient.OperatonBaseUrl.Validate(value); }' "$CLIENT/Configuration.cs"
replace 1 'new WebRequestPathBuilder(_baseUrl, path)' 'new WebRequestPathBuilder(Kthoms.Operaton.RestClient.OperatonBaseUrl.Validate(configuration.BasePath), path)' "$CLIENT/ApiClient.cs"

# timeout: 30 seconds instead of 100
replace 1 'Defaults to 100 seconds.' 'Defaults to 30 seconds; 0 is no deadline.' "$CLIENT/Configuration.cs"
replace 1 'Timeout = TimeSpan.FromSeconds(100);' 'Timeout = Kthoms.Operaton.RestClient.OperatonRestApi.DefaultTimeout;' "$CLIENT/Configuration.cs"

# authentication: the document declares basic only; AccessToken was read by no operation, now it is the bearer token.
# One hook checks the credentials (both parts of basic, a token without blank or control characters, not both) and
# adds the token; default headers are checked without echoing a value
replace 1 '            List<Tuple<HttpContent, string, string>> contentList = new List<Tuple<HttpContent, string, string>>();' '            Kthoms.Operaton.RestClient.OperatonAuthentication.Apply(request, configuration);

            List<Tuple<HttpContent, string, string>> contentList = new List<Tuple<HttpContent, string, string>>();' "$CLIENT/ApiClient.cs"
replace 1 '// Todo make content headers actually content headers' '// a Content-Type here is not a header of the request: the content below is built from it' "$CLIENT/ApiClient.cs"
# every header goes through one check (name, value, and whether the request can carry it); the content type is not a header of the request
replace 1 '                        request.Headers.TryAddWithoutValidation(headerParam.Key, value);' '                        if (!headerParam.Key.Equals("Content-Type", StringComparison.OrdinalIgnoreCase))
                        {
                            Kthoms.Operaton.RestClient.OperatonAuthentication.AddHeader(request, headerParam.Key, value);
                        }' "$CLIENT/ApiClient.cs"
replace 1 'request.Headers.Add(headerParam.Key, headerParam.Value);' 'Kthoms.Operaton.RestClient.OperatonAuthentication.AddDefaultHeader(request, headerParam.Key, headerParam.Value);' "$CLIENT/ApiClient.cs"

# path parameters: one segment each, percent-encoded; empty, "." and ".." are refused (the HTTP stack resolves them away)
replace 1 'Uri.EscapeDataString(parameter.Value)' 'Kthoms.Operaton.RestClient.OperatonPath.Segment(parameter.Key, parameter.Value)' "$CLIENT/WebRequestPathBuilder.cs"

# timeout: a value the platform cannot represent is refused
replace 1 'public virtual TimeSpan Timeout { get; set; }' 'public virtual TimeSpan Timeout
        {
            get => _timeout;
            set => _timeout = Kthoms.Operaton.RestClient.OperatonRestApi.RequireTimeout(value);
        }

        private TimeSpan _timeout;' "$CLIENT/Configuration.cs"

# uploads: FileParameter is written by hand (src/Kthoms.Operaton.RestClient/FileParameter.cs): a file owns its bytes, has a name the engine
# keeps unchanged and a content type that can be sent, and every request gets its own stream; the generated class is removed
[ -f "$CLIENT/FileParameter.cs" ] || { echo "postprocess: no generated FileParameter.cs" >&2; exit 1; }
rm "$CLIENT/FileParameter.cs"
replace 1 'foreach (var file in fileParam.Value)
                    {
                        var content = new StreamContent(file.Content);
                        content.Headers.ContentType = new MediaTypeHeaderValue(file.ContentType);' 'foreach (var file in fileParam.Value)
                    {
                        var content = new StreamContent(file.Open());
                        content.Headers.ContentType = file.MediaType;' "$CLIENT/ApiClient.cs"
replace 1 'var streamContent = new StreamContent(fp.Content);' 'var streamContent = new StreamContent(fp.Open());' "$CLIENT/ApiClient.cs"
# a file that came without a name (a download) is refused with the clear message when it is uploaded
replace 1 '                        var content = new StreamContent(file.Open());' '                        Kthoms.Operaton.RestClient.OperatonFile.RequireName(file.Name);
                        var content = new StreamContent(file.Open());' "$CLIENT/ApiClient.cs"

# retries of a job: the engine tells an absent due date (keep the due dates) from a null one (clear them); a null DueDate is left out like
# every null, ClearDueDate sends it
python3 - "$GEN/Model" <<'PY'
import sys

OLD = """        [DataMember(Name = "dueDate", EmitDefaultValue = true)]
        public DateTimeOffset? DueDate { get; set; }
"""
NEW = """        [DataMember(Name = "dueDate", EmitDefaultValue = true)]
        [JsonProperty("dueDate", NullValueHandling = NullValueHandling.Include)]
        public DateTimeOffset? DueDate { get; set; }

        /// <summary>
        /// True sends <c>"dueDate": null</c> when <see cref="DueDate"/> is null, which clears the due date of the jobs. Without it a null
        /// <see cref="DueDate"/> is not sent and the engine keeps the due dates. Not read when <see cref="DueDate"/> has a value.
        /// </summary>
        public bool ClearDueDate { get; set; }

        /// <summary>Used by Newtonsoft.Json: the due date is sent when it has a value or <see cref="ClearDueDate"/> is set.</summary>
        public bool ShouldSerializeDueDate() => DueDate != null || ClearDueDate;
"""
for name in ["JobRetriesDto", "SetJobRetriesDto", "SetJobRetriesByProcessDto"]:
    path = f"{sys.argv[1]}/{name}.cs"
    text = open(path, encoding="utf-8").read()
    if text.count(OLD) != 1:
        sys.exit(f"postprocess: the due date of {name} was not found once")
    open(path, "w", encoding="utf-8").write(text.replace(OLD, NEW))
PY

# a required parameter that is null is an ArgumentNullException before anything is sent, as the checks of the path are: one kind of
# exception for "refused before a request", so that catching ApiException means "the engine answered"
python3 - "$GEN/Api" <<'PY'
import glob
import re
import sys

regex = re.compile(r"throw new Kthoms\.Operaton\.RestClient\.Client\.ApiException\(400, \"Missing required parameter '(\w+)' when calling (\w+->\w+)\"\);")
total = 0
for path in glob.glob(sys.argv[1] + "/*.cs"):
    text = open(path, encoding="utf-8").read()
    text, n = regex.subn(lambda m: 'throw new ArgumentNullException("%s", "Missing required parameter \'%s\' when calling %s");' % (m.group(1), m.group(1), m.group(2)), text)
    total += n
    if n:
        open(path, "w", encoding="utf-8").write(text)
if total != 594:
    sys.exit(f"postprocess: expected 594 required-parameter checks, found {total}")
PY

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
