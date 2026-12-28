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

//! The snippets of the README, run against a real engine: each test holds the code of one section.
#![cfg(feature = "integration")]

use operaton_rest_client::apis::{
    deployment_api, process_definition_api, process_instance_api, task_api, version_api,
};
use operaton_rest_client::{models, Configuration, Error, Upload};
use serde_json::json;

#[path = "support/mod.rs"]
mod support;

const BPMN: &str = include_str!("resources/rust-rest-it.bpmn");

fn url() -> String {
    std::env::var("OPERATON_URL").expect("OPERATON_URL is not set")
}

/// Deploys the test model under a key of its own and returns (deployment id, key).
async fn deploy(configuration: &Configuration, name: &str) -> (String, String) {
    support::ready(configuration).await;
    let key = format!("{name}-{}", std::process::id());
    let upload = Upload::from_bytes("readme.bpmn", BPMN.replace("rust-rest-it", &key)).unwrap();
    let d = deployment_api::create_deployment(
        configuration,
        deployment_api::CreateDeploymentParams {
            deployment_name: Some(key.to_owned()),
            data: Some(upload),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    (
        serde_json::to_value(&d).unwrap()["id"]
            .as_str()
            .unwrap()
            .to_owned(),
        key,
    )
}

#[tokio::test]
async fn first_program_and_dates_and_variables() -> Result<(), Box<dyn std::error::Error>> {
    let configuration = Configuration::new(url())?;
    let (deployment_id, hello) = deploy(&configuration, "hello").await;

    // --- README: variables
    let start: models::StartProcessInstanceDto = serde_json::from_value(json!({
        "variables": {
            "customer": { "value": "ACME", "type": "String" },
            "quantity": { "value": 5, "type": "Integer" },
            "serial": { "value": 9007199254740993i64, "type": "Long" },
            "total": { "value": 19.99, "type": "Double" },
            "express": { "value": true, "type": "Boolean" },
            "dueText": { "value": "2030-01-23T13:42:42.000+0200", "type": "String" },
            "order": { "value": "{\"items\":[{\"sku\":\"A-1\"}]}", "type": "Json" },
        }
    }))?;
    let started = process_definition_api::start_process_instance_by_key(
        &configuration,
        process_definition_api::StartProcessInstanceByKeyParams {
            start_process_instance_dto: Some(start),
            ..process_definition_api::StartProcessInstanceByKeyParams::new(hello.to_owned())
        },
    )
    .await?;
    let id = started.id.flatten().ok_or("the instance has no id")?;

    let variables = process_instance_api::get_process_instance_variables(
        &configuration,
        process_instance_api::GetProcessInstanceVariablesParams {
            deserialize_values: Some(false),
            ..process_instance_api::GetProcessInstanceVariablesParams::new(id.to_owned())
        },
    )
    .await?;
    let serial = variables["serial"].value.clone().flatten();
    assert_eq!(serial, Some(json!(9007199254740993i64)));
    assert_eq!(
        variables["dueText"].value.clone().flatten(),
        Some(json!("2030-01-23T13:42:42.000+0200"))
    );

    // --- README: a call with an optional parameter
    let tasks = task_api::get_tasks(
        &configuration,
        task_api::GetTasksParams {
            assignee: Some("demo".to_owned()),
            max_results: Some(10),
            ..Default::default()
        },
    )
    .await?;
    assert!(tasks.len() <= 10);

    // --- README: dates
    use operaton_rest_client::chrono::DateTime;
    use operaton_rest_client::{date_value, format_date, parse_date};

    let due = DateTime::parse_from_rfc3339("2030-01-23T13:42:42.123987+05:30")?;
    assert_eq!(format_date(&due)?, "2030-01-23T13:42:42.123+0530");
    assert_eq!(
        parse_date("2030-01-23T13:42:42.000+02:00")?,
        DateTime::parse_from_rfc3339("2030-01-23T11:42:42Z")?
    );

    // the due date of a task: PUT /task replaces the whole task (the assignee, the description, ...
    // that are not sent are cleared), so start from the task that was read
    let instance_id = &id;
    let query: models::TaskQueryDto =
        serde_json::from_value(json!({ "processInstanceId": instance_id }))?;
    // the process waits at an external task first: complete it
    let _ = query;
    let worker = "readme";
    let locked = operaton_rest_client::apis::external_task_api::fetch_and_lock(&configuration, operaton_rest_client::apis::external_task_api::FetchAndLockParams { fetch_external_tasks_dto: Some(serde_json::from_value(json!({"workerId": worker, "maxTasks": 1, "topics": [{"topicName": hello, "lockDuration": 30000, "processInstanceId": id}]}))?) })
    .await?;
    let task_id = locked
        .first()
        .and_then(|t| t.id.clone().flatten())
        .ok_or("no task was locked")?;
    operaton_rest_client::apis::external_task_api::complete_external_task_resource(
        &configuration,
        operaton_rest_client::apis::external_task_api::CompleteExternalTaskResourceParams { complete_external_task_dto: Some(serde_json::from_value(json!({"workerId": worker}))?), ..operaton_rest_client::apis::external_task_api::CompleteExternalTaskResourceParams::new(task_id.to_owned()) },
    )
    .await?;

    let query: models::TaskQueryDto =
        serde_json::from_value(json!({ "processInstanceId": instance_id }))?;
    let found = task_api::query_tasks(
        &configuration,
        task_api::QueryTasksParams {
            task_query_dto: Some(query),
            ..Default::default()
        },
    )
    .await?;
    let mut task = serde_json::to_value(&found[0])?;
    task["due"] = json!(format_date(&due)?);
    let task_id = found
        .first()
        .and_then(|t| t.id.clone().flatten())
        .ok_or("the instance has no task")?;
    task_api::update_task(
        &configuration,
        task_api::UpdateTaskParams {
            task_dto: Some(serde_json::from_value(task)?),
            ..task_api::UpdateTaskParams::new(task_id.to_owned())
        },
    )
    .await?;

    // the value of a Date variable is an untyped JSON value: date_value writes it in the engine's form
    let when = date_value(&due)?;
    assert_eq!(when, json!("2030-01-23T13:42:42.123+0530"));

    deployment_api::delete_deployment(
        &configuration,
        deployment_api::DeleteDeploymentParams {
            cascade: Some(true),
            ..deployment_api::DeleteDeploymentParams::new(deployment_id.to_owned())
        },
    )
    .await?;
    Ok(())
}

#[tokio::test]
async fn authentication_errors_binary_and_timeouts() -> Result<(), Box<dyn std::error::Error>> {
    // --- README: authentication (built, not sent)
    let open = Configuration::new("http://localhost:8080/engine-rest")?;
    let basic = Configuration::builder()
        .base_url("https://engine.example.org/engine-rest")
        .basic_auth("demo", "demo")
        .build()?;
    let bearer = Configuration::builder()
        .base_url("https://engine.example.org/engine-rest")
        .bearer_token("eyJhbGciOi...")
        .build()?;
    assert!(!format!("{basic:?}{bearer:?}{open:?}").contains("eyJhbGciOi"));

    let configuration = Configuration::new(url())?;

    // --- README: errors
    match process_instance_api::get_process_instance(
        &configuration,
        process_instance_api::GetProcessInstanceParams::new("does-not-exist".to_owned()),
    )
    .await
    {
        Err(error @ Error::ResponseError(_)) => {
            assert_eq!(error.status().map(|s| s.as_u16()), Some(404));
            println!("{:?}", error.engine_type());
            println!("{:?}", error.engine_message());
            println!("{:?}", error.body());
            assert!(error.engine_message().unwrap().contains("does-not-exist"));
        }
        Err(other) => return Err(other.into()),
        Ok(instance) => panic!("{instance:?}"),
    }

    // --- README: binary data and uploads
    let (deployment_id, key) = deploy(&configuration, "binary").await;
    let diagram = process_definition_api::get_process_definition_diagram_by_key(
        &configuration,
        process_definition_api::GetProcessDefinitionDiagramByKeyParams::new(key.to_owned()),
    )
    .await?;
    if let Some(diagram) = diagram {
        let bytes = diagram.bytes().await?;
        println!("{} bytes", bytes.len());
    } else {
        println!("no diagram");
    }
    let started = process_definition_api::start_process_instance_by_key(
        &configuration,
        process_definition_api::StartProcessInstanceByKeyParams {
            start_process_instance_dto: Some(models::StartProcessInstanceDto::new()),
            ..process_definition_api::StartProcessInstanceByKeyParams::new(key.to_owned())
        },
    )
    .await?;
    let id = started.id.flatten().ok_or("the instance has no id")?;
    let pdf_bytes = b"%PDF-1.4 not really".to_vec();
    let attachment =
        Upload::from_bytes("scan.pdf", pdf_bytes.clone())?.media_type("application/pdf")?;
    process_instance_api::set_process_instance_variable_binary(
        &configuration,
        process_instance_api::SetProcessInstanceVariableBinaryParams {
            data: Some(attachment),
            value_type: Some("File".to_owned()),
            ..process_instance_api::SetProcessInstanceVariableBinaryParams::new(
                id.to_owned(),
                "attachment".to_owned(),
            )
        },
    )
    .await?;
    let back = process_instance_api::get_process_instance_variable_binary(
        &configuration,
        process_instance_api::GetProcessInstanceVariableBinaryParams::new(
            id.to_owned(),
            "attachment".to_owned(),
        ),
    )
    .await?;
    assert_eq!(back.bytes().await?.to_vec(), pdf_bytes);
    let dir = std::env::temp_dir().join(format!("rust-rest-readme-{}", std::process::id()));
    std::fs::create_dir_all(&dir)?;
    let file = dir.join("order.bpmn");
    std::fs::write(&file, BPMN.replace("rust-rest-it", &format!("{key}-file")))?;
    let from_file = Upload::from_path(&file).await?;
    let orders = deployment_api::create_deployment(
        &configuration,
        deployment_api::CreateDeploymentParams {
            deployment_name: Some("orders".to_owned()),
            data: Some(from_file),
            ..Default::default()
        },
    )
    .await?;
    std::fs::remove_dir_all(&dir)?;
    // the deployment of the snippet is removed again, so that nothing is left on the engine
    deployment_api::delete_deployment(
        &configuration,
        deployment_api::DeleteDeploymentParams {
            cascade: Some(true),
            ..deployment_api::DeleteDeploymentParams::new(
                orders.id.flatten().ok_or("no deployment id")?,
            )
        },
    )
    .await?;
    deployment_api::delete_deployment(
        &configuration,
        deployment_api::DeleteDeploymentParams {
            cascade: Some(true),
            ..deployment_api::DeleteDeploymentParams::new(deployment_id.to_owned())
        },
    )
    .await?;

    // --- README: timeouts
    use std::time::Duration;
    let quick = Configuration::builder()
        .base_url(url())
        .timeout(Duration::from_secs(5))
        .build()?;
    let version = version_api::get_rest_api_version(&quick).await?;
    println!("{version:?}");
    Ok(())
}
