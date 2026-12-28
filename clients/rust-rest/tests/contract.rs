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

//! The declared compatibility equals the build, and the generated code has no sibling of a defect
//! this client fixes (checked over all of it, so that a fresh operation is covered too).

use std::fs;
use std::path::{Path, PathBuf};

use operaton_rest_client::{COMPATIBLE_OPERATON_MINORS, OPERATON_REST_API_VERSION};

fn root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
}

fn property(name: &str) -> String {
    let text = fs::read_to_string(root().join("openapi/spec.properties")).unwrap();
    text.lines()
        .find_map(|line| line.strip_prefix(&format!("{name}=")))
        .unwrap_or_else(|| panic!("{name} is not in spec.properties"))
        .to_owned()
}

fn sources(dir: &str) -> Vec<(PathBuf, String)> {
    fn walk(dir: &Path, out: &mut Vec<PathBuf>) {
        for entry in fs::read_dir(dir).unwrap() {
            let path = entry.unwrap().path();
            if path.is_dir() {
                walk(&path, out);
            } else if path.extension().is_some_and(|e| e == "rs") {
                out.push(path);
            }
        }
    }
    let mut files = vec![];
    walk(&root().join(dir), &mut files);
    files.sort();
    assert!(!files.is_empty(), "no source in {dir}");
    files
        .into_iter()
        .map(|p| {
            let t = fs::read_to_string(&p).unwrap();
            (p, t)
        })
        .collect()
}

#[test]
fn the_rest_api_version_is_the_pinned_document() {
    assert_eq!(OPERATON_REST_API_VERSION, property("version"));
}

#[test]
fn the_compatible_minors_are_those_of_the_manifest() {
    let manifest = fs::read_to_string(root().join("extension.yml")).unwrap();
    let line = manifest
        .lines()
        .find_map(|l| l.strip_prefix("compatibility:"))
        .unwrap();
    let declared: Vec<&str> = line
        .trim()
        .trim_start_matches('[')
        .trim_end_matches(']')
        .split(',')
        .map(str::trim)
        .collect();
    assert_eq!(declared, COMPATIBLE_OPERATON_MINORS);
}

#[test]
fn the_package_names_the_compatibility() {
    let cargo = fs::read_to_string(root().join("Cargo.toml")).unwrap();
    assert!(
        cargo.contains("Operaton 1.0 to 2.2"),
        "the package description names the minors"
    );
    let readme = fs::read_to_string(root().join("README.md")).unwrap();
    assert!(readme.contains(OPERATON_REST_API_VERSION) && readme.contains("1.0 to 2.2"));
}

#[test]
fn every_path_parameter_goes_through_path_segment() {
    let mut placeholders = 0;
    for (path, text) in sources("src/output/apis") {
        assert!(!text.contains("urlencode"), "{path:?}");
        for line in text
            .lines()
            .filter(|l| l.contains("let uri_str = format!("))
        {
            let template = line.split('"').nth(1).unwrap();
            let names: Vec<&str> = template
                .split('{')
                .skip(2)
                .map(|s| s.split('}').next().unwrap())
                .collect();
            for name in &names {
                assert!(
                    line.contains(&format!("{name}=crate::apis::path_segment(&params.")),
                    "{path:?}: {line}"
                );
            }
            placeholders += names.len();
        }
    }
    assert!(
        placeholders > 250,
        "only {placeholders} path parameters found"
    );
}

#[test]
fn no_date_is_written_in_the_default_form() {
    for (path, text) in sources("src/output") {
        // the parameters of an operation are formatted by format_date when they are sent
        let in_apis = path.components().any(|c| c.as_os_str() == "apis");
        for bad in ["to_rfc3339", "to_rfc2822", "to_iso8601"] {
            assert!(!text.contains(bad), "{path:?} has {bad}");
        }
        let lines: Vec<&str> = text.lines().collect();
        for (n, line) in lines.iter().enumerate() {
            if !in_apis
                && line.contains("chrono::DateTime")
                && line.trim_start().starts_with("pub ")
                && !line.contains(" fn ")
            {
                assert!(
                    lines[n - 1].contains("crate::dates::"),
                    "{path:?}:{}: {line}",
                    n + 1
                );
            }
        }
    }
}

#[test]
fn the_generated_code_cannot_panic_on_a_callers_input() {
    for (path, text) in sources("src/output") {
        for bad in [
            ".unwrap()",
            ".expect(",
            "unimplemented!",
            "panic!(",
            "todo!",
            "unreachable!",
        ] {
            assert!(!text.contains(bad), "{path:?} has {bad}");
        }
    }
}

