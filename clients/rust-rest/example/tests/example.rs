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

//! Runs the example end to end against a real engine: `OPERATON_URL`, `--features integration`.
#![cfg(feature = "integration")]

use chrono::{DateTime, Duration};
use operaton_rest_client::Configuration;

// the wait for the engine's invoice demo, shared with the tests of the client
#[path = "../../tests/support/mod.rs"]
mod support;

#[tokio::test]
async fn the_expense_approval_runs_end_to_end() {
    let url = std::env::var("OPERATON_URL").expect("OPERATON_URL is not set");
    support::ready(&Configuration::new(&url).unwrap()).await;
    let summary = operaton_rest_client_example::run(&url).await.unwrap();
    assert_eq!(
        summary.due_soon,
        ["EXP-1001"],
        "only the first task is due within 36 hours"
    );
    assert_eq!(summary.approved_ended_at, "Expense paid");
    assert_eq!(summary.rejected_ended_at, "Expense rejected");
    let in_a_day = DateTime::from_timestamp(0, 0).unwrap();
    assert!(
        summary.first_due.timestamp() > in_a_day.timestamp() + Duration::days(365).num_seconds()
    );
    let (status, kind, message) = summary.second_completion;
    assert!(status == 404 || status == 500, "{status}");
    assert!(
        !kind.is_empty() && message.contains("task"),
        "{kind}: {message}"
    );
    assert!(!summary.deployment_id.is_empty());
}
