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

//! The sweep: every `GET` operation without required parameters (the list is generated from the
//! generated code, `operations.rs`) is called against a real engine that has data, and its answer is
//! read. An operation that answers an error by design is in `BY_DESIGN` with its exact status and
//! the reason; every other answer must be a success.
#![cfg(feature = "integration")]

#[rustfmt::skip]
mod operations;
#[path = "../support/mod.rs"]
mod support;

use std::time::Duration;

use operaton_rest_client::apis::{deployment_api, external_task_api, process_definition_api};
use operaton_rest_client::{Configuration, Upload};
use serde_json::json;

const BPMN: &str = include_str!("../resources/rust-rest-it.bpmn");

/// (function, status, reason): checked against the engine, one row per operation.
const BY_DESIGN: &[(&str, u16, &str)] = &[
    (
        "historic_task_instance_api::get_historic_task_instance_report",
        400,
        "the engine requires reportType, the document does not say so",
    ),
    (
        "history_cleanup_api::find_cleanup_job",
        404,
        "no history cleanup job exists until a cleanup was scheduled",
    ),
    (
        "history_cleanup_api::find_cleanup_jobs",
        404,
        "no history cleanup job exists until a cleanup was scheduled",
    ),
    (
        "identity_api::get_password_policy",
        404,
        "the image has no password policy",
    ),
];

#[tokio::test]
async fn every_get_operation_without_required_parameters_answers() {
    let url = std::env::var("OPERATON_URL").expect("OPERATON_URL is not set");
    let configuration = Configuration::builder()
        .base_url(url)
        .timeout(Duration::from_secs(60))
        .build()
        .unwrap();

    support::ready(&configuration).await;

    // data: a deployment, an instance waiting at an external task, then a user task
    let key = format!("sweep-{}", std::process::id());
    let bpmn = BPMN.replace("rust-rest-it", &key);
    let upload = Upload::from_bytes("sweep.bpmn", bpmn).unwrap();
    let deployment = deployment_api::create_deployment(
        &configuration,
        deployment_api::CreateDeploymentParams {
            deployment_name: Some(key.to_owned()),
            data: Some(upload),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    let deployment_id = serde_json::to_value(&deployment).unwrap()["id"]
        .as_str()
        .unwrap()
        .to_owned();
    let start: operaton_rest_client::models::StartProcessInstanceDto = serde_json::from_value(
        json!({"businessKey": "sweep", "variables": {"x": {"type": "String", "value": "y"}}}),
    )
    .unwrap();
    process_definition_api::start_process_instance_by_key(
        &configuration,
        process_definition_api::StartProcessInstanceByKeyParams {
            start_process_instance_dto: Some(start),
            ..process_definition_api::StartProcessInstanceByKeyParams::new(key.to_owned())
        },
    )
    .await
    .unwrap();
    let locked = external_task_api::fetch_and_lock(&configuration, external_task_api::FetchAndLockParams { fetch_external_tasks_dto: Some(serde_json::from_value(json!({"workerId": "sweep", "maxTasks": 1, "topics": [{"topicName": key, "lockDuration": 60000}]})).unwrap()) })
    .await
    .unwrap();
    let task_id = serde_json::to_value(&locked[0]).unwrap()["id"]
        .as_str()
        .unwrap()
        .to_owned();
    external_task_api::complete_external_task_resource(
        &configuration,
        external_task_api::CompleteExternalTaskResourceParams {
            complete_external_task_dto: Some(
                serde_json::from_value(json!({"workerId": "sweep"})).unwrap(),
            ),
            ..external_task_api::CompleteExternalTaskResourceParams::new(task_id.to_owned())
        },
    )
    .await
    .unwrap();

    let results = operations::call_all(&configuration).await;
    deployment_api::delete_deployment(
        &configuration,
        deployment_api::DeleteDeploymentParams {
            cascade: Some(true),
            ..deployment_api::DeleteDeploymentParams::new(deployment_id.to_owned())
        },
    )
    .await
    .unwrap();

    let mut failures = vec![];
    for (operation, outcome) in &results {
        let expected = BY_DESIGN
            .iter()
            .find(|(function, _, _)| *function == operation.function);
        match (outcome, expected) {
            (Ok(()), None) => {}
            (Ok(()), Some((function, status, _))) => failures.push(format!(
                "{function} answered a success, the table says {status}"
            )),
            (Err((status, message)), None) => failures.push(format!(
                "{} (GET {}) failed: {status:?} {message}",
                operation.function, operation.path
            )),
            (Err((status, message)), Some((function, wanted, _))) => {
                if *status != Some(*wanted) {
                    failures.push(format!(
                        "{function}: expected {wanted}, got {status:?} {message}"
                    ));
                }
            }
        }
    }
    for (function, _, reason) in BY_DESIGN {
        assert!(!reason.is_empty());
        assert!(
            results
                .iter()
                .any(|(operation, _)| operation.function == *function),
            "{function} is not in the list of the sweep"
        );
    }
    assert!(
        results.len() > 80,
        "the sweep covered {} operations",
        results.len()
    );
    assert!(
        failures.is_empty(),
        "{} of {} operations:\n{}",
        failures.len(),
        results.len(),
        failures.join("\n")
    );
}