#[test]
fn every_call_is_sent_through_the_chokepoint() {
    let mut calls = 0;
    for (path, text) in sources("src/output/apis") {
        assert!(!text.contains("client.execute"), "{path:?} sends by itself");
        calls += text
            .matches("crate::http::send(configuration, req_builder)")
            .count();
        assert_eq!(
            text.matches("crate::http::send(").count(),
            text.matches("pub async fn ").count(),
            "{path:?}"
        );
    }
    assert!(calls > 350, "{calls}");
}

#[test]
fn every_enum_keeps_a_value_it_does_not_know() {
    let mut enums = 0;
    for (path, text) in sources("src/output/models") {
        assert_eq!(
            text.matches("pub enum ").count(),
            text.matches("Unknown(String),").count(),
            "{path:?}"
        );
        enums += text.matches("pub enum ").count();
    }
    assert!(enums >= 50);
}

#[test]
fn the_version_of_the_client_is_not_in_the_generated_code() {
    let version = env!("CARGO_PKG_VERSION");
    for (path, text) in sources("src/output") {
        assert!(!text.contains(version), "{path:?}");
    }
}

/// Every field of the generated models whose name contains "password" is redacted in the Debug
/// form: the list of such fields is read from the generated code, then each model is filled with a
/// secret and printed.
#[test]
fn models_with_a_password_do_not_show_it_in_debug() {
    use operaton_rest_client::models::{
        BasicUserCredentialsDto, PasswordPolicyRequestDto, UserCredentialsDto,
    };
    let mut fields: Vec<(String, String)> = vec![]; // (file, json name)
    for entry in
        std::fs::read_dir(concat!(env!("CARGO_MANIFEST_DIR"), "/src/output/models")).unwrap()
    {
        let path = entry.unwrap().path();
        let text = std::fs::read_to_string(&path).unwrap();
        for (i, line) in text.lines().enumerate() {
            let trimmed = line.trim_start();
            if trimmed.starts_with("pub ")
                && trimmed
                    .to_lowercase()
                    .split(':')
                    .next()
                    .unwrap()
                    .contains("password")
                && trimmed.contains("Option<")
            {
                let rename = text
                    .lines()
                    .nth(i - 1)
                    .unwrap()
                    .split("rename = \"")
                    .nth(1)
                    .unwrap()
                    .split('"')
                    .next()
                    .unwrap()
                    .to_owned();
                fields.push((
                    path.file_name().unwrap().to_string_lossy().into_owned(),
                    rename,
                ));
            }
        }
    }
    fields.sort();
    assert_eq!(
        fields
            .iter()
            .map(|(f, n)| format!("{f}:{n}"))
            .collect::<Vec<_>>(),
        [
            "basic_user_credentials_dto.rs:password",
            "password_policy_request_dto.rs:password",
            "user_credentials_dto.rs:authenticatedUserPassword",
            "user_credentials_dto.rs:password",
        ],
        "a model with a new password field: add it here and check its Debug form"
    );
    let secret = "s3cr3t-päss€";
    let basic: BasicUserCredentialsDto =
        serde_json::from_value(serde_json::json!({"username": "u", "password": secret})).unwrap();
    let policy: PasswordPolicyRequestDto =
        serde_json::from_value(serde_json::json!({"password": secret})).unwrap();
    let user: UserCredentialsDto = serde_json::from_value(
        serde_json::json!({"password": secret, "authenticatedUserPassword": secret}),
    )
    .unwrap();
    for text in [
        format!("{basic:?}"),
        format!("{policy:?}"),
        format!("{user:?}"),
        format!("{:?}", Some(&user)),
        format!("{user:#?}"),
    ] {
        assert!(
            !text.contains("s3cr3t") && text.contains("[REDACTED]"),
            "{text}"
        );
    }
    // and the value is still there for serialization
    assert_eq!(serde_json::to_value(&user).unwrap()["password"], secret);
}

/// Every `.rs` file of the crate, its tests, its examples and the generated code carries the
/// license header (CODE-2).
#[test]
fn every_rust_file_has_the_license_header() {
    for dir in ["src", "tests", "examples", "example/src", "example/tests"] {
        for (path, text) in sources(dir) {
            assert!(
                text.contains("Licensed under the Apache License, Version 2.0"),
                "{path:?} has no license header"
            );
        }
    }
}

