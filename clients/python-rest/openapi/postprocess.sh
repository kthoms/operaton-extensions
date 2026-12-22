#!/usr/bin/env bash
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
# Usage (tools/rest-client/generate.sh): postprocess.sh <generated project folder>
#
# Plain text edits of what OpenAPI Generator 7.28.0 writes where its defaults violate the contract
# of docs/conventions/clients.md ("REST API clients"). Every edit names how often its text must be
# found and fails when it is found a different number of times, so that a generator update shows
# up here and not as silent wrong behaviour. Nothing here formats the code.
set -euo pipefail
[ $# -eq 1 ] || { echo "usage: $0 <generated project folder>" >&2; exit 2; }
exec python3 -I - "$1/src/operaton_rest_client/generated" <<'PY'
import hashlib
import pathlib
import re
import sys

root = pathlib.Path(sys.argv[1])
if not root.is_dir():
    sys.exit(f"postprocess: {root} is not the generated package")
files = sorted(root.rglob("*.py"))


def edit(path, old, new, count=1):
    """Replace the exact text `old` in one file, which must hold it exactly `count` times."""
    target = root / path
    text = target.read_text()
    found = text.count(old)
    if found != count:
        sys.exit(f"postprocess: {path}: expected {count} x {old[:70]!r}, found {found}")
    target.write_text(text.replace(old, new))


def edit_all(pattern, old, new, count, regex=False):
    """The same edit in every file below `root` matching the glob; `count` is the total."""
    total = 0
    for target in sorted(root.glob(pattern)):
        text = target.read_text()
        if regex:
            text, n = re.subn(old, new, text)
        else:
            n = text.count(old)
            text = text.replace(old, new)
        if n:
            target.write_text(text)
            total += n
    if total != count:
        sys.exit(f"postprocess: {pattern}: expected {count} x {old[:70]!r}, replaced {total}")


# --- no version of the client in the generated code (the release writes it into pyproject.toml)
edit("__init__.py", '__version__ = "1.0.0"\n', "")
edit("api_client.py", "'OpenAPI-Generator/1.0.0/python'", "'operaton-rest-client-python'")
edit("configuration.py", '"Version of the API: 2.2.3\\n"\\\n               "SDK Package Version: 1.0.0".\\\n',
     '"Version of the API: 2.2.3".\\\n')

# --- dates: one codec (operaton_rest_client/dates.py) for body, query, form and models
# the type of every date-time of a model and of a query or form parameter
edit_all("**/*.py", "from datetime import datetime\n",
         "from operaton_rest_client.dates import OperatonDateTime\n", 66)
edit_all("**/*.py", "Optional[datetime]", "Optional[OperatonDateTime]", 451)
# a query parameter is formatted by the codec in sanitize_for_serialization, not with strftime
edit_all("api/*.py", r"""            if isinstance\((\w+), datetime\):
                _query_params\.append\(
                    \(
                        '(\w+)',
                        \1\.strftime\(
                            self\.api_client\.configuration\.datetime_format
                        \)
                    \)
                \)
            else:
                _query_params\.append\(\('\2', \1\)\)
""", r"""            _query_params.append(('\2', \1))
""", 109, regex=True)
# to_json() of a model writes date-times (also inside a variable value) with the codec
edit_all("models/*.py", "from pydantic_core import to_jsonable_python\n",
         "from operaton_rest_client.dates import to_jsonable_python\n", 209)
edit("api_client.py",
     "from operaton_rest_client.generated.configuration import Configuration\n",
     "from operaton_rest_client.dates import format_datetime, parse_datetime\n"
     "from operaton_rest_client.generated.configuration import Configuration\n")
edit("api_client.py",
     "        elif isinstance(obj, (datetime.datetime, datetime.date)):\n"
     "            return obj.isoformat()\n",
     "        elif isinstance(obj, datetime.datetime):\n"
     "            return format_datetime(obj)\n"
     "        elif isinstance(obj, datetime.date):\n"
     "            return obj.isoformat()\n")
edit("api_client.py", "            return parse(string)\n", "            return parse_datetime(string)\n")
# the options that formatted dates before and have no effect now
edit("configuration.py",
     '        datetime_format: str="%Y-%m-%dT%H:%M:%S.%f%z",\n'
     '        date_format: str="%Y-%m-%d",\n',
     "        timeout: Union[None, float, Tuple[float, float]]=30.0,\n")
edit("configuration.py",
     '    :param datetime_format: Datetime format string for serialization.\n'
     '    :param date_format: Date format string for serialization.\n',
     "    :param timeout: Seconds for one request, unless a call sets its own `_request_timeout`:\n"
     "      a number limits connecting and every wait for data, a pair is (connect, read),\n"
     "      None waits without limit.\n")
edit("configuration.py",
     '        self.datetime_format = datetime_format\n        """datetime format\n        """\n\n'
     '        self.date_format = date_format\n        """date format\n        """\n',
     '        self.timeout = timeout\n        """Timeout of a request in seconds, a (connect, read) pair or None\n        """\n')

# --- enum values: an unknown value in an answer must not break reading it
edit_all("models/*.py",
         r"""
    @field_validator\('(\w+)'\)
    def \1_validate_enum\(cls, value\):
        \"\"\"Validates the enum\"\"\"
(?:.*\n)*?        return value\n""", "", 54, regex=True)

# --- values: the document types the value of a historic detail, a decision input or output and a
# variable filter as `type: object`, and the engine answers any JSON there (a string, a number)
for file, field in (
    ("models/historic_detail_dto.py", "field_value"),
    ("models/historic_detail_dto.py", "value"),
    ("models/historic_decision_input_instance_dto.py", "value"),
    ("models/historic_decision_output_instance_dto.py", "value"),
    ("models/historic_variable_instance_query_dto.py", "variable_value"),
):
    edit(file, f"    {field}: Optional[Dict[str, Any]] = Field(", f"    {field}: Optional[Any] = Field(")

# --- forms are text: the document types the XHTML of a form as binary, the contract wants text
# (the raw response of `*_without_preload_content` stays what it is)
FORM_OPERATIONS = re.compile(
    r"(get_deployed_form|get_rendered_form|get_(deployed|rendered)_start_form(_by_key(_and_tenant_id)?)?)"
    r"(_with_http_info)?"
)
forms = 0
for file in ("api/task_api.py", "api/process_definition_api.py"):
    target = root / file
    parts = re.split(r"(?=\n    @validate_call\n    def )", target.read_text())
    for i, part in enumerate(parts):
        name = re.match(r"\n    @validate_call\n    def (\w+)\(", part)
        if name and FORM_OPERATIONS.fullmatch(name.group(1)):
            # the return type, once, and the type of the 200 answer, once
            returns = part.count("-> bytes:") + part.count("ApiResponse[bytes]")
            if returns != 1 or part.count("'200': \"bytes\"") != 1:
                sys.exit(f"postprocess: {file}: {name.group(1)}: not the expected bytes answer")
            part = (part.replace("-> bytes:", "-> str:").replace("ApiResponse[bytes]", "ApiResponse[str]")
                    .replace("'200': \"bytes\"", "'200': \"str\""))
            parts[i] = part
            forms += 1
    target.write_text("".join(parts))
if forms != 16:  # 2 + 6 operations, each with and without _with_http_info
    sys.exit(f"postprocess: expected 16 form methods, rewrote {forms}")

# --- authentication: basic and bearer work, nothing else is offered
edit("configuration.py",
     "from typing import Any, ClassVar, Dict, List, Literal, Optional, TypedDict, Union\n",
     "from typing import Any, ClassVar, Dict, List, Literal, Optional, Tuple, TypedDict, Union\n")
edit("configuration.py", "import urllib3\n\n",
     "import urllib3\n\nfrom operaton_rest_client.generated.exceptions import ApiValueError\n\n")
edit("configuration.py", '        "basicAuth": BasicAuthSetting,\n',
     '        "basicAuth": Union[BasicAuthSetting, BearerAuthSetting],\n')
edit("configuration.py",
     "    :param api_key: Dict to store API key(s).\n"
     "      Each entry in the dict specifies an API key.\n"
     "      The dict key is the name of the security scheme in the OAS specification.\n"
     "      The dict value is the API key secret.\n"
     "    :param api_key_prefix: Dict to store API prefix (e.g. Bearer).\n"
     "      The dict key is the name of the security scheme in the OAS specification.\n"
     "      The dict value is an API key prefix when generating the auth data.\n",
     "")
edit("configuration.py", "    :param access_token: Access token.\n",
     "    :param access_token: Bearer token, sent as `Authorization: Bearer <token>`.\n"
     "      Not together with username and password.\n")
edit("configuration.py",
     "        api_key: Optional[Dict[str, str]]=None,\n"
     "        api_key_prefix: Optional[Dict[str, str]]=None,\n", "")
edit("configuration.py",
     "        # Authentication Settings\n"
     "        self.api_key = {}\n"
     "        if api_key:\n"
     "            self.api_key = api_key\n"
     '        """dict to store API key(s)\n'
     '        """\n'
     "        self.api_key_prefix = {}\n"
     "        if api_key_prefix:\n"
     "            self.api_key_prefix = api_key_prefix\n"
     '        """dict to store API prefix (e.g. Bearer)\n'
     '        """\n'
     "        self.refresh_api_key_hook = None\n"
     '        """function hook to refresh API key if expired\n'
     '        """\n',
     "        # Authentication Settings\n")
edit("configuration.py", '        """Access token\n', '        """Bearer token\n')
edit("configuration.py",
     "    def get_api_key_with_prefix(self, identifier: str, alias: Optional[str]=None) -> Optional[str]:\n"
     '        """Gets API key (with prefix if set).\n'
     "\n"
     "        :param identifier: The identifier of apiKey.\n"
     "        :param alias: The alternative identifier of apiKey.\n"
     "        :return: The token for api key authentication.\n"
     '        """\n'
     "        if self.refresh_api_key_hook is not None:\n"
     "            self.refresh_api_key_hook(self)\n"
     "        key = self.api_key.get(identifier, self.api_key.get(alias) if alias is not None else None)\n"
     "        if key:\n"
     "            prefix = self.api_key_prefix.get(\n"
     "                identifier, self.api_key_prefix.get(alias) if alias is not None else None)\n"
     "            if prefix:\n"
     '                return "%s %s" % (prefix, key)\n'
     "            else:\n"
     "                return key\n"
     "\n"
     "        return None\n"
     "\n",
     "")
edit("configuration.py",
     "        auth: AuthSettings = {}\n"
     "        if self.username is not None and self.password is not None:\n"
     "            auth['basicAuth'] = {\n"
     "                'type': 'basic',\n"
     "                'in': 'header',\n"
     "                'key': 'Authorization',\n"
     "                'value': self.get_basic_auth_token()\n"
     "            }\n"
     "        return auth\n",
     "        auth: AuthSettings = {}\n"
     "        basic = self.username is not None or self.password is not None\n"
     "        if basic and self.access_token is not None:\n"
     "            raise ApiValueError(\n"
     "                'use either basic authentication (username, password) or a bearer token '\n"
     "                '(access_token), not both'\n"
     "            )\n"
     "        if basic and (self.username is None or self.password is None):\n"
     "            raise ApiValueError('basic authentication needs both username and password')\n"
     "        if self.access_token is not None:\n"
     "            if not self.access_token:\n"
     "                raise ApiValueError('access_token is empty')\n"
     "            # the document declares one scheme, basicAuth, and names it in every operation:\n"
     "            # under that name the Authorization header carries the bearer token\n"
     "            auth['basicAuth'] = {\n"
     "                'type': 'bearer',\n"
     "                'in': 'header',\n"
     "                'key': 'Authorization',\n"
     "                'value': 'Bearer ' + self.access_token\n"
     "            }\n"
     "        elif basic:\n"
     "            auth['basicAuth'] = {\n"
     "                'type': 'basic',\n"
     "                'in': 'header',\n"
     "                'key': 'Authorization',\n"
     "                'value': self.get_basic_auth_token()\n"
     "            }\n"
     "        return auth\n")

# --- timeouts and retries: a default timeout, no retries unless configured
edit("api_client.py",
     "                body=body, post_params=post_params,\n"
     "                _request_timeout=_request_timeout\n",
     "                body=body, post_params=post_params,\n"
     "                _request_timeout=(\n"
     "                    _request_timeout if _request_timeout is not None else self.configuration.timeout\n"
     "                )\n")
edit("rest.py",
     "        if configuration.retries is not None:\n"
     "            pool_args['retries'] = configuration.retries\n",
     "        # no retries unless configured: urllib3 retries connection and read errors three times\n"
     "        # when it is not told otherwise, and follows redirects\n"
     "        # a retry that is used up returns the last answer, never raises for its status: the\n"
     "        # caller's object is copied, not changed\n"
     "        retries = configuration.retries\n"
     "        if retries is None:\n"
     "            retries = False\n"
     "        elif isinstance(retries, urllib3.Retry):\n"
     "            retries = retries.new(raise_on_status=False)\n"
     "        elif isinstance(retries, int) and not isinstance(retries, bool):\n"
     "            retries = urllib3.Retry(retries, raise_on_status=False)\n"
     "        pool_args['retries'] = retries\n")

# --- answers: text of any content type is text, every failure to read an answer keeps its status
edit("api_client.py",
     "                return_data = self.deserialize(response_text, response_type, content_type)\n",
     "                try:\n"
     "                    return_data = self.deserialize(response_text, response_type, content_type)\n"
     "                except ApiException as e:\n"
     "                    if e.status == 0:\n"
     "                        # the deserializer does not know the status of the answer it was given\n"
     "                        e.status = response_data.status\n"
     "                        e.body = response_text\n"
     "                        e.headers = response_data.headers\n"
     "                    raise\n"
     "                except ValueError as e:\n"
     "                    # not JSON, or not what the model says (the status is a 2xx here: otherwise\n"
     "                    # the finally below raises the error of the status)\n"
     "                    raise ApiException(\n"
     "                        status=response_data.status,\n"
     "                        reason='the answer from {0} cannot be read as {1}: {2}'.format(\n"
     "                            getattr(response_data, 'url', None) or 'the engine', response_type, e),\n"
     "                        http_resp=response_data,\n"
     "                        body=response_text,\n"
     "                    ) from e\n")
edit("api_client.py",
     "        else:\n"
     "            raise ApiException(\n"
     "                status=0,\n"
     '                reason="Unsupported content type: {0}".format(content_type)\n',
     "        elif response_type == 'str':\n"
     "            # text of another type than text/*: the deployed start form (application/xhtml+xml),\n"
     "            # a CSV report\n"
     "            data = response_text\n"
     "        else:\n"
     "            raise ApiException(\n"
     "                status=0,\n"
     '                reason="Unsupported content type: {0}".format(content_type)\n')
edit("exceptions.py",
     "        self.headers = None\n\n        if http_resp:\n",
     "        self.headers = None\n"
     "        self.error_type = None\n"
     "        self.error_message = None\n\n"
     "        if http_resp:\n")
edit("exceptions.py",
     "            self.headers = http_resp.headers\n\n    @classmethod\n",
     "            self.headers = http_resp.headers\n"
     "        self.error_type, self.error_message = _engine_error(self.body)\n\n    @classmethod\n")
edit("exceptions.py",
     "        if self.headers:\n"
     "            error_message += \"HTTP response headers: {0}\\n\".format(\n"
     "                self.headers)\n",
     "        if self.error_type is not None or self.error_message is not None:\n"
     "            error_message += \"Engine error: {0}: {1}\\n\".format(\n"
     "                self.error_type, self.error_message)\n"
     "\n"
     "        if self.headers:\n"
     "            error_message += \"HTTP response headers: {0}\\n\".format(\n"
     "                self.headers)\n")
edit("exceptions.py",
     "from typing import Any, Optional\n",
     "import json\n"
     "from typing import Any, Optional, Tuple\n")
edit("exceptions.py",
     "class OpenApiException(Exception):\n",
     "def _engine_error(body: Optional[str]) -> Tuple[Optional[str], Optional[str]]:\n"
     '    """The `type` and `message` of the engine\'s error body, or (None, None) when the body is\n'
     "    something else (a proxy's page, an empty body)\n"
     '    """\n'
     "    try:\n"
     "        parsed = json.loads(body) if body else None\n"
     "    except (ValueError, RecursionError):\n"
     "        return None, None\n"
     "    if isinstance(parsed, dict) and isinstance(parsed.get('type'), str) \\\n"
     "            and isinstance(parsed.get('message'), str):\n"
     "        return parsed['type'], parsed['message']\n"
     "    return None, None\n"
     "\n\n"
     "class OpenApiException(Exception):\n")

# --- upload: a part has the file name the caller gives
edit("api_client.py",
     '        """Builds form parameters.\n'
     "\n"
     "        :param files: File parameters.\n"
     "        :return: Form parameters with files.\n"
     '        """\n'
     "        params = []\n"
     "        for k, v in files.items():\n"
     "            if isinstance(v, str):\n"
     "                with open(v, 'rb') as f:\n"
     "                    filename = os.path.basename(f.name)\n"
     "                    filedata = f.read()\n"
     "            elif isinstance(v, bytes):\n"
     "                filename = k\n"
     "                filedata = v\n"
     "            elif isinstance(v, tuple):\n"
     "                filename, filedata = v\n"
     "            elif isinstance(v, list):\n"
     "                for file_param in v:\n"
     "                    params.extend(self.files_parameters({k: file_param}))\n"
     "                continue\n"
     "            else:\n"
     '                raise ValueError("Unsupported file value")\n',
     '        """Builds form parameters.\n'
     "\n"
     "        A file is a (file name, content) tuple. Bare bytes have no file name and a str is no\n"
     "        path (it may as well be the content): both are refused, so that no part is sent under\n"
     "        an invented name and no file is opened by accident.\n"
     "\n"
     "        :param files: File parameters.\n"
     "        :return: Form parameters with files.\n"
     '        """\n'
     "        params = []\n"
     "        for k, v in files.items():\n"
     "            if isinstance(v, list):\n"
     "                for file_param in v:\n"
     "                    params.extend(self.files_parameters({k: file_param}))\n"
     "                continue\n"
     "            if isinstance(v, bytes):\n"
     "                raise ValueError(\n"
     '                    "upload part {0!r}: bytes have no file name, pass (file name, bytes)".format(k)\n'
     "                )\n"
     "            if isinstance(v, str):\n"
     "                raise ValueError(\n"
     '                    "upload part {0!r}: a str is not taken for a path or for content, pass "\n'
     '                    "(file name, bytes)".format(k)\n'
     "                )\n"
     "            if not (\n"
     "                isinstance(v, tuple) and len(v) == 2\n"
     "                and isinstance(v[0], str) and v[0] and isinstance(v[1], bytes)\n"
     "            ):\n"
     "                raise ValueError(\n"
     '                    "upload part {0!r}: pass (file name, bytes) with a file name, got {1!r}".format(\n'
     "                        k, type(v).__name__)\n"
     "                )\n"
     "            filename, filedata = v\n")

# --- the checks of operaton_rest_client.safety, each at the one place its value enters a request
# path parameters: empty, "." and ".." are refused, every other character is encoded inside its segment
edit("api_client.py", "from urllib.parse import quote\n",
     "from urllib.parse import quote\n\n"
     "from operaton_rest_client.safety import check_base_url, check_path_segment, check_timeout\n")
edit("api_client.py",
     "            for k, v in path_params:\n"
     "                # specified safe chars, encode everything\n"
     "                resource_path = resource_path.replace(\n"
     "                    '{%s}' % k,\n"
     "                    quote(str(v), safe=config.safe_chars_for_path_param)\n",
     "            for k, v in path_params:\n"
     "                check_path_segment(k, v)\n"
     "                # encode everything: a value stays in its one segment\n"
     "                resource_path = resource_path.replace(\n"
     "                    '{%s}' % k,\n"
     "                    quote(str(v), safe='')\n")
# the base URL: no user info, query or fragment (checked where the URL is built, so that a
# Configuration made by hand is checked too)
edit("api_client.py",
     "        # request url\n        if _host is None or",
     "        # request url\n"
     "        check_base_url(self.configuration.host if _host is None else _host)\n"
     "        if _host is None or")
# timeouts the platform cannot represent
edit("api_client.py",
     "                _request_timeout=(\n"
     "                    _request_timeout if _request_timeout is not None else self.configuration.timeout\n"
     "                )\n",
     "                _request_timeout=check_timeout(\n"
     "                    _request_timeout if _request_timeout is not None else self.configuration.timeout\n"
     "                )\n")
# the full URL of the request is on the response, for the errors that name it
edit("api_client.py",
     "        except ApiException as e:\n            raise e\n\n        return response_data\n",
     "        except ApiException as e:\n            raise e\n\n        response_data.url = url\n        return response_data\n")
# redirects are never followed: a 3xx answer is an error with its status and Location
edit("rest.py", "preload_content=False", "preload_content=False, redirect=False", 6)
# credentials: complete, and fit for a header, checked where the header is built
edit("configuration.py",
     "from operaton_rest_client.generated.exceptions import ApiValueError\n",
     "from operaton_rest_client.generated.exceptions import ApiValueError\n"
     "from operaton_rest_client.safety import check_basic_credentials, check_token, redact_url\n")
edit("configuration.py",
     "        auth: AuthSettings = {}\n"
     "        basic = self.username is not None or self.password is not None\n",
     "        auth: AuthSettings = {}\n"
     "        basic = self.username is not None or self.password is not None\n"
     "        try:\n"
     "            check_basic_credentials(self.username, self.password)\n"
     "            check_token(self.access_token)\n"
     "        except ValueError as e:\n"
     "            raise ApiValueError(str(e)) from None  # the message never holds a credential\n")
# the debug mode of http.client prints the Authorization header: logging only
edit("configuration.py",
     "            # turn on httplib debug\n"
     "            httplib.HTTPConnection.debuglevel = 1\n",
     "            # httplib's own debug output prints the Authorization header: it is not turned on\n")
# a representation that holds no credential and no user info of the host
edit("configuration.py",
     "    def to_debug_report(self) -> str:\n",
     "    def __repr__(self) -> str:\n"
     "        if self.access_token is not None:\n"
     "            kind = 'bearer'\n"
     "        elif self.username is not None or self.password is not None:\n"
     "            kind = 'basic'\n"
     "        else:\n"
     "            kind = 'none'\n"
     "        host = redact_url(self._base_path)\n"
     "        return 'Configuration(host={0!r}, authentication={1})'.format(host, kind)\n\n"
     "    def to_debug_report(self) -> str:\n")

# --- the variable filter of GET /history/variable-instance is `type: object` in the document, and
# the engine reads a string, a number or a boolean there
edit("api/historic_variable_instance_api.py",
     "variable_value: Annotated[Optional[Dict[str, Any]], Field(",
     "variable_value: Annotated[Optional[Any], Field(", 6)

# --- NaN and Infinity are not JSON: a body that holds one is refused, never sent as NaN or null
edit("rest.py", "request_body = json.dumps(body)", "request_body = json.dumps(body, allow_nan=False)")
edit("rest.py", "(a, json.dumps(b)) if isinstance(b, dict)", "(a, json.dumps(b, allow_nan=False)) if isinstance(b, dict)")
edit_all("models/*.py", "return json.dumps(to_jsonable_python(self.to_dict()))",
         "return json.dumps(to_jsonable_python(self.to_dict()), allow_nan=False)", 209)

# --- a header value with a line break is refused before http.client echoes it in its own error
edit("rest.py", "        method = method.upper()\n",
     "        for header_name, header_value in (headers or {}).items():\n"
     "            if any(c in str(header_value) for c in '\\r\\n\\x00'):\n"
     "                raise ApiValueError(\n"
     "                    'the value of the header {0!r} has a line break'.format(header_name)\n"
     "                )\n"
     "        method = method.upper()\n")

# =====================================================================================================
# Answers, secrets, credentials, settings
# =====================================================================================================

# --- an error's body is never dropped (decoded with the answer's charset, else UTF-8 with replacement
# characters), no blanket except; the headers of an answer are not in the text of the error (a
# Set-Cookie or a token in Location would reach every log); they stay readable on `headers`
edit("exceptions.py",
     "            if self.body is None:\n"
     "                try:\n"
     "                    self.body = http_resp.data.decode('utf-8')\n"
     "                except Exception:\n"
     "                    pass\n",
     "            if self.body is None and http_resp.data is not None:\n"
     "                self.body = decode_body(http_resp.data, http_resp.headers.get('content-type'))\n")
edit("exceptions.py",
     "        if self.headers:\n"
     "            error_message += \"HTTP response headers: {0}\\n\".format(\n"
     "                self.headers)\n\n",
     "")
edit("exceptions.py", "\nclass OpenApiException(Exception):",
     "\nfrom operaton_rest_client.safety import decode_body\n\n\nclass OpenApiException(Exception):")

# --- reading an answer: one place decides what a 2xx answer is
RESPONSE_START = "        # deserialize response data\n        response_text = None\n"
RESPONSE_END = "        return ApiResponse(\n            status_code = response_data.status,\n"
api_client = (root / "api_client.py")
text = api_client.read_text()
if text.count(RESPONSE_START) != 1 or text.count(RESPONSE_END) != 1:
    sys.exit("postprocess: api_client.py: the answer reading block was not found exactly once")
head, rest_ = text.split(RESPONSE_START)
replaced, tail = rest_.split(RESPONSE_END)
# the whole replaced text is pinned: a change of the generator anywhere in it must be looked at
REPLACED_SHA256 = "cc5c20d093bd3b6c9720e96cdc4e0d49a9915fa71148c5c55e47eeb94bb4698f"
actual = hashlib.sha256(replaced.encode()).hexdigest()
if actual != REPLACED_SHA256:
    sys.exit(
        "postprocess: api_client.py: the generated answer reading block changed "
        f"(sha256 {actual}, expected {REPLACED_SHA256})"
    )
api_client.write_text(head + r"""        status = response_data.status
        url = getattr(response_data, 'url', None) or 'the engine'
        content_type = response_data.headers.get('content-type')

        if not 200 <= status <= 299:
            # an error answer: its body is never dropped, whatever its encoding; the typed form of
            # the engine's error body is a convenience, the status error below is the answer
            error_text = decode_body(response_data.data, content_type)
            error_data = None
            if response_type is not None and response_type not in ("bytearray", "bytes", "file"):
                try:
                    error_data = self.deserialize(error_text, response_type, content_type)
                except (ValueError, TypeError, KeyError, AttributeError, RecursionError, ApiException):
                    error_data = None
            raise ApiException.from_response(
                http_resp=response_data,
                body=error_text,
                data=error_data,
            )

        response_text: Optional[str] = None
        return_data: Any = None
        raw = response_data.data
        if response_type is None and not any(
            key[0] == '2' and kind is not None for key, kind in response_types_map.items()
        ):
            # an operation without a result: its answer has no content, and the engine never
            # answers HTML here: a login page or a gateway's page is not a success
            if raw and re.match(r'\s*(text/html|application/xhtml)', content_type or '', re.IGNORECASE):
                raise ApiException(
                    status=status,
                    reason='the answer from {0} is a web page, not the empty answer of the '
                           'operation'.format(url),
                    http_resp=response_data,
                    body=decode_body(raw, content_type),
                )
        elif response_type is None and str(status) not in response_types_map \
                and str(status)[0] + 'XX' not in response_types_map:
            # the operation has a result and the document does not name this status
            raise ApiException(
                status=status,
                reason='the answer from {0} has a status the document does not name for this '
                       'operation'.format(url),
                http_resp=response_data,
                body=decode_body(raw, content_type),
            )
        elif response_type in ("bytearray", "bytes"):
            return_data = raw
        elif response_type == "file":
            return_data = self.__deserialize_file(response_data)
        elif response_type is not None:
            try:
                response_text = decode_strict(raw, content_type)
                if response_type != 'str' and not response_text.strip():
                    raise ValueError('the answer has no body')
                try:
                    return_data = self.deserialize(response_text, response_type, content_type)
                except ApiException as e:
                    if e.status == 0:
                        # the deserializer does not know the status of the answer it was given
                        e.status = status
                        e.reason = 'the answer from {0}: {1}'.format(url, e.reason)
                        e.body = response_text
                        e.headers = response_data.headers
                    raise
                if return_data is None:
                    raise ValueError('the answer is null')
            except (ValueError, TypeError, KeyError, AttributeError, RecursionError) as e:
                # not text of its charset, not JSON, or not what the type says: the answer cannot
                # be read, and never becomes an empty result
                raise ApiException(
                    status=status,
                    reason='the answer from {0} cannot be read as {1}: {2}'.format(
                        url, response_type, e),
                    http_resp=response_data,
                    body=response_text if response_text is not None else decode_body(raw, content_type),
                ) from e

""" + RESPONSE_END + tail)
edit("api_client.py", "import operaton_rest_client.generated.models\n",
     "import operaton_rest_client.generated.models\n"
     "from operaton_rest_client.safety import (\n"
     "    check_upload_file_name,\n"
     "    check_variable_value,\n"
     "    decode_body,\n"
     "    decode_strict,\n"
     ")\n")

# a list or a map is checked as one: an answer of another shape is unreadable, not empty
edit("api_client.py",
     "                return [self.__deserialize(sub_data, sub_kls)\n"
     "                        for sub_data in data]\n",
     "                if not isinstance(data, list):\n"
     "                    raise ValueError('expected a JSON array, got {0}'.format(type(data).__name__))\n"
     "                return [self.__deserialize(sub_data, sub_kls)\n"
     "                        for sub_data in data]\n")
edit("api_client.py",
     "                return {k: self.__deserialize(v, sub_kls)\n"
     "                        for k, v in data.items()}\n",
     "                if not isinstance(data, dict):\n"
     "                    raise ValueError('expected a JSON object, got {0}'.format(type(data).__name__))\n"
     "                return {k: self.__deserialize(v, sub_kls)\n"
     "                        for k, v in data.items()}\n")

# --- TLS errors are urllib3's own (the README says so); the generator's wrapper made a status 0
edit("rest.py",
     "        except urllib3.exceptions.SSLError as e:\n"
     "            msg = \"\\n\".join([type(e).__name__, str(e)])\n"
     "            raise ApiException(status=0, reason=msg)\n",
     "        except urllib3.exceptions.SSLError:\n"
     "            # urllib3's own error, with its reason (a certificate, a protocol): not a status 0\n"
     "            raise\n")

# --- a header that cannot be sent is refused with its name only, also a per-call `_headers`
edit("rest.py",
     "        for header_name, header_value in (headers or {}).items():\n"
     "            if any(c in str(header_value) for c in '\\r\\n\\x00'):\n"
     "                raise ApiValueError(\n"
     "                    'the value of the header {0!r} has a line break'.format(header_name)\n"
     "                )\n",
     "        for header_name, header_value in (headers or {}).items():\n"
     "            try:\n"
     "                check_header(header_name, header_value)\n"
     "            except ValueError as e:\n"
     "                raise ApiValueError(str(e)) from None\n")
edit("rest.py", "from operaton_rest_client.generated.exceptions import ApiException, ApiValueError\n",
     "from operaton_rest_client.generated.exceptions import ApiException, ApiValueError\n"
     "from operaton_rest_client.safety import check_header\n")

# --- a per-call header wins over a default header; the client's own Content-Type is not sent twice
edit("api_client.py",
     "header_params = self._merge_headers(header_params, self.default_headers)",
     "header_params = self._merge_headers(self.default_headers, header_params)")
# --- a base URL with a trailing slash does not give `//`
edit("api_client.py", "            url = self.configuration.host + resource_path\n",
     "            url = self.configuration.host.rstrip('/') + resource_path\n")
edit("api_client.py", "            url = _host + resource_path\n", "            url = _host.rstrip('/') + resource_path\n")
# --- leaving the `with` block closes the connections
edit("api_client.py",
     "    def __exit__(self, exc_type, exc_value, traceback):\n        pass\n",
     "    def __exit__(self, exc_type, exc_value, traceback):\n        self.rest_client.pool_manager.clear()\n")
# --- what the engine cannot take as a variable value: bytes, sets (not JSON)
edit("api_client.py",
     "        if obj is None:\n            return None\n        elif isinstance(obj, Enum):",
     "        if obj is None:\n            return None\n"
     "        elif isinstance(obj, (bytes, bytearray, memoryview, set, frozenset)):\n"
     "            raise ValueError(\n"
     "                'a {0} cannot be sent as JSON: send bytes with the binary operations, a set as a list'\n"
     "                .format(type(obj).__name__))\n"
     "        elif isinstance(obj, Enum):")

# --- basic credentials are UTF-8 (the engine decodes with the default charset of its JVM)
edit("configuration.py",
     "        username = \"\"\n"
     "        if self.username is not None:\n"
     "            username = self.username\n"
     "        password = \"\"\n"
     "        if self.password is not None:\n"
     "            password = self.password\n\n"
     "        return urllib3.util.make_headers(\n"
     "            basic_auth=username + ':' + password\n"
     "        ).get('authorization')\n",
     "        return basic_authorization(self.username or '', self.password or '')\n")
edit("configuration.py", "from operaton_rest_client.safety import check_basic_credentials, check_token, redact_url\n",
     "from operaton_rest_client.safety import (\n"
     "    basic_authorization,\n"
     "    check_basic_credentials,\n"
     "    check_token,\n"
     "    redact_url,\n"
     ")\n")

# --- settings that have no effect are not offered
for old, new_, count in (
    ("    :param ignore_operation_servers\n"
     "      Boolean to ignore operation servers for the API client.\n"
     "      Config will use `host` as the base url regardless of the operation servers.\n", "", 1),
    ("    :param server_operation_index: Mapping from operation ID to an index to server\n"
     "      configuration.\n"
     "    :param server_operation_variables: Mapping from operation ID to a mapping with\n"
     "      string values to replace variables in templated server configuration.\n"
     "      The validation of enums is performed for variables with defined enum\n"
     "      values before.\n", "", 1),
    ("    :param safe_chars_for_path_param: Safe characters for path parameter encoding.\n"
     "    :param client_side_validation: Enable client-side validation. Default True.\n", "", 1),
    ("        server_operation_index: Optional[Dict[int, int]]=None,\n"
     "        server_operation_variables: Optional[Dict[int, ServerVariablesT]]=None,\n"
     "        ignore_operation_servers: bool=False,\n", "", 1),
    ("        safe_chars_for_path_param: str='',\n        client_side_validation: bool=True,\n", "", 1),
    ("        self.server_operation_index = server_operation_index or {}\n", "", 1),
    ("        self.server_operation_variables = server_operation_variables or {}\n", "", 1),
    ("        self.ignore_operation_servers = ignore_operation_servers\n"
     "        \"\"\"Ignore operation servers\n        \"\"\"\n", "", 1),
    ("        self.safe_chars_for_path_param = safe_chars_for_path_param\n"
     "        \"\"\"Safe chars for path_param\n        \"\"\"\n", "", 1),
    ("        # Enable client side validation\n        self.client_side_validation = client_side_validation\n\n", "", 1),
):
    edit("configuration.py", old, new_, count)
edit("api_client.py", "        self.client_side_validation = configuration.client_side_validation\n", "")
edit("api_client.py", "        if _host is None or self.configuration.ignore_operation_servers:\n", "        if _host is None:\n")

# --- TODO comments of the generator
edit("api_client.py", "'long': int, # TODO remove as only py3 is supported?", "'long': int,")
edit_all("models/*.py", "# TODO: Rewrite to not use raise_errors\n", "", 5)

# --- the input of a failed validation is not repeated in the error (a per-call `_headers` or
# `_request_auth` holds a token); `hide_input_in_errors`
edit_all("api/*.py", "    @validate_call\n", "    @validate_call(config=ConfigDict(hide_input_in_errors=True))\n", 1197)
edit_all("api/*.py", "from pydantic import validate_call, ", "from pydantic import ConfigDict, validate_call, ", 52)
edit_all("models/*.py", "        validate_assignment=True,\n",
         "        validate_assignment=True,\n        hide_input_in_errors=True,\n", 209)

# --- the timeout is not the total time of a call
edit_all("api/*.py",
         "        :param _request_timeout: timeout setting for this request. If one\n"
         "                                 number provided, it will be total request\n"
         "                                 timeout. It can also be a pair (tuple) of\n"
         "                                 (connection, read) timeouts.\n",
         "        :param _request_timeout: timeout setting for this request. A number limits\n"
         "                                 connecting and every wait for data, not the total\n"
         "                                 time of the call. It can also be a pair (tuple) of\n"
         "                                 (connection, read) timeouts.\n", 1197)

# --- a password is not in the text form of its model
for file, names in (
    ("models/user_credentials_dto.py", ("password", "authenticated_user_password")),
    ("models/basic_user_credentials_dto.py", ("password",)),
    ("models/password_policy_request_dto.py", ("password",)),
):
    for name in names:
        edit(file, f"    {name}: Optional[StrictStr] = Field(default=None, ", f"    {name}: Optional[StrictStr] = Field(default=None, repr=False, ")

# --- an untyped variable value: no bytes, set or date (a date is no date the engine reads)
VALUE_MODELS = (
    "variable_value_dto", "historic_decision_input_instance_dto", "historic_variable_instance_dto",
    "variable_instance_dto", "historic_detail_dto", "migration_variable_validation_report_dto",
    "trigger_variable_value_dto", "condition_query_parameter_dto", "historic_decision_output_instance_dto",
    "variable_query_parameter_dto",
)
for name in VALUE_MODELS:
    file = f"models/{name}.py"
    edit(file, "    value: Optional[Any] = Field(",
         "    value: Optional[Any] = Field(")  # presence check: the line must exist exactly once
    target = root / file
    text = target.read_text()
    marker = "    model_config = ConfigDict("
    if text.count(marker) != 1:
        sys.exit(f"postprocess: {file}: model_config not found exactly once")
    target.write_text(text.replace(
        marker,
        "    @field_validator('value')\n"
        "    @classmethod\n"
        "    def _value_is_json(cls, value):\n"
        "        return check_variable_value(value)\n\n" + marker))
    edit(file, "from operaton_rest_client.dates import to_jsonable_python\n",
         "from operaton_rest_client.dates import to_jsonable_python\n"
         "from operaton_rest_client.safety import check_variable_value\n"
         "from pydantic import field_validator\n")

# --- text is an answer only where the operation returns text: an HTML page for a result that is JSON
# is unreadable, whatever the type of the result is
edit("api_client.py",
     "            except ValueError:\n                data = response_text\n",
     "            except ValueError:\n"
     "                if response_type != 'str':\n"
     "                    raise\n"
     "                data = response_text\n")
edit("api_client.py",
     "        elif re.match(r'^text\\/[a-z.+-]+\\s*(;|$)', content_type, re.IGNORECASE):\n            data = response_text\n",
     "        elif response_type == 'str' and re.match(r'^text\\/[a-z.+-]+\\s*(;|$)', content_type, re.IGNORECASE):\n"
     "            data = response_text\n")

# an unsupported content type is an unreadable answer like any other (status, URL, body, cause)
edit("api_client.py",
     "            raise ApiException(\n"
     "                status=0,\n"
     "                reason=\"Unsupported content type: {0}\".format(content_type)\n"
     "            )\n",
     "            raise ValueError(\"Unsupported content type: {0}\".format(content_type))\n")

edit("rest.py",
     "        :param _request_timeout: timeout setting for this request. If one\n"
     "                                 number provided, it will be total request\n"
     "                                 timeout. It can also be a pair (tuple) of\n"
     "                                 (connection, read) timeouts.\n",
     "        :param _request_timeout: timeout setting for this request. A number limits\n"
     "                                 connecting and every wait for data, not the total\n"
     "                                 time of the call. It can also be a pair (tuple) of\n"
     "                                 (connection, read) timeouts.\n")

# --- the status of an answer survives a body that is cut short: the part that was read is the body,
# the read error the cause; a 2xx answer cut short stays urllib3's error
edit("rest.py",
     "    def read(self):\n"
     "        if self.data is None:\n"
     "            self.data = self.response.data\n"
     "        return self.data\n",
     "    read_error = None\n\n"
     "    def read(self):\n"
     "        if self.data is None:\n"
     "            chunks = []\n"
     "            try:\n"
     "                while True:\n"
     "                    chunk = self.response.read1(65536)\n"
     "                    if not chunk:\n"
     "                        break\n"
     "                    chunks.append(chunk)\n"
     "            except urllib3.exceptions.HTTPError as e:\n"
     "                if 200 <= self.status <= 299:\n"
     "                    raise\n"
     "                self.read_error = e\n"
     "            self.data = b''.join(chunks)\n"
     "        return self.data\n")
edit("api_client.py",
     "            raise ApiException.from_response(\n"
     "                http_resp=response_data,\n"
     "                body=error_text,\n"
     "                data=error_data,\n"
     "            )\n",
     "            try:\n"
     "                ApiException.from_response(\n"
     "                    http_resp=response_data,\n"
     "                    body=error_text,\n"
     "                    data=error_data,\n"
     "                )\n"
     "            except ApiException as api_error:\n"
     "                if getattr(response_data, 'read_error', None) is not None:\n"
     "                    raise api_error from response_data.read_error\n"
     "                raise\n")

# --- upload file names: spaces, umlauts, quotes of the other kind arrive unchanged; a control
# character and a double quote (HTML5 multipart encoding turns it into %22: another name) are refused,
# and so are the names the engine itself changes
edit("api_client.py",
     "            filename, filedata = v\n",
     "            filename, filedata = v\n"
     "            check_upload_file_name(k, filename)\n")

# --- Accept: an operation that answers text, XHTML or bytes (and JSON for its errors) says so; the
# generator sent only `application/json`, which the engine answers with 406 for the stacktraces
edit("api_client.py",
     "        for accept in accepts:\n"
     "            if re.search('json', accept, re.IGNORECASE):\n"
     "                return accept\n\n"
     "        return accepts[0]\n",
     "        # an operation whose result is JSON lists it first: only JSON\n"
     "        if re.search('json', accepts[0], re.IGNORECASE):\n"
     "            return accepts[0]\n\n"
     "        # the others answer something else (text, XHTML, bytes) and JSON for their errors\n"
     "        return ', '.join(accepts)\n")

# =====================================================================================================
# Headers, 204, text results, nested secrets, settings
# =====================================================================================================

# --- header order: generated < default header < per call < `_content_type`; names compare without case
edit_all("api/*.py",
         "        _header_params: Dict[str, Any] = self.api_client._merge_headers(_headers)\n",
         "        _header_params: Dict[str, Any] = self.api_client._merge_headers(\n"
         "            self.api_client.default_headers, _headers\n"
         "        )\n", 399)
edit_all("api/*.py",
         "            if _default_content_type is not None:\n",
         "            if _default_content_type is not None and not any(\n"
         "                key.lower() == 'content-type' for key in _header_params\n"
         "            ):\n", 149)

# --- three text operations answer 204 on every engine although the document lists only 200: the
# document gets the 204, the result is Optional[str]
for file, name in (("api/job_api.py", "get_stacktrace"),
                   ("api/historic_job_log_api.py", "get_stacktrace_historic_job_log"),
                   ("api/historic_external_task_log_api.py", "get_error_details_historic_external_task_log")):
    edit(file, "            '200': \"str\",\n", "            '200': \"str\",\n            '204': None,\n", 3)
    edit(file, "    ) -> str:\n", "    ) -> Optional[str]:\n")
    edit(file, "    ) -> ApiResponse[str]:\n", "    ) -> ApiResponse[Optional[str]]:\n")

# --- text is text: a `str` result is the answer as the engine sent it, never parsed and printed again
edit("api_client.py",
     "        # fetch data from response object\n        if content_type is None:\n",
     "        if response_type == 'str':\n"
     "            # a form the engine answers as JSON (operaton-forms:deployment:x.form), a stacktrace,\n"
     "            # a CSV report: the text, byte for byte\n"
     "            return response_text\n\n"
     "        # fetch data from response object\n        if content_type is None:\n")

# --- an element or a value of a list or map that is null is not a model
edit("api_client.py",
     "                return [self.__deserialize(sub_data, sub_kls)\n"
     "                        for sub_data in data]\n",
     "                if sub_kls != 'object' and any(sub_data is None for sub_data in data):\n"
     "                    raise ValueError('a null element in a list of {0}'.format(sub_kls))\n"
     "                return [self.__deserialize(sub_data, sub_kls)\n"
     "                        for sub_data in data]\n")
edit("api_client.py",
     "                return {k: self.__deserialize(v, sub_kls)\n"
     "                        for k, v in data.items()}\n",
     "                if sub_kls != 'object' and any(v is None for v in data.values()):\n"
     "                    raise ValueError('a null value in a map of {0}'.format(sub_kls))\n"
     "                return {k: self.__deserialize(v, sub_kls)\n"
     "                        for k, v in data.items()}\n")

# --- a value of a type the client cannot send is refused naming its type
edit("api_client.py",
     "        elif isinstance(obj, datetime.date):\n            return obj.isoformat()\n",
     "        elif isinstance(obj, datetime.date):\n"
     "            raise ValueError(\n"
     "                'a date (not a datetime) has no form the engine reads: pass an aware datetime')\n")
edit("api_client.py",
     "        if hasattr(obj, 'to_dict') and callable(getattr(obj, 'to_dict')):\n"
     "            obj_dict = obj.to_dict()\n"
     "        else:\n"
     "            obj_dict = obj.__dict__\n",
     "        if hasattr(obj, 'to_dict') and callable(getattr(obj, 'to_dict')):\n"
     "            obj_dict = obj.to_dict()\n"
     "        else:\n"
     "            raise ValueError('a value of type {0} cannot be sent'.format(type(obj).__name__))\n")

# --- the text form of a model leaves out every secret field (`repr=False`) at any depth
edit_all("models/*.py",
         "        return pprint.pformat(self.model_dump(by_alias=True))\n",
         "        return pprint.pformat(without_secrets(self))\n", 209)
edit_all("models/*.py", "from operaton_rest_client.dates import to_jsonable_python\n",
         "from operaton_rest_client.dates import to_jsonable_python\n"
         "from operaton_rest_client.safety import without_secrets\n", 209)

# --- no setting without an effect: no file result exists, so the temp folder is never used
edit("configuration.py",
     "        self.temp_folder_path = None\n        \"\"\"Temp file folder for downloading files\n        \"\"\"\n", "")
# a `host` and a `server_index` together: the index would silently win
edit("configuration.py",
     "        self._base_path = \"http://localhost:8080/engine-rest\" if host is None else host\n",
     "        if host is not None and server_index is not None:\n"
     "            raise ValueError('pass a host or a server_index, not both')\n"
     "        self._base_path = \"http://localhost:8080/engine-rest\" if host is None else host\n")

# --- what the type checker finds in the generator's code
edit("rest.py", "        self.data = None\n", "        self.data: Optional[bytes] = None\n")
edit("rest.py", "import urllib3\n", "import urllib3\nfrom typing import Optional\n")
edit("api_client.py", "raise rest.ApiException(", "raise ApiException(", 3)
edit("api_client.py",
     "        response_types_map: Optional[Dict[str, ApiResponseT]]=None\n    ) -> ApiResponse[ApiResponseT]:\n",
     "        response_types_map: Dict[str, Optional[str]],\n    ) -> ApiResponse[Any]:\n")

# --- a caller's Content-Type never damages a body: the body of an operation is JSON or multipart, and
# the encoder is chosen by the header. A default header of another kind does not decide for one
# operation (the generated one stays); a header of this call of another kind is refused by name
edit("api_client.py",
     "    def select_header_content_type(self, content_types):\n",
     "    @staticmethod\n"
     "    def _body_kind(content_type):\n"
     "        media = str(content_type).split(';')[0].strip().lower()\n"
     "        if media == 'multipart/form-data':\n"
     "            return 'multipart'\n"
     "        if media == 'application/json' or media.endswith('+json'):\n"
     "            return 'json'\n"
     "        return media\n\n"
     "    def _apply_content_type(self, header_params, generated, call_headers, forced):\n"
     "        \"\"\"Set `Content-Type` of an operation whose body is encoded as `generated`.\n\n"
     "        A default header of the client is used only when it has the same kind of body (JSON,\n"
     "        multipart); one of another kind would turn the body into something else (a JSON default\n"
     "        header empties an upload) and is not used. A header given for this call (`_headers=`,\n"
     "        `_content_type=`) of another kind is refused with its name.\n"
     "        \"\"\"\n"
     "        call = {str(name).lower(): value for name, value in (call_headers or {}).items()}\n"
     "        wanted = forced if forced else call.get('content-type')\n"
     "        if wanted is not None and self._body_kind(wanted) != self._body_kind(generated):\n"
     "            raise ApiValueError(\n"
     "                'the header Content-Type of this call does not fit the body of this operation, '\n"
     "                'which is ' + self._body_kind(generated)\n"
     "            )\n"
     "        for name in [n for n in header_params if n.lower() == 'content-type']:\n"
     "            if wanted is None and self._body_kind(header_params[name]) != self._body_kind(generated):\n"
     "                del header_params[name]\n"
     "        if forced:\n"
     "            self._set_header(header_params, 'Content-Type', forced)\n"
     "        elif not any(n.lower() == 'content-type' for n in header_params):\n"
     "            self._set_header(header_params, 'Content-Type', generated)\n\n"
     "    def select_header_content_type(self, content_types):\n")
edit_all(
    "api/*.py",
    r"        # set the HTTP header `Content-Type`\n        if _content_type:\n"
    r"            self\.api_client\._set_header\(_header_params, 'Content-Type', _content_type\)\n"
    r"        else:\n            _default_content_type = \(\n"
    r"                self\.api_client\.select_header_content_type\(\n"
    r"                    \[\n                        '([a-z/-]+)'\n                    \]\n"
    r"                \)\n            \)\n"
    r"            if _default_content_type is not None and not any\(\n"
    r"                key\.lower\(\) == 'content-type' for key in _header_params\n"
    r"            \):\n                self\.api_client\._set_header\(_header_params, 'Content-Type', _default_content_type\)\n",
    "        # set the HTTP header `Content-Type`\n"
    "        self.api_client._apply_content_type(\n"
    "            _header_params, '\\1', _headers, _content_type\n"
    "        )\n",
    149, regex=True)

# --- an unknown field in a request model never disappears silently: a misspelled filter of a bulk
# delete would delete everything. Models refuse it when they are built from the caller's input (a
# model or a dict as a body); answers are read by `from_dict`, which takes the fields it knows
edit_all("models/*.py",
         "        protected_namespaces=(),\n    )\n",
         "        protected_namespaces=(),\n        extra='forbid',\n    )\n", 209)

# --- every operation whose document lists a 204 next to a typed 200 declares that there may be no
# result: `Optional[...]` (the three text operations above got it first)
_optional_result = re.compile(
    r"(    def \w+\(\n(?:(?!\n    def ).)*?\n    \) -> )(?!Optional\[|RESTResponseType|ApiResponse\[Optional\[)(ApiResponse\[)?([^\n]+?)(\]?):\n"
    r"((?:(?!\n    def ).)*?_response_types_map: Dict\[str, Optional\[str\]\] = \{\s*'200': \"[^\"]+\",\s*'204': None)",
    re.S,
)


def _make_optional(match):
    head, wrapper, result, closing, tail = match.groups()
    if wrapper:
        return f"{head}ApiResponse[Optional[{result}]]:\n{tail}"
    return f"{head}Optional[{result}{closing}]:\n{tail}"


_made = 0
for _path in sorted(root.glob("api/*.py")):
    _text = _path.read_text()
    _text, _n = _optional_result.subn(_make_optional, _text)
    if _n:
        _path.write_text(_text)
        _made += _n
if _made != 30:
    sys.exit(f"postprocess: expected 30 results made optional, found {_made}")

# --- a lone surrogate in a path, a query, a form field or a body is refused: it would be sent as
# U+FFFD, and a variable name with one would name another variable
edit("api_client.py",
     "            post_params = self.sanitize_for_serialization(post_params)\n",
     "            post_params = self.sanitize_for_serialization(post_params)\n"
     "            check_text(post_params, 'a form field')\n")
edit("api_client.py",
     "            body = self.sanitize_for_serialization(body)\n",
     "            body = self.sanitize_for_serialization(body)\n"
     "            check_text(body, 'the body')\n")
edit("api_client.py",
     "            query_params = self.sanitize_for_serialization(query_params)\n",
     "            query_params = self.sanitize_for_serialization(query_params)\n"
     "            check_text(query_params, 'a query parameter')\n")
edit("api_client.py",
     "    check_upload_file_name,\n",
     "    check_text,\n    check_upload_file_name,\n")

# --- the credentials are read once per call: a token that another thread clears between the checks
# and the header never goes out as an empty `Bearer `
_configuration = root / "configuration.py"
_text = _configuration.read_text()
_start = _text.index("        auth: AuthSettings = {}\n        basic = self.username is not None")
_end = _text.index("        return auth\n", _start) + len("        return auth\n")
_text = _text[:_start] + (
    "        auth: AuthSettings = {}\n"
    "        # one read of each setting for this call: another thread may change them meanwhile\n"
    "        username, password, token = self.username, self.password, self.access_token\n"
    "        basic = username is not None or password is not None\n"
    "        try:\n"
    "            check_basic_credentials(username, password)\n"
    "            check_token(token)\n"
    "        except ValueError as e:\n"
    "            raise ApiValueError(str(e)) from None  # the message never holds a credential\n"
    "        if basic and token is not None:\n"
    "            raise ApiValueError(\n"
    "                'use either basic authentication (username, password) or a bearer token '\n"
    "                '(access_token), not both'\n"
    "            )\n"
    "        if basic and (username is None or password is None):\n"
    "            raise ApiValueError('basic authentication needs both username and password')\n"
    "        if token is not None:\n"
    "            if not token:\n"
    "                raise ApiValueError('access_token is empty')\n"
    "            # the document declares one scheme, basicAuth, and names it in every operation:\n"
    "            # under that name the Authorization header carries the bearer token\n"
    "            auth['basicAuth'] = {\n"
    "                'type': 'bearer',\n"
    "                'in': 'header',\n"
    "                'key': 'Authorization',\n"
    "                'value': 'Bearer ' + token\n"
    "            }\n"
    "        elif basic:\n"
    "            auth['basicAuth'] = {\n"
    "                'type': 'basic',\n"
    "                'in': 'header',\n"
    "                'key': 'Authorization',\n"
    "                'value': basic_authorization(username or '', password or '')\n"
    "            }\n"
    "        return auth\n"
) + _text[_end:]
_configuration.write_text(_text)

# --- the host is read once per call, checked and used as read
edit("api_client.py",
     "        check_base_url(self.configuration.host if _host is None else _host)\n"
     "        if _host is None:\n"
     "            url = self.configuration.host.rstrip('/') + resource_path\n"
     "        else:\n"
     "            # use server/host defined in path or operation instead\n"
     "            url = _host.rstrip('/') + resource_path\n",
     "        host = self.configuration.host if _host is None else _host\n"
     "        check_base_url(host)\n"
     "        url = host.rstrip('/') + resource_path\n")

# --- the headers of an answer keep the case-insensitive lookup of the HTTP library: pydantic would
# turn the mapping into a plain dict, and `headers["Retry-After"]` would not find `retry-after`
edit("api_response.py", "from pydantic import Field, StrictInt, StrictBytes, BaseModel\n",
     "from pydantic import Field, StrictInt, StrictBytes, BaseModel, SkipValidation\n"
     "from typing import Annotated\n")
edit("api_response.py",
     "    headers: Optional[Mapping[str, str]] = Field(None, description=\"HTTP headers\")\n",
     "    headers: Annotated[Optional[Mapping[str, str]], SkipValidation] = Field(\n"
     "        None, description=\"HTTP headers, looked up without regard to case\"\n"
     "    )\n")

# --- license header: two files of the generator carry none (its templates api_response and api/__init__)
HEADER = "".join(
    line + "\n"
    for line in (
        "# Copyright 2026 the Operaton Extensions contributors",
        "#",
        '# Licensed under the Apache License, Version 2.0 (the "License");',
        "# you may not use this file except in compliance with the License.",
        "# You may obtain a copy of the License at",
        "#",
        "#     http://www.apache.org/licenses/LICENSE-2.0",
        "#",
        "# Unless required by applicable law or agreed to in writing, software",
        '# distributed under the License is distributed on an "AS IS" BASIS,',
        "# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.",
        "# See the License for the specific language governing permissions and",
        "# limitations under the License.",
    )
)
headerless = []
for path in sorted(root.rglob("*.py")):
    text = path.read_text()
    if "Copyright 2026 the Operaton Extensions contributors" not in "".join(text.splitlines(True)[:8]):
        headerless.append(path)
        path.write_text(HEADER + "\n" + text)
expected = ["api/__init__.py", "api_response.py"]
found = sorted(str(p.relative_to(root)) for p in headerless)
if found != expected:
    sys.exit(f"postprocess: files without the license header: expected {expected}, found {found}")
print("postprocess: done")
PY
