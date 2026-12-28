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
"""The Python snippets of the README pass ``mypy --strict`` as a user's program would: no engine
needed, so this runs with the unit tests (the snippets run in test_readme.py)."""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

from tests.test_readme import snippets

ROOT = Path(__file__).resolve().parents[1]


def test_the_readme_snippets_pass_mypy_strict(tmp_path: Path) -> None:
    program = tmp_path / "readme_program.py"
    program.write_text("\n".join(snippets()))
    result = subprocess.run(
        [
            sys.executable,
            "-m",
            "mypy",
            "--strict",
            "--python-version",
            "3.10",
            "--config-file",
            str(ROOT / "pyproject.toml"),
            "--no-incremental",
            str(program),
        ],
        capture_output=True,
        text=True,
        cwd=tmp_path,
        check=False,
    )
    assert result.returncode == 0, result.stdout + result.stderr
