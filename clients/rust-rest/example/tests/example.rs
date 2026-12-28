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

/// What the engine answers to completing a task that is gone.
const EXPECTED_STATUS: u16 = 500;

#[tokio::test]
async fn the_expense_approval_runs_end_to_end() {
    let url = std::env::var("OPERATON_URL").expect("OPERATON_URL is not set");
    let summary = operaton_rest_client_example::run(&url).await.unwrap();
    assert_eq!(
        summary.due_soon,
        ["EXP-1001"],
        "only the first task is due within 36 hours"
    );
    assert_eq!(summary.approved_ended_at, "Expense paid");
    assert_eq!(summary.rejected_ended_at, "Expense rejected");
    // the due date that was set comes back as it was sent (the engine keeps milliseconds)
    assert_eq!(
        summary.first_due.timestamp_millis(),
        summary.first_due_sent.timestamp_millis()
    );
    let (status, kind, message) = summary.second_completion;
    assert_eq!(status, EXPECTED_STATUS);
    assert_eq!(kind, "RestException");
    assert!(message.contains("Cannot find task with id"), "{message}");
    assert!(!summary.deployment_id.is_empty());
}
