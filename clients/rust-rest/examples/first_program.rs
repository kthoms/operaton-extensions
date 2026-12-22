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

//! The first program of the README: deploy, start, complete a task. Needs an engine on
//! `http://localhost:8080/engine-rest`; run it with `cargo run --example first_program`.

use operaton_rest_client::apis::{deployment_api, process_definition_api, task_api};
use operaton_rest_client::{models, Configuration, Upload};
use serde_json::json;

const BPMN: &str = r#"<?xml version="1.0" encoding="UTF-8"?>
<bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                  xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                  targetNamespace="http://example.org/hello">
  <bpmn:process id="hello" isExecutable="true" operaton:historyTimeToLive="1">
    <bpmn:startEvent id="start" />
    <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="greet" />
    <bpmn:userTask id="greet" name="Say hello" />
    <bpmn:sequenceFlow id="f2" sourceRef="greet" targetRef="end" />
    <bpmn:endEvent id="end" />
  </bpmn:process>
</bpmn:definitions>"#;

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let configuration = Configuration::new("http://localhost:8080/engine-rest")?;

    // deploy: the upload keeps its file name
    let deployment = deployment_api::create_deployment(
        &configuration,
        None,
        None,
        None,
        None,
        Some("hello"),
        None,
        Some(Upload::from_bytes("hello.bpmn", BPMN)?),
    )
    .await?;
    let deployment_id = serde_json::to_value(&deployment)?["id"]
        .as_str()
        .unwrap_or_default()
        .to_owned();

    // start an instance with a typed variable
    let start: models::StartProcessInstanceDto = serde_json::from_value(json!({
        "variables": { "greeting": { "value": "Hello", "type": "String" } }
    }))?;
    let instance =
        process_definition_api::start_process_instance_by_key(&configuration, "hello", Some(start))
            .await?;
    let instance_id = serde_json::to_value(&instance)?["id"]
        .as_str()
        .unwrap_or_default()
        .to_owned();

    // find and complete its task
    let query: models::TaskQueryDto =
        serde_json::from_value(json!({ "processInstanceId": instance_id }))?;
    let tasks = task_api::query_tasks(&configuration, None, None, Some(query)).await?;
    let task = serde_json::to_value(&tasks[0])?;
    println!("task {} created at {}", task["name"], task["created"]);
    task_api::complete(
        &configuration,
        task["id"].as_str().unwrap_or_default(),
        Some(models::CompleteTaskDto::new()),
    )
    .await?;

    deployment_api::delete_deployment(&configuration, &deployment_id, Some(true), None, None)
        .await?;
    println!("done");
    Ok(())
}
