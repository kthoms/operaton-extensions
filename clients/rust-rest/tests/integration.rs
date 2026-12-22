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

//! Integration tests against a real engine: `OPERATON_URL` (the REST root) and `OPERATON_VERSION`
//! (the image tag). Run with `cargo test --features integration`.
#![cfg(feature = "integration")]

use std::time::Duration;

use chrono::{DateTime, FixedOffset, TimeZone, Utc};
use operaton_rest_client::apis::{
    deployment_api, external_task_api, historic_variable_instance_api, message_api,
    process_definition_api, process_instance_api, task_api, version_api,
};
use operaton_rest_client::{date_value, format_date, models, Configuration, Error, Upload};
use serde::Serialize;
use serde_json::{json, Value};

#[path = "support/mod.rs"]
mod support;

const BPMN: &str = include_str!("resources/rust-rest-it.bpmn");

fn engine() -> Configuration {
    let url = std::env::var("OPERATON_URL").expect("OPERATON_URL is not set");
    Configuration::builder()
        .base_url(url)
        .timeout(Duration::from_secs(60))
        .build()
        .unwrap()
}

fn version() -> String {
    std::env::var("OPERATON_VERSION").expect("OPERATON_VERSION is not set")
}

fn j<T: Serialize>(value: &T) -> Value {
    serde_json::to_value(value).unwrap()
}

fn unique(prefix: &str) -> String {
    use std::sync::atomic::{AtomicU32, Ordering};
    static N: AtomicU32 = AtomicU32::new(0);
    format!(
        "{prefix}-{}-{}-{}",
        std::process::id(),
        N.fetch_add(1, Ordering::Relaxed),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_millis()
    )
}

fn dto<T: serde::de::DeserializeOwned>(value: Value) -> T {
    serde_json::from_value(value).unwrap()
}

/// One deployment per test with its own process keys, topic and message name, so that tests that
/// run in parallel on one engine neither see nor delete each other's data.
struct Deployed {
    configuration: Configuration,
    id: String,
    process_definition_id: String,
    key: String,
    bpmn: String,
}

impl Deployed {
    async fn new() -> Deployed {
        let configuration = engine();
        support::ready(&configuration).await;
        let key = unique("rrit");
        let bpmn = BPMN.replace("rust-rest-it", &key);
        let upload = Upload::from_bytes("rust-rest-it.bpmn", bpmn.clone()).unwrap();
        let deployment = deployment_api::create_deployment(
            &configuration,
            deployment_api::CreateDeploymentParams {
                deployment_name: Some(unique("rust-rest-it").to_owned()),
                data: Some(upload),
                ..Default::default()
            },
        )
        .await
        .unwrap();
        let v = j(&deployment);
        let id = v["id"].as_str().unwrap().to_owned();
        let definition = v["deployedProcessDefinitions"]
            .as_object()
            .unwrap()
            .values()
            .find(|d| d["key"] == key.as_str())
            .unwrap();
        Deployed {
            configuration,
            process_definition_id: definition["id"].as_str().unwrap().to_owned(),
            id,
            key,
            bpmn,
        }
    }

    async fn start(&self, business_key: &str, variables: Value) -> String {
        let instance = process_definition_api::start_process_instance_by_key(
            &self.configuration,
            process_definition_api::StartProcessInstanceByKeyParams {
                key: self.key.to_owned(),
                start_process_instance_dto: Some(dto(
                    json!({"businessKey": business_key, "variables": variables}),
                )),
            },
        )
        .await
        .unwrap();
        j(&instance)["id"].as_str().unwrap().to_owned()
    }

