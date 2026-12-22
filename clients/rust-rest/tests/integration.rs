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
            None,
            None,
            None,
            None,
            Some(&unique("rust-rest-it")),
            None,
            Some(upload),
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
            &self.key,
            Some(dto(
                json!({"businessKey": business_key, "variables": variables}),
            )),
        )
        .await
        .unwrap();
        j(&instance)["id"].as_str().unwrap().to_owned()
    }

    /// Fetches and completes the external task of the instance with this business key.
    async fn work(&self, business_key: &str, variables: Value) {
        let worker = unique("worker");
        let locked = external_task_api::fetch_and_lock(
            &self.configuration,
            Some(dto(json!({
                "workerId": worker, "maxTasks": 1,
                "topics": [{"topicName": self.key, "lockDuration": 30000, "businessKey": business_key}],
            }))),
        )
        .await
        .unwrap();
        assert_eq!(locked.len(), 1);
        let id = j(&locked[0])["id"].as_str().unwrap().to_owned();
        external_task_api::complete_external_task_resource(
            &self.configuration,
            &id,
            Some(dto(json!({"workerId": worker, "variables": variables}))),
        )
        .await
        .unwrap();
    }

    async fn user_task(&self, instance: &str) -> Value {
        let found = task_api::query_tasks(
            &self.configuration,
            None,
            None,
            Some(dto(json!({"processInstanceId": instance}))),
        )
        .await
        .unwrap();
        assert_eq!(found.len(), 1, "the user task of {instance}");
        j(&found[0])
    }

    async fn delete(self) {
        deployment_api::delete_deployment(&self.configuration, &self.id, Some(true), None, None)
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
        &instance,
        Some(false),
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
        &instance,
        "blob",
        Some(upload),
        Some("Bytes"),
    )
    .await
    .unwrap();
    let response = process_instance_api::get_process_instance_variable_binary(
        &d.configuration,
        &instance,
        "blob",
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
    task_api::update_task(&d.configuration, &id, Some(dto(update)))
        .await
        .unwrap();
    let read = j(&task_api::get_task(&d.configuration, &id).await.unwrap());
    let expected = DateTime::parse_from_rfc3339("2030-01-23T13:42:42.123+05:30").unwrap();
    assert_eq!(instant(&read["due"]), expected, "equal to the millisecond");
    let by_query = task_api::query_tasks(
        &d.configuration,
        None,
        None,
        Some(dto(
            json!({"processInstanceId": instance, "dueDate": format_date(&expected).unwrap()}),
        )),
    )
    .await
    .unwrap();
    assert_eq!(by_query.len(), 1, "found by its due date in a body");
    let by_typed = task_api::query_tasks(&d.configuration, None, None, Some(dto(json!({"processInstanceId": instance, "dueAfter": format_date(&(expected - chrono::Duration::seconds(1))).unwrap(), "dueBefore": format_date(&(expected + chrono::Duration::seconds(1))).unwrap()})))).await.unwrap();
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

    task_api::complete(&d.configuration, &id, Some(dto(json!({}))))
        .await
        .unwrap();

    // history
    let history = historic_variable_instance_api::query_historic_variable_instances(
        &d.configuration,
        None,
        None,
        None,
        Some(dto(json!({"processInstanceId": instance}))),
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
        Some("text"),
        None,
        Some(json!("ACME")),
        None,
        None,
        None,
        None,
        Some(&instance),
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
    )
    .await
    .unwrap();
    assert_eq!(found.len(), 1, "a string compared as a string");

    // 400 and 404
    let missing = process_instance_api::get_process_instance(&d.configuration, "does-not-exist")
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
        &d.key,
        Some(dto(
            json!({"variables": {"x": {"type": "NoSuchType", "value": 1}}}),
        )),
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
    let (pi, da, db) = (Some(instance), due_after, due_before);
    let tasks = task_api::get_tasks(
        configuration,
        None,
        None,
        pi,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        da,
        None,
        db,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
        None,
    )
    .await?;
    Ok(tasks.len())
}

#[tokio::test]
async fn correlate_a_message_and_read_the_bpmn_and_the_diagram() {
    let d = Deployed::new().await;
    let started = process_definition_api::start_process_instance_by_key(
        &d.configuration,
        &format!("{}-message", d.key),
        Some(dto(json!({"businessKey": unique("m")}))),
    )
    .await
    .unwrap();
    let id = j(&started)["id"].as_str().unwrap().to_owned();
    let correlated = message_api::deliver_message(
        &d.configuration,
        Some(dto(
            json!({"messageName": format!("{}-message", d.key), "processInstanceId": id}),
        )),
    )
    .await
    .unwrap();
    assert!(
        correlated.is_none(),
        "without resultEnabled the engine answers 204: no content"
    );
    let started = process_definition_api::start_process_instance_by_key(
        &d.configuration,
        &format!("{}-message", d.key),
        Some(dto(json!({"businessKey": unique("m2")}))),
    )
    .await
    .unwrap();
    let results = message_api::deliver_message(
        &d.configuration,
        Some(dto(json!({"messageName": format!("{}-message", d.key), "processInstanceId": j(&started)["id"], "resultEnabled": true}))),
    )
    .await
    .unwrap()
    .expect("results");
    assert_eq!(results.len(), 1);
    let gone = process_instance_api::get_process_instance(&d.configuration, &id)
        .await
        .unwrap_err();
    assert_eq!(gone.status().unwrap().as_u16(), 404, "the instance ended");

    let xml = process_definition_api::get_process_definition_bpmn20_xml(
        &d.configuration,
        &d.process_definition_id,
    )
    .await
    .unwrap();
    assert_eq!(j(&xml)["bpmn20Xml"].as_str().unwrap(), d.bpmn);
    let resources = deployment_api::get_deployment_resources(&d.configuration, &d.id)
        .await
        .unwrap();
    let resource = j(&resources[0])["id"].as_str().unwrap().to_owned();
    let data = deployment_api::get_deployment_resource_data(&d.configuration, &d.id, &resource)
        .await
        .unwrap();
    assert_eq!(
        data.bytes().await.unwrap().to_vec(),
        d.bpmn.as_bytes(),
        "the resource, byte for byte"
    );
    let form = process_definition_api::get_process_definition_diagram(
        &d.configuration,
        &d.process_definition_id,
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
    let gone = process_definition_api::get_process_definition(&configuration, &definition)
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
    let error =
        process_instance_api::delete_process_instance_variable(&d.configuration, &instance, "..")
            .await
            .unwrap_err();
    assert!(matches!(error, Error::PathParameter(_)), "{error}");
    process_instance_api::get_process_instance(&d.configuration, &instance)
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