/// A success answer is read strictly (`crate::http::read_text`): no branch of the generated code
/// reads a body with `resp.text()`, which replaces bytes that are not UTF-8 and any charset.
#[test]
fn no_generated_call_reads_an_answer_with_resp_text() {
    for (path, text) in sources("src/output/apis") {
        assert!(!text.contains("resp.text()"), "{path:?}");
        assert!(!text.contains(".text().await"), "{path:?}");
    }
}

/// The typed body of an error answer is chosen by the HTTP status: in the generated code every arm
/// of `from_status` maps `N` to the variant `StatusN`, and no arm takes any other variant.
#[test]
fn the_typed_error_variant_is_chosen_by_the_status() {
    let mut arms = 0;
    for (path, text) in sources("src/output/apis") {
        for line in text
            .lines()
            .filter(|l| l.contains("=> crate::http::parse_model(body)"))
        {
            let status = line.trim().split(' ').next().unwrap();
            assert!(
                line.ends_with(&format!(".map(Self::Status{status}),")),
                "{path:?}: {line}"
            );
            arms += 1;
        }
        assert!(
            !text.contains("serde(untagged)") || text.contains("fn from_status"),
            "{path:?}"
        );
    }
    assert_eq!(arms, 1255);
}

/// A parameter struct with a required parameter (a path parameter, a required query parameter)
/// has no `Default`, so that a required value cannot be left out and sent as `""` or `0`; it has
/// `new(...)` with exactly the required fields. A struct without one has `Default`.
#[test]
fn a_parameter_struct_with_a_required_parameter_has_no_default_but_new() {
    let (mut with_new, mut with_default) = (0, 0);
    for (path, text) in sources("src/output/apis") {
        let mut rest = text.as_str();
        while let Some(start) = rest.find("pub struct ") {
            let before = &rest[..start];
            let derive = before.lines().last_while_derive();
            let body_start = start + rest[start..].find('{').unwrap();
            let body_end = body_start + rest[body_start..].find("\n}\n").unwrap();
            let name = rest[start + 11..body_start].trim().to_owned();
            let body = &rest[body_start..body_end];
            rest = &rest[body_end..];
            if !name.ends_with("Params") {
                continue;
            }
            let required: Vec<&str> = body
                .lines()
                .filter_map(|l| l.trim().strip_prefix("pub "))
                .filter(|l| !l.contains(": Option<"))
                .map(|l| l.split(':').next().unwrap())
                .collect();
            if required.is_empty() {
                assert!(
                    derive.contains("Default"),
                    "{path:?}: {name} has no Default"
                );
                assert!(
                    !text.contains(&format!("impl {name} {{")),
                    "{path:?}: {name} has new()"
                );
                with_default += 1;
            } else {
                assert!(
                    !derive.contains("Default"),
                    "{path:?}: {name} has a required parameter and Default"
                );
                let signature = text
                    .lines()
                    .skip_while(|l| *l != format!("impl {name} {{"))
                    .find(|l| l.contains("pub fn new("))
                    .unwrap_or_else(|| panic!("{path:?}: {name} has no new()"));
                for field in &required {
                    assert!(
                        signature.contains(&format!("{field}: ")),
                        "{path:?}: {name}::new lacks {field}"
                    );
                }
                with_new += 1;
            }
        }
    }
    assert_eq!((with_default, with_new), (145, 238));
}

trait LastDerive {
    fn last_while_derive(self) -> String;
}

impl<'a, I: Iterator<Item = &'a str>> LastDerive for I {
    /// The `#[derive(...)]` line directly above a struct.
    fn last_while_derive(self) -> String {
        self.filter(|l| l.starts_with("#[derive"))
            .last()
            .unwrap_or_default()
            .to_owned()
    }
}

/// An operation that returns a model reads an object: a JSON array is refused (a derived struct
/// would read it as a sequence of its optional fields), in the 163 operations and in the 1255
/// typed error bodies.
#[test]
fn every_model_is_read_through_parse_model() {
    let mut operations = 0;
    for (path, text) in sources("src/output/apis") {
        for part in text.split("\npub async fn ").skip(1) {
            let signature = part.lines().next().unwrap();
            if signature.contains("-> Result<models::")
                || signature.contains("-> Result<Option<models::")
            {
                assert!(
                    part.contains("crate::http::parse_model(&content)"),
                    "{path:?}: {signature}"
                );
                assert!(
                    !part
                        .split("\n}\n")
                        .next()
                        .unwrap()
                        .contains("serde_json::from_str(&content)"),
                    "{path:?}: {signature}"
                );
                operations += 1;
            }
        }
    }
    assert_eq!(operations, 163);
}
