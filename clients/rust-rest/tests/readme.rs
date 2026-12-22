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
        None,
        None,
        None,
        None,
        Some(&key),
        None,
        Some(upload),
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
    let started =
        process_definition_api::start_process_instance_by_key(&configuration, &hello, Some(start))
            .await?;
    let id = serde_json::to_value(&started)?["id"]
        .as_str()
        .unwrap_or_default()
        .to_owned();

    let variables =
        process_instance_api::get_process_instance_variables(&configuration, &id, Some(false))
            .await?;
    let serial = variables["serial"].value.clone().flatten();
    assert_eq!(serial, Some(json!(9007199254740993i64)));
    assert_eq!(
        variables["dueText"].value.clone().flatten(),
        Some(json!("2030-01-23T13:42:42.000+0200"))
    );

    // --- README: dates
    use chrono::DateTime;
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
    let locked = operaton_rest_client::apis::external_task_api::fetch_and_lock(
        &configuration,
        Some(serde_json::from_value(json!({"workerId": worker, "maxTasks": 1, "topics": [{"topicName": hello, "lockDuration": 30000, "processInstanceId": id}]}))?),
    )
    .await?;
    let task_id = serde_json::to_value(&locked[0])?["id"]
        .as_str()
        .unwrap_or_default()
        .to_owned();
    operaton_rest_client::apis::external_task_api::complete_external_task_resource(
        &configuration,
        &task_id,
        Some(serde_json::from_value(json!({"workerId": worker}))?),
    )
    .await?;

    let query: models::TaskQueryDto =
        serde_json::from_value(json!({ "processInstanceId": instance_id }))?;
    let found = task_api::query_tasks(&configuration, None, None, Some(query)).await?;
    let mut task = serde_json::to_value(&found[0])?;
    task["due"] = json!(format_date(&due)?);
    let task_id = task["id"].as_str().unwrap_or_default().to_owned();
    task_api::update_task(
        &configuration,
        &task_id,
        Some(serde_json::from_value(task)?),
    )
    .await?;

    // the value of a Date variable is an untyped JSON value: date_value writes it in the engine's form
    let when = date_value(&due)?;
    assert_eq!(when, json!("2030-01-23T13:42:42.123+0530"));

    deployment_api::delete_deployment(&configuration, &deployment_id, Some(true), None, None)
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
    match process_instance_api::get_process_instance(&configuration, "does-not-exist").await {
        Err(error @ Error::ResponseError(_)) => {
            assert_eq!(error.status().map(|s| s.as_u16()), Some(404));
            println!("{:?}", error.engine_type());
            println!("{:?}", error.engine_message());
            println!("{:?}", error.body());
            assert!(error
                .engine_message()
                .unwrap_or_default()
                .contains("does-not-exist"));
        }
        Err(other) => return Err(other.into()),
        Ok(instance) => panic!("{instance:?}"),
    }

    // --- README: binary data and uploads
    let (deployment_id, key) = deploy(&configuration, "binary").await;
    let diagram =
        process_definition_api::get_process_definition_diagram_by_key(&configuration, &key).await?;
    if diagram.status() != 204 {
        let bytes = diagram.bytes().await?;
        println!("{} bytes", bytes.len());
    } else {
        println!("no diagram");
    }
    let started = process_definition_api::start_process_instance_by_key(
        &configuration,
        &key,
        Some(models::StartProcessInstanceDto::new()),
    )
    .await?;
    let id = serde_json::to_value(&started)?["id"]
        .as_str()
        .unwrap_or_default()
        .to_owned();
    let pdf_bytes = b"%PDF-1.4 not really".to_vec();
    let attachment =
        Upload::from_bytes("scan.pdf", pdf_bytes.clone())?.media_type("application/pdf")?;
    process_instance_api::set_process_instance_variable_binary(
        &configuration,
        &id,
        "attachment",
        Some(attachment),
        Some("File"),
    )
    .await?;
    let back = process_instance_api::get_process_instance_variable_binary(
        &configuration,
        &id,
        "attachment",
    )
    .await?;
    assert_eq!(back.bytes().await?.to_vec(), pdf_bytes);
    let dir = std::env::temp_dir().join(format!("rust-rest-readme-{}", std::process::id()));
    std::fs::create_dir_all(&dir)?;
    let file = dir.join("order.bpmn");
    std::fs::write(&file, BPMN.replace("rust-rest-it", &format!("{key}-file")))?;
    let from_file = Upload::from_path(&file).await?;
    deployment_api::create_deployment(
        &configuration,
        None,
        None,
        None,
        None,
        Some("orders"),
        None,
        Some(from_file),
    )
    .await?;
    std::fs::remove_dir_all(&dir)?;
    deployment_api::delete_deployment(&configuration, &deployment_id, Some(true), None, None)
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
