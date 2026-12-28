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

//! Shared by the integration tests (`#[path = "support/mod.rs"] mod support;`).

use std::time::{Duration, Instant};

use operaton_rest_client::apis::historic_process_instance_api;
use operaton_rest_client::Configuration;
use tokio::sync::OnceCell;

/// Set to `1` for an engine without the invoice demo (a differently built image): then nothing is
/// waited for.
pub const WITHOUT_DEMO: &str = "OPERATON_WITHOUT_DEMO";

static READY: OnceCell<()> = OnceCell::const_new();

/// Waits once per test process until the engine's demo data is complete. The image's invoice
/// demo moves the engine's clock back by days while it starts, after `/engine` already answers,
/// so tests that compare engine times would fail now and then on a fresh engine. Ready means: the
/// number of historic `invoice` instances is above 0 and unchanged for 3 seconds. Panics with the
/// state after 180 seconds.
pub async fn ready(configuration: &Configuration) {
    READY.get_or_init(|| wait(configuration)).await;
}

async fn count(configuration: &Configuration) -> Result<i64, String> {
    let query = serde_json::from_value(serde_json::json!({"processDefinitionKey": "invoice"}))
        .map_err(|e| e.to_string())?;
    let result = historic_process_instance_api::query_historic_process_instances_count(
        configuration,
        historic_process_instance_api::QueryHistoricProcessInstancesCountParams {
            historic_process_instance_query_dto: Some(query),
        },
    )
    .await
    .map_err(|e| e.to_string())?;
    serde_json::to_value(result)
        .map_err(|e| e.to_string())?
        .get("count")
        .and_then(|count| count.as_i64())
        .ok_or_else(|| "the answer has no count".to_owned())
}

async fn wait(configuration: &Configuration) {
    if std::env::var(WITHOUT_DEMO).is_ok_and(|v| v == "1") {
        return;
    }
    let deadline = Instant::now() + Duration::from_secs(180);
    let mut last = (-1, Instant::now());
    let mut state = String::from("no answer yet");
    while Instant::now() < deadline {
        match count(configuration).await {
            Ok(n) => {
                state = format!("{n} historic invoice instances");
                if n != last.0 {
                    last = (n, Instant::now());
                } else if n > 0 && last.1.elapsed() >= Duration::from_secs(3) {
                    return;
                }
            }
            Err(e) => state = e,
        }
        tokio::time::sleep(Duration::from_millis(500)).await;
    }
    panic!(
        "the engine's invoice demo did not finish within 180 s ({state}); for an engine without the demo set {WITHOUT_DEMO}=1"
    );
}
