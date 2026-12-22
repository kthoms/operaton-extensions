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

from tests.support import URL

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
    for number, source in enumerate(snippets(), start=1):
        code = compile(
            source.replace("http://localhost:8080/engine-rest", URL),
            f"README snippet {number}",
            "exec",
        )
        exec(code, namespace)
    output = capsys.readouterr().out
    assert "Review request due" in output
    assert "2030-01-23T13:42:42.123+0200" in output
    assert "has no time zone" in output
    assert "404 " in output
    assert "No matching task with id no-such-task" in output
