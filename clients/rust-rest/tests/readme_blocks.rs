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

//! The Rust blocks of the README, as a reader meets them: in a fresh project that has only the
//! dependencies that "Installation" names, not inside this package (where `serde_json` and `chrono`
//! are dependencies of the package itself and a path that only resolves here would go unnoticed).
//!
//! - `the_first_program_is_the_example` and `a_snippet_names_every_crate_it_uses` run with every
//!   `cargo test`;
//! - `every_block_compiles_in_a_fresh_project` writes a project in the temporary folder, with the
//!   `[dependencies]` of the README's `toml` block (this package by path in place of the git
//!   dependency), and runs `cargo check` on it: it needs the registry, so it is `#[ignore]`d and run
//!   with `cargo test --test readme_blocks -- --ignored`.

use std::fs;
use std::path::PathBuf;
use std::process::Command;

fn root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
}

fn readme() -> String {
    fs::read_to_string(root().join("README.md")).expect("README.md")
}

/// The contents of the fenced blocks of a language.
fn blocks(readme: &str, language: &str) -> Vec<String> {
    let fence = format!("```{language}\n");
    let mut blocks = Vec::new();
    let mut rest = readme;
    while let Some(start) = rest.find(&fence) {
        let after = &rest[start + fence.len()..];
        let end = after.find("\n```").expect("an unclosed block") + 1;
        blocks.push(after[..end].to_owned());
        rest = &after[end..];
    }
    blocks
}

#[test]
fn the_first_program_is_the_example() {
    let readme = readme();
    let first = &blocks(&readme, "rust")[0];
    let example = fs::read_to_string(root().join("examples/first_program.rs")).expect("example");
    let from_use = &example[example
        .find("use operaton_rest_client")
        .expect("a use line")..];
    assert_eq!(
        first.trim_end(),
        from_use.trim_end(),
        "the first program of the README is examples/first_program.rs"
    );
}

#[test]
fn a_snippet_names_every_crate_it_uses() {
    // a path that starts with one of these crates resolves only for a reader who has it as a
    // dependency of the project; the README says they are re-exported, so the snippet imports the
    // re-export: `use operaton_rest_client::serde_json::{self, json};`
    let readme = readme();
    let blocks = blocks(&readme, "rust");
    assert!(blocks.len() >= 8, "{} blocks", blocks.len());
    for (index, block) in blocks.iter().enumerate() {
        for name in ["serde_json", "chrono", "reqwest"] {
            let mut uses_the_crate = false;
            for line in block.lines() {
                let code = line.split("//").next().unwrap_or("");
                let mut from = 0;
                while let Some(found) = code[from..].find(&format!("{name}::")) {
                    let at = from + found;
                    let before = code[..at].chars().next_back();
                    if !before.is_some_and(|c| c.is_alphanumeric() || c == '_' || c == ':') {
                        uses_the_crate = true;
                    }
                    from = at + name.len();
                }
            }
            if uses_the_crate {
                let imported = block.contains(&format!("use operaton_rest_client::{name}::{{self"))
                    || block.contains(&format!("use operaton_rest_client::{name};"))
                    || block.contains(&format!("use operaton_rest_client::{{{name}"));
                assert!(
                    imported,
                    "block {index} uses `{name}::` without `use operaton_rest_client::{name}::{{self, ..}};`:\n{block}"
                );
            }
        }
        // every block says where its names come from
        let calls_an_api = block.contains("_api::");
        let imports_it = block.contains("use operaton_rest_client::apis::");
        assert!(
            !calls_an_api || imports_it,
            "block {index} calls an API module without importing it:\n{block}"
        );
    }
}

/// The `[dependencies]` lines of the README's toml block, this package by path.
fn dependencies(readme: &str) -> String {
    let toml = &blocks(readme, "toml")[0];
    let mut lines = vec![format!(
        "operaton-rest-client = {{ path = {:?} }}",
        root().display().to_string()
    )];
    for line in toml.lines() {
        let line = line.trim();
        if line.is_empty()
            || line.starts_with('#')
            || line.starts_with('[')
            || line.starts_with("operaton-rest-client")
        {
            continue;
        }
        lines.push(line.to_owned());
    }
    lines.join("\n")
}

#[test]
#[ignore = "needs the crate registry: cargo test --test readme_blocks -- --ignored"]
fn every_block_compiles_in_a_fresh_project() {
    let readme = readme();
    let project = std::env::temp_dir().join(format!("rest-readme-{}", std::process::id()));
    let _ = fs::remove_dir_all(&project);
    fs::create_dir_all(project.join("src/bin")).expect("project folder");
    fs::write(
        project.join("Cargo.toml"),
        format!(
            "[package]\nname = \"readme-check\"\nversion = \"0.0.0\"\nedition = \"2021\"\npublish = false\n\n[dependencies]\n{}\n",
            dependencies(&readme)
        ),
    )
    .expect("Cargo.toml");
    let blocks = blocks(&readme, "rust");
    // the first program is a program of its own
    fs::write(project.join("src/main.rs"), &blocks[0]).expect("main.rs");
    // every other block is a part of a function of a reader: the values it needs are parameters
    let mut fragments = String::from("#![allow(unused, clippy::all)]\n\n");
    for (index, block) in blocks.iter().enumerate().skip(1) {
        let (uses, body): (Vec<&str>, Vec<&str>) = block
            .lines()
            .partition(|line| line.starts_with("use ") && line.ends_with(';'));
        fragments.push_str(&format!("mod block_{index} {{\n"));
        fragments.push_str(&uses.join("\n"));
        fragments.push_str("\n\npub async fn run(");
        fragments.push_str(&format!(
            "\n    configuration: &operaton_rest_client::Configuration,\n    key: String,\n    id: String,\n    url: String,\n    file: std::path::PathBuf,\n    pdf_bytes: Vec<u8>,\n    query: operaton_rest_client::models::TaskQueryDto,\n) -> Result<(), Box<dyn std::error::Error>> {{\n{}\n    Ok(())\n}}\n}}\n\n",
            body.join("\n")
        ));
    }
    fragments.push_str("fn main() {}\n");
    fs::write(project.join("src/bin/fragments.rs"), fragments).expect("fragments.rs");
    let output = Command::new(std::env::var("CARGO").unwrap_or_else(|_| "cargo".to_owned()))
        .args(["check", "--bins"])
        .current_dir(&project)
        .env("CARGO_TARGET_DIR", project.join("target"))
        .output()
        .expect("cargo check");
    let text = format!(
        "{}{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    );
    assert!(output.status.success(), "{text}");
    let _ = fs::remove_dir_all(&project);
}
