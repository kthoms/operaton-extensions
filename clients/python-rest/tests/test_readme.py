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
"""The Python snippets of the README run, in order, in one namespace, against a real engine.

Every snippet of the README is code that ran: this is the run. The engine's address in the snippets
(``http://localhost:8080/engine-rest``) is replaced by ``OPERATON_URL``.
"""

from __future__ import annotations

import re
from pathlib import Path

import pytest

from operaton_rest_client.generated import DeploymentApi, ProcessDefinitionApi
from tests.support import URL, new_client, unique

pytestmark = pytest.mark.integration

README = Path(__file__).resolve().parents[1] / "README.md"
BLOCK = re.compile(r"^( *)```python\n(.*?)^\1```", re.M | re.S)


def snippets() -> list[str]:
    text = README.read_text()
    blocks = []
    for match in BLOCK.finditer(text):
        indent = match.group(1)
        lines = match.group(2).splitlines()
        blocks.append("\n".join(line.removeprefix(indent) for line in lines) + "\n")
    return blocks


def test_the_readme_has_python_snippets() -> None:
    assert len(snippets()) >= 10


def test_every_python_snippet_of_the_readme_runs(capsys: pytest.CaptureFixture[str]) -> None:
    namespace: dict[str, object] = {"__name__": "readme"}
    # two runs on one engine must not disturb each other: the process keys of the snippets get a
    # suffix of this run, and the deployments of exactly these keys are removed at the end
    suffix = unique("run")
    keys = {key: f"{key}-{suffix}" for key in ("readme-review", "readme-second")}
    try:
        for number, source in enumerate(snippets(), start=1):
            text = source.replace("http://localhost:8080/engine-rest", URL)
            for key, unique_key in keys.items():
                text = text.replace(key, unique_key)
            exec(compile(text, f"README snippet {number}", "exec"), namespace)
    finally:
        remove_deployments_of(list(keys.values()))
    output = capsys.readouterr().out
    assert "Review request due" in output
    assert "2030-01-23T13:42:42.123+0200" in output
    assert "has no time zone" in output
    assert "404 " in output
    assert "No matching task with id no-such-task" in output


def remove_deployments_of(keys: list[str]) -> None:
    """Delete (cascade) every deployment that holds a process definition with one of the keys;
    a definition the README's own clean-up snippet already removed is not listed any more."""
    client = new_client()
    for key in keys:
        for definition in ProcessDefinitionApi(client).get_process_definitions(key=key):
            if definition.deployment_id is None:
                raise AssertionError(f"the definition of {key} has no deployment")
            DeploymentApi(client).delete_deployment(definition.deployment_id, cascade=True)
