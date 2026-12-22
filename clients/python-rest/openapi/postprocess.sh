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
     "        pool_args['retries'] = configuration.retries if configuration.retries is not None else False\n")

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
     "    except ValueError:\n"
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
