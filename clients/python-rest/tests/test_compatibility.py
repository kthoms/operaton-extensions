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

"""The constants that declare the compatibility are what the build pins and verifies."""

from __future__ import annotations

import re
from pathlib import Path

import operaton_rest_client as sdk

ROOT = Path(__file__).resolve().parents[1]


def properties(path: Path) -> dict[str, str]:
    result = {}
    for line in path.read_text().splitlines():
        if line.strip() and not line.startswith("#"):
            key, _, value = line.partition("=")
            result[key.strip()] = value.strip()
    return result


def manifest_minors() -> list[str]:
    match = re.search(r"^compatibility:\s*\[(.*)\]\s*$", (ROOT / "extension.yml").read_text(), re.M)
    assert match, "extension.yml has no compatibility list"
    return [minor.strip().strip("\"'") for minor in match.group(1).split(",")]


def test_rest_api_version_is_the_pinned_document() -> None:
    assert properties(ROOT / "openapi" / "spec.properties")["version"] == sdk.REST_API_VERSION


def test_compatible_minors_are_the_manifest_minors() -> None:
    assert list(sdk.COMPATIBLE_OPERATON_MINORS) == manifest_minors()


def test_every_compatible_minor_is_declared_by_the_description_and_readme() -> None:
    first, last = sdk.COMPATIBLE_OPERATON_MINORS[0], sdk.COMPATIBLE_OPERATON_MINORS[-1]
    pyproject = (ROOT / "pyproject.toml").read_text()
    assert f"{first} to {last}" in pyproject
    readme = (ROOT / "README.md").read_text()
    for minor in sdk.COMPATIBLE_OPERATON_MINORS:
        assert re.search(rf"^\| {re.escape(minor)} \|", readme, re.M), minor
    assert sdk.REST_API_VERSION in readme


def test_the_document_version_is_in_the_generated_code() -> None:
    generated = (ROOT / "src" / "operaton_rest_client" / "generated" / "__init__.py").read_text()
    assert f"The version of the OpenAPI document: {sdk.REST_API_VERSION}" in generated


def test_the_generated_code_holds_no_version_of_the_client() -> None:
    generated = ROOT / "src" / "operaton_rest_client" / "generated"
    version = re.search(r'^version = "([^"]+)"', (ROOT / "pyproject.toml").read_text(), re.M)
    assert version
    for path in generated.rglob("*.py"):
        text = path.read_text()
        assert "__version__" not in text, path
        assert version.group(1) not in text, path


def test_the_short_description_is_the_first_sentence_of_readme_and_package() -> None:
    manifest = re.search(r'^shortDescription: "(.*)"$', (ROOT / "extension.yml").read_text(), re.M)
    assert manifest
    sentence = manifest.group(1)
    readme = (ROOT / "README.md").read_text().splitlines()
    assert readme[0] == "# Python REST API Client" and readme[2] == sentence
    assert f'description = "{sentence}"' in (ROOT / "pyproject.toml").read_text()
    assert "for the Operaton REST API, 1.0 to 2.2" in sentence
    assert sentence.split()[0].endswith("s")  # starts with a verb: "Calls ..."


def test_no_patch_version_of_the_engine_is_listed_in_the_readme_or_the_tests() -> None:
    """The pins are in compatibility/: a patch version written down here drifts."""
    patch = re.compile(r"operaton/operaton:\d+\.\d+\.\d+")
    assert not patch.search((ROOT / "README.md").read_text())
    assert not patch.search((ROOT / "example" / "README.md").read_text())


def test_the_sdist_holds_everything_the_tests_read() -> None:
    """The tests of an unpacked sdist read these top-level files and folders of the package."""
    include = re.search(
        r"\[tool\.hatch\.build\.targets\.sdist\]\s*include = \[(.*?)\]",
        (ROOT / "pyproject.toml").read_text(),
        re.S,
    )
    assert include, "pyproject.toml has no sdist include list"
    included = set(re.findall(r'"([^"]+)"', include.group(1)))
    read: set[str] = set()
    for test in (ROOT / "tests").glob("*.py"):
        read |= set(
            re.findall(r'(?:ROOT|parents\[1\]|EXAMPLE_ROOT)\s*/\s*"([\w.-]+)"', test.read_text())
        )
    assert {"example", "openapi", "extension.yml", "README.md"} <= read, read
    assert read <= included, sorted(read - included)


def test_the_readme_states_what_a_user_cannot_see_in_the_code() -> None:
    readme = (ROOT / "README.md").read_text()
    for sentence in (
        'type="Date"',  # a datetime without it is stored as a String
        "http_proxy",
        "ignored",  # user info in a proxy URL
        'allowed_methods=["GET"]',
        "a `POST` that times out while reading is sent once",
        "not the total time",
        "never raises for a status",
        "thread-safe",
        'pip install "git+https://github.com/kthoms/operaton-extensions.git',
        "Apache-2.0",
        "synchronous only",
    ):
        assert sentence in readme, sentence


def test_no_readme_says_a_declared_minor_is_not_verified() -> None:
    for readme in (ROOT / "README.md", ROOT / "example" / "README.md"):
        assert "not verified" not in readme.read_text().lower(), readme