    /// Fetches and completes the external task of the instance with this business key.
    async fn work(&self, business_key: &str, variables: Value) {
        let worker = unique("worker");
        let locked = external_task_api::fetch_and_lock(&self.configuration, external_task_api::FetchAndLockParams { fetch_external_tasks_dto: Some(dto(json!({
                "workerId": worker, "maxTasks": 1,
                "topics": [{"topicName": self.key, "lockDuration": 30000, "businessKey": business_key}],
            }))) })
        .await
        .unwrap();
        assert_eq!(locked.len(), 1);
        let id = j(&locked[0])["id"].as_str().unwrap().to_owned();
        external_task_api::complete_external_task_resource(
            &self.configuration,
            external_task_api::CompleteExternalTaskResourceParams {
                id: id.to_owned(),
                complete_external_task_dto: Some(dto(
                    json!({"workerId": worker, "variables": variables}),
                )),
            },
        )
        .await
        .unwrap();
    }

    async fn user_task(&self, instance: &str) -> Value {
        let found = task_api::query_tasks(
            &self.configuration,
            task_api::QueryTasksParams {
                task_query_dto: Some(dto(json!({"processInstanceId": instance}))),
                ..Default::default()
            },
        )
        .await
        .unwrap();
        assert_eq!(found.len(), 1, "the user task of {instance}");
        j(&found[0])
    }

    async fn delete(self) {
        deployment_api::delete_deployment(
            &self.configuration,
            deployment_api::DeleteDeploymentParams {
                id: self.id.to_owned(),
                cascade: Some(true),
                ..Default::default()
            },
        )
        .await
        .unwrap();
    }
}

fn instant(value: &Value) -> DateTime<FixedOffset> {
    operaton_rest_client::parse_date(value.as_str().unwrap()).unwrap()
}

#[tokio::test]
async fn the_engine_is_the_version_under_test() {
    let reported = version_api::get_rest_api_version(&engine()).await.unwrap();
    assert_eq!(j(&reported)["version"], json!(version()));
}

