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

//! Runs the example (`example/`, its own crate) end to end against the engine at `OPERATON_URL`:
//! its test asserts both end events, the due-date filter and the error.
#![cfg(feature = "integration")]

use std::process::Command;

#[test]
fn the_example_runs_against_the_engine() {
    let url = std::env::var("OPERATON_URL").expect("OPERATON_URL is not set");
    let manifest = concat!(env!("CARGO_MANIFEST_DIR"), "/example/Cargo.toml");
    let output = Command::new(std::env::var("CARGO").expect("CARGO is not set"))
        .args([
            "test",
            "--manifest-path",
            manifest,
            "--features",
            "integration",
        ])
        .env("OPERATON_URL", url)
        .output()
        .expect("cargo could not be started");
    let text = format!(
        "{}\n{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    );
    assert!(output.status.success(), "the example failed:\n{text}");
    assert!(
        text.contains("1 passed"),
        "the example test did not run:\n{text}"
    );
}
