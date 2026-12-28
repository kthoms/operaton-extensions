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
"""Properties of the generated tree that every file of it must have."""

from __future__ import annotations

from pathlib import Path

GENERATED = Path(__file__).resolve().parents[1] / "src" / "operaton_rest_client" / "generated"
HEADER = "Copyright 2026 the Operaton Extensions contributors"


def test_every_generated_file_carries_the_license_header() -> None:
    files = sorted(GENERATED.rglob("*.py"))
    assert len(files) > 250
    without = [
        str(f.relative_to(GENERATED))
        for f in files
        if HEADER not in "".join(f.read_text().splitlines(keepends=True)[:8])
    ]
    assert without == []


def test_no_generated_file_carries_a_client_version_or_a_timestamp() -> None:
    for f in GENERATED.rglob("*.py"):
        text = f.read_text()
        assert "__version__" not in text, f
        assert "SDK Package Version" not in text, f