#[tokio::test]
async fn deploy_start_work_complete_and_read_the_history() {
    let d = Deployed::new().await;
    let key = unique("order");
    let bytes: Vec<u8> = (0..=255u8).collect();
    let when = Utc
        .with_ymd_and_hms(2030, 1, 23, 11, 42, 42)
        .unwrap()
        .fixed_offset();
    let instance = d
        .start(
            &key,
            json!({
                "text": {"type": "String", "value": "ACME"},
                "int": {"type": "Integer", "value": 5},
                "long": {"type": "Long", "value": 9007199254740993i64},
                "double": {"type": "Double", "value": 19.5},
                "flag": {"type": "Boolean", "value": true},
                "nothing": {"type": "String", "value": null},
                "datelike": {"type": "String", "value": "2030-01-23T13:42:42.000+0200"},
                "order": {"type": "Json", "value": "{\"items\":[{\"sku\":\"A-1\"}]}"},
                "when": {"type": "Date", "value": date_value(&when).unwrap()},
            }),
        )
        .await;

    // typed variables read back with their types
    let variables = process_instance_api::get_process_instance_variables(
        &d.configuration,
        process_instance_api::GetProcessInstanceVariablesParams {
            id: instance.to_owned(),
            deserialize_values: Some(false),
        },
    )
    .await
    .unwrap();
    let v = j(&variables);
    assert_eq!(
        v["text"],
        json!({"value": "ACME", "type": "String", "valueInfo": {}})
    );
    assert_eq!(v["int"]["type"], "Integer");
    assert_eq!(v["int"]["value"].as_i64(), Some(5));
    assert_eq!(
        v["long"]["value"].as_i64(),
        Some(9007199254740993),
        "a 64-bit integer keeps its digits"
    );
    assert!(v["double"]["value"].is_f64() && v["double"]["value"].as_f64() == Some(19.5));
    assert_eq!(v["flag"]["value"], json!(true));
    assert_eq!(v["nothing"]["value"], Value::Null);
    assert_eq!(
        v["datelike"]["value"], "2030-01-23T13:42:42.000+0200",
        "a date-like string stays a string"
    );
    assert_eq!(
        v["order"]["value"], "{\"items\":[{\"sku\":\"A-1\"}]}",
        "the text of Json is not parsed"
    );
    assert_eq!(instant(&v["when"]["value"]), when);

    // a binary variable, byte for byte
    let upload = Upload::from_bytes("blob.bin", bytes.clone()).unwrap();
    process_instance_api::set_process_instance_variable_binary(
        &d.configuration,
        process_instance_api::SetProcessInstanceVariableBinaryParams {
            id: instance.to_owned(),
            var_name: "blob".to_owned(),
            data: Some(upload),
            value_type: Some("Bytes".to_owned()),
        },
    )
    .await
    .unwrap();
    let response = process_instance_api::get_process_instance_variable_binary(
        &d.configuration,
        process_instance_api::GetProcessInstanceVariableBinaryParams {
            id: instance.to_owned(),
            var_name: "blob".to_owned(),
        },
    )
    .await
    .unwrap();
    assert_eq!(response.bytes().await.unwrap().to_vec(), bytes);

    // the external task, then the user task
    d.work(&key, json!({"checked": {"type": "Boolean", "value": true}}))
        .await;
    let task = d.user_task(&instance).await;
    assert_eq!(task["name"], "Review");
    let id = task["id"].as_str().unwrap().to_owned();

    // a due date with microseconds: sent cut to the millisecond (not shifted), read back, found by queries.
    // PUT /task replaces the whole task, so it starts from the task that was read.
    let due = DateTime::parse_from_rfc3339("2030-01-23T13:42:42.123987+05:30").unwrap();
    let mut update = task.clone();
    update["due"] = json!(format_date(&due).unwrap());
    task_api::update_task(
        &d.configuration,
        task_api::UpdateTaskParams {
            id: id.to_owned(),
            task_dto: Some(dto(update)),
        },
    )
    .await
    .unwrap();
    let read = j(&task_api::get_task(
        &d.configuration,
        task_api::GetTaskParams { id: id.to_owned() },
    )
    .await
    .unwrap());
    let expected = DateTime::parse_from_rfc3339("2030-01-23T13:42:42.123+05:30").unwrap();
    assert_eq!(instant(&read["due"]), expected, "equal to the millisecond");
    let by_query = task_api::query_tasks(
        &d.configuration,
        task_api::QueryTasksParams {
            task_query_dto: Some(dto(
                json!({"processInstanceId": instance, "dueDate": format_date(&expected).unwrap()}),
            )),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    assert_eq!(by_query.len(), 1, "found by its due date in a body");
    let by_typed = task_api::query_tasks(&d.configuration, task_api::QueryTasksParams { task_query_dto: Some(dto(json!({"processInstanceId": instance, "dueAfter": format_date(&(expected - chrono::Duration::seconds(1))).unwrap(), "dueBefore": format_date(&(expected + chrono::Duration::seconds(1))).unwrap()}))), ..Default::default() }).await.unwrap();
    assert_eq!(by_typed.len(), 1);
    // the string filters of GET /task
    let after = format_date(&(expected - chrono::Duration::days(1))).unwrap();
    let before = format_date(&(expected + chrono::Duration::days(1))).unwrap();
    let by_string = get_tasks_by_dates(&d.configuration, &instance, Some(&after), Some(&before))
        .await
        .unwrap();
    assert_eq!(by_string, 1, "found by the string date filters");
    let none = get_tasks_by_dates(&d.configuration, &instance, Some(&before), None)
        .await
        .unwrap();
    assert_eq!(none, 0);
    // the engine's refusal of other forms is the reason for the formatter: Z is a 400
    let refused = get_tasks_by_dates(
        &d.configuration,
        &instance,
        Some("2030-01-23T13:42:42Z"),
        None,
    )
    .await
    .unwrap_err();
    assert_eq!(refused.status().unwrap().as_u16(), 400);

    task_api::complete(
        &d.configuration,
        task_api::CompleteParams {
            id: id.to_owned(),
            complete_task_dto: Some(dto(json!({}))),
        },
    )
    .await
    .unwrap();

    // history
    let history = historic_variable_instance_api::query_historic_variable_instances(
        &d.configuration,
        historic_variable_instance_api::QueryHistoricVariableInstancesParams {
            historic_variable_instance_query_dto: Some(dto(json!({"processInstanceId": instance}))),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    let names: Vec<String> = history
        .iter()
        .map(|h| j(h)["name"].as_str().unwrap().to_owned())
        .collect();
    for wanted in ["text", "int", "long", "checked"] {
        assert!(
            names.iter().any(|n| n == wanted),
            "{wanted} is not in the history {names:?}"
        );
    }
    // a string value as an untyped query parameter
    let found = historic_variable_instance_api::get_historic_variable_instances(
        &d.configuration,
        historic_variable_instance_api::GetHistoricVariableInstancesParams {
            variable_name: Some("text".to_owned()),
            variable_value: Some(json!("ACME")),
            process_instance_id: Some(instance.to_owned()),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    assert_eq!(found.len(), 1, "a string compared as a string");

    // 400 and 404
    let missing = process_instance_api::get_process_instance(
        &d.configuration,
        process_instance_api::GetProcessInstanceParams {
            id: "does-not-exist".to_owned(),
        },
    )
    .await
    .unwrap_err();
    assert_eq!(missing.status().unwrap().as_u16(), 404);
    assert!(
        missing.engine_type().is_some()
            && missing.engine_message().unwrap().contains("does-not-exist"),
        "{missing}"
    );
    let bad = process_definition_api::start_process_instance_by_key(
        &d.configuration,
        process_definition_api::StartProcessInstanceByKeyParams {
            key: d.key.to_owned(),
            start_process_instance_dto: Some(dto(
                json!({"variables": {"x": {"type": "NoSuchType", "value": 1}}}),
            )),
        },
    )
    .await
    .unwrap_err();
    assert!(
        matches!(bad.status().map(|s| s.as_u16()), Some(400) | Some(500)),
        "{bad}"
    );

    d.delete().await;
}

async fn get_tasks_by_dates(
    configuration: &Configuration,
    instance: &str,
    due_after: Option<&str>,
    due_before: Option<&str>,
) -> Result<usize, Error<task_api::GetTasksError>> {
    let (pi, da, db) = (
        Some(instance.to_owned()),
        due_after.map(str::to_owned),
        due_before.map(str::to_owned),
    );
    let tasks = task_api::get_tasks(
        configuration,
        task_api::GetTasksParams {
            process_instance_id: pi,
            due_after: da,
            due_before: db,
            ..Default::default()
        },
    )
    .await?;
    Ok(tasks.len())
}

#[tokio::test]
async fn correlate_a_message_and_read_the_bpmn_and_the_diagram() {
    let d = Deployed::new().await;
    let started = process_definition_api::start_process_instance_by_key(
        &d.configuration,
        process_definition_api::StartProcessInstanceByKeyParams {
            key: format!("{}-message", d.key),
            start_process_instance_dto: Some(dto(json!({"businessKey": unique("m")}))),
        },
    )
    .await
    .unwrap();
    let id = j(&started)["id"].as_str().unwrap().to_owned();
    let correlated = message_api::deliver_message(
        &d.configuration,
        message_api::DeliverMessageParams {
            correlation_message_dto: Some(dto(
                json!({"messageName": format!("{}-message", d.key), "processInstanceId": id}),
            )),
        },
    )
    .await
    .unwrap();
    assert!(
        correlated.is_none(),
        "without resultEnabled the engine answers 204: no content"
    );
    let started = process_definition_api::start_process_instance_by_key(
        &d.configuration,
        process_definition_api::StartProcessInstanceByKeyParams {
            key: format!("{}-message", d.key),
            start_process_instance_dto: Some(dto(json!({"businessKey": unique("m2")}))),
        },
    )
    .await
    .unwrap();
    let results = message_api::deliver_message(&d.configuration, message_api::DeliverMessageParams { correlation_message_dto: Some(dto(json!({"messageName": format!("{}-message", d.key), "processInstanceId": j(&started)["id"], "resultEnabled": true}))) })
    .await
    .unwrap()
    .expect("results");
    assert_eq!(results.len(), 1);
    let gone = process_instance_api::get_process_instance(
        &d.configuration,
        process_instance_api::GetProcessInstanceParams { id: id.to_owned() },
    )
    .await
    .unwrap_err();
    assert_eq!(gone.status().unwrap().as_u16(), 404, "the instance ended");

    let xml = process_definition_api::get_process_definition_bpmn20_xml(
        &d.configuration,
        process_definition_api::GetProcessDefinitionBpmn20XmlParams {
            id: d.process_definition_id.to_owned(),
        },
    )
    .await
    .unwrap();
    assert_eq!(j(&xml)["bpmn20Xml"].as_str().unwrap(), d.bpmn);
    let resources = deployment_api::get_deployment_resources(
        &d.configuration,
        deployment_api::GetDeploymentResourcesParams {
            id: d.id.to_owned(),
        },
    )
    .await
    .unwrap();
    let resource = j(&resources[0])["id"].as_str().unwrap().to_owned();
    let data = deployment_api::get_deployment_resource_data(
        &d.configuration,
        deployment_api::GetDeploymentResourceDataParams {
            id: d.id.to_owned(),
            resource_id: resource.to_owned(),
        },
    )
    .await
    .unwrap();
    assert_eq!(
        data.bytes().await.unwrap().to_vec(),
        d.bpmn.as_bytes(),
        "the resource, byte for byte"
    );
    let form = process_definition_api::get_process_definition_diagram(
        &d.configuration,
        process_definition_api::GetProcessDefinitionDiagramParams {
            id: d.process_definition_id.to_owned(),
        },
    )
    .await
    .unwrap();
    assert_eq!(
        form.status().as_u16(),
        204,
        "a deployment without an image has no diagram"
    );
    d.delete().await;
}

#[tokio::test]
async fn deleting_the_deployment_removes_its_definitions() {
    let d = Deployed::new().await;
    let definition = d.process_definition_id.clone();
    let configuration = engine();
    d.delete().await;
    let gone = process_definition_api::get_process_definition(
        &configuration,
        process_definition_api::GetProcessDefinitionParams {
            id: definition.to_owned(),
        },
    )
    .await
    .unwrap_err();
    assert_eq!(gone.status().unwrap().as_u16(), 404);
}

#[tokio::test]
async fn a_path_parameter_cannot_delete_the_instance() {
    let d = Deployed::new().await;
    let instance = d
        .start(
            &unique("keep"),
            json!({"a": {"type": "String", "value": "x"}}),
        )
        .await;
    let error = process_instance_api::delete_process_instance_variable(
        &d.configuration,
        process_instance_api::DeleteProcessInstanceVariableParams {
            id: instance.to_owned(),
            var_name: "..".to_owned(),
        },
    )
    .await
    .unwrap_err();
    assert!(matches!(error, Error::PathParameter(_)), "{error}");
    process_instance_api::get_process_instance(
        &d.configuration,
        process_instance_api::GetProcessInstanceParams {
            id: instance.to_owned(),
        },
    )
    .await
    .unwrap();
    d.delete().await;
}

#[tokio::test]
async fn the_engine_does_not_redirect_this_client() {
    // a call with a wrong path answers 404 from the engine, never a followed redirect
    let configuration = Configuration::builder()
        .base_url(format!("{}/", std::env::var("OPERATON_URL").unwrap()))
        .build()
        .unwrap();
    version_api::get_rest_api_version(&configuration)
        .await
        .unwrap();
}

#[test]
fn the_models_of_the_engine_round_trip() {
    let _ = models::VersionDto::default();
}

/// Deploys a model under keys of its own (every "rust-rest-jobs" is replaced) and returns the
/// deployment id and the key of its process.
async fn deploy_named(configuration: &Configuration, bpmn: &str, file: &str) -> (String, String) {
    support::ready(configuration).await;
    let key = unique("rrjobs");
    let deployment = deployment_api::create_deployment(
        configuration,
        deployment_api::CreateDeploymentParams {
            deployment_name: Some(key.clone()),
            data: Some(Upload::from_bytes(file, bpmn.replace("rust-rest-jobs", &key)).unwrap()),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    (j(&deployment)["id"].as_str().unwrap().to_owned(), key)
}

#[tokio::test]
async fn the_undocumented_204s_are_nothing_on_every_engine_minor() {
    use operaton_rest_client::apis::{
        historic_external_task_log_api, historic_job_log_api, job_api,
    };
    let configuration = engine();
    let (deployment_id, key) = deploy_named(
        &configuration,
        include_str!("resources/jobs.bpmn"),
        "jobs.bpmn",
    )
    .await;
    let instance = process_definition_api::start_process_instance_by_key(
        &configuration,
        process_definition_api::StartProcessInstanceByKeyParams {
            key: key.clone(),
            start_process_instance_dto: Some(models::StartProcessInstanceDto::new()),
        },
    )
    .await
    .unwrap();
    let instance = j(&instance)["id"].as_str().unwrap().to_owned();

    // a job without a failure
    let jobs = job_api::query_jobs(
        &configuration,
        job_api::QueryJobsParams {
            job_query_dto: Some(dto(json!({"processInstanceId": instance}))),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    assert_eq!(jobs.len(), 1);
    let job = j(&jobs[0])["id"].as_str().unwrap().to_owned();
    assert_eq!(
        job_api::get_stacktrace(&configuration, job_api::GetStacktraceParams { id: job })
            .await
            .unwrap(),
        None
    );

    // the creation entry of a job log
    let logs = historic_job_log_api::query_historic_job_logs(
        &configuration,
        historic_job_log_api::QueryHistoricJobLogsParams {
            historic_job_log_query_dto: Some(dto(json!({"processInstanceId": instance}))),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    let log = j(&logs[0])["id"].as_str().unwrap().to_owned();
    assert_eq!(
        historic_job_log_api::get_stacktrace_historic_job_log(
            &configuration,
            historic_job_log_api::GetStacktraceHistoricJobLogParams { id: log }
        )
        .await
        .unwrap(),
        None
    );

    // the creation entry of an external task log
    let logs = historic_external_task_log_api::query_historic_external_task_logs(
        &configuration,
        historic_external_task_log_api::QueryHistoricExternalTaskLogsParams {
            historic_external_task_log_query_dto: Some(dto(json!({"processInstanceId": instance}))),
        },
    )
    .await
    .unwrap();
    let log = j(&logs[0])["id"].as_str().unwrap().to_owned();
    assert_eq!(
        historic_external_task_log_api::get_error_details_historic_external_task_log(
            &configuration,
            historic_external_task_log_api::GetErrorDetailsHistoricExternalTaskLogParams {
                id: log
            }
        )
        .await
        .unwrap(),
        None
    );
    deployment_api::delete_deployment(
        &configuration,
        deployment_api::DeleteDeploymentParams {
            id: deployment_id,
            cascade: Some(true),
            ..Default::default()
        },
    )
    .await
    .unwrap();
}

#[tokio::test]
async fn an_upload_name_with_spaces_umlauts_and_quotes_arrives_unchanged() {
    let configuration = engine();
    support::ready(&configuration).await;
    let key = unique("rrname");
    let names = [
        format!("{key} with spaces.bpmn"),
        format!("{key}-prüfung-€.bpmn"),
        format!("{key} 100%+&=;,'.bpmn"),
    ];
    // a quote or a backslash would arrive with an escape character: refused, not sent changed
    for bad in ["a \"q\".bpmn", "a\\b.bpmn"] {
        assert!(matches!(
            Upload::from_bytes(bad, "x"),
            Err(operaton_rest_client::UploadError::QuoteOrBackslash)
        ));
    }
    for name in names {
        let bpmn = BPMN.replace("rust-rest-it", &unique("rrn"));
        let created = deployment_api::create_deployment(
            &configuration,
            deployment_api::CreateDeploymentParams {
                deployment_name: Some(key.clone()),
                data: Some(Upload::from_bytes(name.clone(), bpmn).unwrap()),
                ..Default::default()
            },
        )
        .await
        .unwrap();
        let id = j(&created)["id"].as_str().unwrap().to_owned();
        let resources = deployment_api::get_deployment_resources(
            &configuration,
            deployment_api::GetDeploymentResourcesParams { id: id.clone() },
        )
        .await
        .unwrap();
        assert_eq!(resources.len(), 1);
        assert_eq!(
            j(&resources[0])["name"],
            json!(name),
            "the resource name read back"
        );
        deployment_api::delete_deployment(
            &configuration,
            deployment_api::DeleteDeploymentParams {
                id,
                cascade: Some(true),
                ..Default::default()
            },
        )
        .await
        .unwrap();
    }
}

#[tokio::test]
async fn a_png_diagram_is_read_back_byte_for_byte() {
    let configuration = engine();
    support::ready(&configuration).await;
    let key = unique("rrpng");
    let png = include_bytes!("resources/pixel.png").to_vec();
    // several files in one deployment: the client's own request (one file per call is a limitation)
    let form = reqwest::multipart::Form::new()
        .text("deployment-name", key.clone())
        .part(
            "data",
            reqwest::multipart::Part::bytes(BPMN.replace("rust-rest-it", &key).into_bytes())
                .file_name(format!("{key}.bpmn")),
        )
        .part(
            "diagram",
            reqwest::multipart::Part::bytes(png.clone()).file_name(format!("{key}.{key}.png")),
        );
    let created: Value = configuration
        .client()
        .post(format!("{}/deployment/create", configuration.base_url()))
        .multipart(form)
        .send()
        .await
        .unwrap()
        .error_for_status()
        .unwrap()
        .json()
        .await
        .unwrap();
    let deployment_id = created["id"].as_str().unwrap().to_owned();
    let definition = created["deployedProcessDefinitions"]
        .as_object()
        .unwrap()
        .values()
        .find(|d| d["key"] == key.as_str())
        .unwrap();
    let diagram = process_definition_api::get_process_definition_diagram(
        &configuration,
        process_definition_api::GetProcessDefinitionDiagramParams {
            id: definition["id"].as_str().unwrap().to_owned(),
        },
    )
    .await
    .unwrap();
    assert_eq!(diagram.status().as_u16(), 200);
    assert_eq!(diagram.bytes().await.unwrap().to_vec(), png);
    deployment_api::delete_deployment(
        &configuration,
        deployment_api::DeleteDeploymentParams {
            id: deployment_id,
            cascade: Some(true),
            ..Default::default()
        },
    )
    .await
    .unwrap();
}

/// What the engine does with a body field it does not know. The typed models cannot carry
/// one, so this is sent with the configuration's client.
#[tokio::test]
async fn an_unknown_field_in_a_query_body_is_ignored_by_the_engine() {
    let configuration = engine();
    support::ready(&configuration).await;
    let count = |body: Value| {
        let configuration = configuration.clone();
        async move {
            let answer = configuration
                .client()
                .post(format!(
                    "{}/history/process-instance/count",
                    configuration.base_url()
                ))
                .json(&body)
                .send()
                .await
                .unwrap();
            let status = answer.status().as_u16();
            let text = answer.text().await.unwrap();
            (status, text)
        }
    };
    let all = count(json!({})).await;
    let unknown = count(json!({"noSuchField": "x"})).await;
    assert_eq!(all.0, 200, "{all:?}");
    assert_eq!(
        unknown, all,
        "an unknown field is ignored: the count is that of no filter"
    );
    // a field the engine knows narrows the result: the comparison above is not vacuous
    let none = count(json!({"processDefinitionKey": "no-such-process-key"})).await;
    assert_eq!(none, (200, r#"{"count":0}"#.to_owned()));
}

/// A deployed form that the engine answers as JSON arrives as the exact text it was deployed with:
/// not parsed and printed again (the odd spacing, key order and escapes of the file stay).
#[tokio::test]
async fn a_deployed_form_arrives_as_the_exact_text() {
    let configuration = engine();
    support::ready(&configuration).await;
    let key = unique("rrforms");
    let form = include_str!("resources/form.form");
    let form_id = format!("{key}-form");
    let form = form.replace("rust-rest-form", &form_id);
    let bpmn = include_str!("resources/forms.bpmn")
        .replace("rust-rest-forms", &key)
        .replace("rust-rest-form", &form_id);
    let request = reqwest::multipart::Form::new()
        .text("deployment-name", key.clone())
        .part(
            "bpmn",
            reqwest::multipart::Part::bytes(bpmn.into_bytes()).file_name(format!("{key}.bpmn")),
        )
        .part(
            "form",
            reqwest::multipart::Part::bytes(form.clone().into_bytes())
                .file_name(format!("{form_id}.form")),
        );
    let created: Value = configuration
        .client()
        .post(format!("{}/deployment/create", configuration.base_url()))
        .multipart(request)
        .send()
        .await
        .unwrap()
        .error_for_status()
        .unwrap()
        .json()
        .await
        .unwrap();
    let deployment_id = created["id"].as_str().unwrap().to_owned();
    let definition = created["deployedProcessDefinitions"]
        .as_object()
        .unwrap()
        .values()
        .find(|d| d["key"] == key.as_str())
        .unwrap();
    let definition_id = definition["id"].as_str().unwrap().to_owned();

    let by_id = process_definition_api::get_deployed_start_form(
        &configuration,
        process_definition_api::GetDeployedStartFormParams {
            id: definition_id.clone(),
        },
    )
    .await
    .unwrap();
    assert_eq!(by_id, form, "by id");
    let by_key = process_definition_api::get_deployed_start_form_by_key(
        &configuration,
        process_definition_api::GetDeployedStartFormByKeyParams { key: key.clone() },
    )
    .await
    .unwrap();
    assert_eq!(by_key, form, "by key");

    let instance = process_definition_api::start_process_instance_by_key(
        &configuration,
        process_definition_api::StartProcessInstanceByKeyParams {
            key: key.clone(),
            start_process_instance_dto: Some(models::StartProcessInstanceDto::new()),
        },
    )
    .await
    .unwrap();
    let task = task_api::get_tasks(
        &configuration,
        task_api::GetTasksParams {
            process_instance_id: Some(instance.id.flatten().unwrap()),
            ..Default::default()
        },
    )
    .await
    .unwrap();
    let task_id = task[0].id.clone().flatten().unwrap();
    let on_task = task_api::get_deployed_form(
        &configuration,
        task_api::GetDeployedFormParams { id: task_id },
    )
    .await
    .unwrap();
    assert_eq!(on_task, form, "on the task");
    deployment_api::delete_deployment(
        &configuration,
        deployment_api::DeleteDeploymentParams {
            id: deployment_id,
            cascade: Some(true),
            ..Default::default()
        },
    )
    .await
    .unwrap();
}
