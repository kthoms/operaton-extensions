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
use operaton_rest_client::serde_json::{self, json};
use operaton_rest_client::{models, Configuration, Upload};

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
        deployment_api::CreateDeploymentParams {
            deployment_name: Some("hello".to_owned()),
            data: Some(Upload::from_bytes("hello.bpmn", BPMN)?),
            ..Default::default()
        },
    )
    .await?;
    // the models have `Option<Option<T>>` fields: the outer Option is "the property is there"
    let deployment_id = deployment.id.flatten().ok_or("the deployment has no id")?;

    // start an instance with a typed variable
    let start: models::StartProcessInstanceDto = serde_json::from_value(json!({
        "variables": { "greeting": { "value": "Hello", "type": "String" } }
    }))?;
    let instance = process_definition_api::start_process_instance_by_key(
        &configuration,
        process_definition_api::StartProcessInstanceByKeyParams {
            start_process_instance_dto: Some(start),
            ..process_definition_api::StartProcessInstanceByKeyParams::new("hello".to_owned())
        },
    )
    .await?;
    let instance_id = instance.id.flatten().ok_or("the instance has no id")?;

    // find and complete its task
    let query: models::TaskQueryDto =
        serde_json::from_value(json!({ "processInstanceId": instance_id }))?;
    let tasks = task_api::query_tasks(
        &configuration,
        task_api::QueryTasksParams {
            task_query_dto: Some(query),
            ..Default::default()
        },
    )
    .await?;
    let task = tasks.first().ok_or("the instance has no task")?;
    let task_id = task.id.clone().flatten().ok_or("the task has no id")?;
    println!("task {:?} created at {:?}", task.name, task.created);
    task_api::complete(
        &configuration,
        task_api::CompleteParams {
            complete_task_dto: Some(models::CompleteTaskDto::new()),
            ..task_api::CompleteParams::new(task_id)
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
    println!("done");
    Ok(())
}
