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

//! An expense approval through the Operaton REST API client: deploy a model, start instances with
//! typed variables, query tasks, set a due date, complete, read the history and handle an error.

use chrono::{DateTime, Duration, FixedOffset};
use operaton_rest_client::apis::{
    deployment_api, historic_activity_instance_api, historic_process_instance_api,
    process_definition_api, process_instance_api, task_api,
};
use operaton_rest_client::serde_json::json;
use operaton_rest_client::{format_date, models, Configuration, Error, Upload};

/// The model, deployed under its own name.
const MODEL: &str = include_str!("../expense-approval.bpmn");

/// What a run found out; the test of the example asserts it.
#[derive(Debug)]
pub struct Summary {
    /// The id of the deployment (deleted again at the end of the run).
    pub deployment_id: String,
    /// The business keys of the tasks that are due within 36 hours.
    pub due_soon: Vec<String>,
    /// The name of the end event of the approved expense.
    pub approved_ended_at: String,
    /// The name of the end event of the rejected expense.
    pub rejected_ended_at: String,
    /// The due date that was set on the first task, as it was sent.
    pub first_due_sent: DateTime<FixedOffset>,
    /// The due date of the first task as the engine returned it.
    pub first_due: DateTime<FixedOffset>,
    /// Status, `type` and message of the engine's answer to completing a task a second time.
    pub second_completion: (u16, String, String),
}

/// The models have `Option<Option<T>>` fields (outer: the property is there; inner: it is not
/// `null`). A value that the scenario needs and that is not there is an error, not a default.
fn need<T>(value: Option<Option<T>>, what: &str) -> Result<T, String> {
    value
        .flatten()
        .ok_or_else(|| format!("the engine's answer has no {what}"))
}

type Failure = Box<dyn std::error::Error>;

/// A run of the scenario against the engine at `base_url`. The deployment, and with it every
/// instance of the run, is deleted at the end, also when a step fails.
pub async fn run(base_url: &str) -> Result<Summary, Failure> {
    let mut builder = Configuration::builder().base_url(base_url);
    // an engine with basic authentication: OPERATON_USER and OPERATON_PASSWORD, both or none
    if let Some((user, password)) = credentials(
        std::env::var("OPERATON_USER"),
        std::env::var("OPERATON_PASSWORD"),
    )? {
        builder = builder.basic_auth(user, password);
    }
    let configuration = builder.build()?;
    wait_for_demo(&configuration).await?;

    // 1. deploy the model; the upload keeps its file name
    let deployment = deployment_api::create_deployment(
        &configuration,
        deployment_api::CreateDeploymentParams {
            deployment_name: Some("expense-approval".to_owned()),
            data: Some(Upload::from_bytes("expense-approval.bpmn", MODEL)?),
            ..Default::default()
        },
    )
    .await?;
    let deployment_id = need(deployment.id.clone(), "deployment id")?;
    let definition = need(
        deployment.deployed_process_definitions.clone(),
        "process definitions",
    )?
    .into_values()
    .find(|d| d.key == Some(Some("expense-approval".to_owned())))
    .ok_or("the deployment has no expense-approval process")?;
    let definition_id = need(definition.id, "process definition id")?;
    println!("deployed expense-approval ({deployment_id})");

    let result = scenario(&configuration, &definition_id).await;
    let cleanup = deployment_api::delete_deployment(
        &configuration,
        deployment_api::DeleteDeploymentParams {
            cascade: Some(true),
            ..deployment_api::DeleteDeploymentParams::new(deployment_id.clone())
        },
    )
    .await;
    match (result, cleanup) {
        (Ok(mut summary), Ok(())) => {
            summary.deployment_id = deployment_id;
            Ok(summary)
        }
        (Err(failure), Ok(())) => Err(failure),
        (Ok(_), Err(error)) => Err(error.into()),
        (Err(failure), Err(error)) => {
            Err(format!("{failure}; and the clean-up failed: {error}").into())
        }
    }
}

async fn scenario(configuration: &Configuration, definition_id: &str) -> Result<Summary, Failure> {
    // 2. start two instances with typed variables; the answer names each instance, so what follows
    // is matched by business key, never by position
    let mut instances = Vec::new();
    for (key, who, amount) in [("EXP-1001", "Alice", 89.90), ("EXP-1002", "Bob", 12400.0)] {
        let start: models::StartProcessInstanceDto =
            operaton_rest_client::serde_json::from_value(json!({
                "businessKey": key,
                "variables": {
                    "employee": {"type": "String", "value": who},
                    "amount": {"type": "Double", "value": amount},
                },
            }))?;
        let instance = process_definition_api::start_process_instance(
            configuration,
            process_definition_api::StartProcessInstanceParams {
                start_process_instance_dto: Some(start),
                ..process_definition_api::StartProcessInstanceParams::new(definition_id.to_owned())
            },
        )
        .await?;
        instances.push((key, need(instance.id, "process instance id")?));
    }

    // 3. a due date for each task: tomorrow, and the day after. PUT /task replaces the whole task, so
    // each update starts from the task that was read
    let now = DateTime::from_timestamp(
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_secs() as i64,
        0,
    )
    .ok_or("the clock is out of range")?
    .fixed_offset();
    let mut first_due_sent = None;
    let mut tasks = Vec::new();
    for (index, (key, instance)) in instances.iter().enumerate() {
        let task_id = task_of(configuration, instance).await?;
        let read = task_api::get_task(configuration, task_api::GetTaskParams::new(task_id.clone()))
            .await?;
        // the read task as the update expects it
        let mut task: models::TaskDto = operaton_rest_client::serde_json::from_value(
            operaton_rest_client::serde_json::to_value(&read)?,
        )?;
        let due = now + Duration::days(1 + index as i64);
        task.due = Some(Some(due));
        task_api::update_task(
            configuration,
            task_api::UpdateTaskParams {
                task_dto: Some(task),
                ..task_api::UpdateTaskParams::new(task_id.clone())
            },
        )
        .await?;
        if *key == "EXP-1001" {
            first_due_sent = Some(due);
        }
        tasks.push((*key, instance.clone(), task_id));
    }
    let first_due_sent = first_due_sent.ok_or("EXP-1001 was not started")?;
    let first_task = &tasks
        .iter()
        .find(|t| t.0 == "EXP-1001")
        .ok_or("EXP-1001 has no task")?
        .2;
    let read = task_api::get_task(
        configuration,
        task_api::GetTaskParams::new(first_task.clone()),
    )
    .await?;
    let first_due = need(read.due, "due date")?;

    // GET /task takes its date filters as strings, so the formatter writes them in the engine's form
    let after = format_date(&now)?;
    let before = format_date(&(now + Duration::hours(36)))?;
    let mut due_soon = Vec::new();
    for (key, instance, _) in &tasks {
        let found = task_api::get_tasks(
            configuration,
            task_api::GetTasksParams {
                process_instance_id: Some(instance.clone()),
                due_after: Some(after.clone()),
                due_before: Some(before.clone()),
                ..Default::default()
            },
        )
        .await?;
        if !found.is_empty() {
            due_soon.push((*key).to_owned());
        }
    }
    due_soon.sort();
    println!("due within 36 hours: {}", due_soon.join(", "));

    // 4. decide: the first expense is approved, the second rejected
    for (key, _, task_id) in &tasks {
        let approved = *key == "EXP-1001";
        let complete: models::CompleteTaskDto = operaton_rest_client::serde_json::from_value(
            json!({"variables": {"approved": {"type": "Boolean", "value": approved}}}),
        )?;
        task_api::complete(
            configuration,
            task_api::CompleteParams {
                complete_task_dto: Some(complete),
                ..task_api::CompleteParams::new(task_id.clone())
            },
        )
        .await?;
    }

    // 5. how did each instance end: the history
    let mut ended = Vec::new();
    for (key, instance) in &instances {
        let events = historic_activity_instance_api::query_historic_activity_instances(
            configuration,
            historic_activity_instance_api::QueryHistoricActivityInstancesParams {
                historic_activity_instance_query_dto: Some(
                    operaton_rest_client::serde_json::from_value(
                        json!({"processInstanceId": instance, "activityType": "noneEndEvent"}),
                    )?,
                ),
                ..Default::default()
            },
        )
        .await?;
        let event = events
            .into_iter()
            .next()
            .ok_or_else(|| format!("{key} has no end event"))?;
        ended.push((*key, need(event.activity_name, "activity name")?));
        let finished = historic_process_instance_api::query_historic_process_instances(
            configuration,
            historic_process_instance_api::QueryHistoricProcessInstancesParams {
                historic_process_instance_query_dto: Some(
                    operaton_rest_client::serde_json::from_value(
                        json!({"processInstanceId": instance, "finished": true}),
                    )?,
                ),
                ..Default::default()
            },
        )
        .await?;
        if finished.len() != 1 {
            return Err(format!("{key} has not finished").into());
        }
    }
    let end_of = |key: &str| {
        ended
            .iter()
            .find(|(k, _)| *k == key)
            .map(|(_, end)| end.clone())
            .ok_or(format!("{key} has not ended"))
    };
    let (approved_ended_at, rejected_ended_at) = (end_of("EXP-1001")?, end_of("EXP-1002")?);
    println!("EXP-1001: {approved_ended_at}; EXP-1002: {rejected_ended_at}");

    // 6. an error: the task no longer exists
    let again = task_api::complete(
        configuration,
        task_api::CompleteParams {
            complete_task_dto: Some(models::CompleteTaskDto::new()),
            ..task_api::CompleteParams::new(first_task.clone())
        },
    )
    .await;
    let second_completion = match again {
        Err(error @ Error::ResponseError(_)) => (
            error
                .status()
                .map(|s| s.as_u16())
                .ok_or("an error without a status")?,
            error
                .engine_type()
                .ok_or("the error has no engine type")?
                .to_owned(),
            error
                .engine_message()
                .ok_or("the error has no engine message")?
                .to_owned(),
        ),
        Err(other) => return Err(other.into()),
        Ok(_) => return Err("completing a task twice did not fail".into()),
    };
    println!(
        "completing it again: {} {}: {}",
        second_completion.0, second_completion.1, second_completion.2
    );

    // the instance is gone from the runtime too
    match process_instance_api::get_process_instance(
        configuration,
        process_instance_api::GetProcessInstanceParams::new(instances[0].1.clone()),
    )
    .await
    {
        Err(error) if error.status().map(|s| s.as_u16()) == Some(404) => {}
        other => return Err(format!("a finished instance is still running: {other:?}").into()),
    }
    Ok(Summary {
        deployment_id: String::new(),
        due_soon,
        approved_ended_at,
        rejected_ended_at,
        first_due_sent,
        first_due,
        second_completion,
    })
}

/// The one open task of an instance.
async fn task_of(configuration: &Configuration, instance: &str) -> Result<String, Failure> {
    let found = task_api::get_tasks(
        configuration,
        task_api::GetTasksParams {
            process_instance_id: Some(instance.to_owned()),
            ..Default::default()
        },
    )
    .await?;
    match found.as_slice() {
        [task] => Ok(need(task.id.clone(), "task id")?),
        other => Err(format!("expected one task of {instance}, found {}", other.len()).into()),
    }
}

/// Set to `1` for an engine without the invoice demo.
pub const WITHOUT_DEMO: &str = "OPERATON_WITHOUT_DEMO";

/// The image's invoice demo moves the engine's clock while it starts, after `/engine` already
/// answers (so after `docker compose up --wait`). A run that starts then would see due dates and
/// history times of a clock that jumps. This waits, at most 180 s, until the number of historic
/// `invoice` instances is above 0 and has not changed for 3 s.
async fn wait_for_demo(configuration: &Configuration) -> Result<(), Failure> {
    if std::env::var(WITHOUT_DEMO).is_ok_and(|v| v == "1") {
        return Ok(());
    }
    let deadline = std::time::Instant::now() + std::time::Duration::from_secs(180);
    let mut last = (-1_i64, std::time::Instant::now());
    let mut state = String::from("no answer yet");
    while std::time::Instant::now() < deadline {
        let query = serde_json::from_value(json!({"processDefinitionKey": "invoice"}))?;
        match historic_process_instance_api::query_historic_process_instances_count(
            configuration,
            historic_process_instance_api::QueryHistoricProcessInstancesCountParams {
                historic_process_instance_query_dto: Some(query),
            },
        )
        .await
        {
            Ok(result) => {
                let n = serde_json::to_value(result)?
                    .get("count")
                    .and_then(|c| c.as_i64())
                    .ok_or("the count answer has no count")?;
                state = format!("{n} historic invoice instances");
                if n != last.0 {
                    last = (n, std::time::Instant::now());
                } else if n > 0 && last.1.elapsed() >= std::time::Duration::from_secs(3) {
                    return Ok(());
                }
            }
            Err(error) => state = error.to_string(),
        }
        tokio::time::sleep(std::time::Duration::from_millis(500)).await;
    }
    Err(format!(
        "the engine's invoice demo did not finish within 180 s ({state}); for an engine without the demo set {WITHOUT_DEMO}=1"
    )
    .into())
}

/// The basic credentials of the environment: both variables or none. One alone, or one that is not
/// valid Unicode, is an error that names the variable, never a silent run without authentication.
fn credentials(
    user: Result<String, std::env::VarError>,
    password: Result<String, std::env::VarError>,
) -> Result<Option<(String, String)>, Failure> {
    use std::env::VarError::{NotPresent, NotUnicode};
    match (user, password) {
        (Ok(user), Ok(password)) => Ok(Some((user, password))),
        (Err(NotPresent), Err(NotPresent)) => Ok(None),
        (Err(NotUnicode(_)), _) => Err("OPERATON_USER is not valid Unicode".into()),
        (_, Err(NotUnicode(_))) => Err("OPERATON_PASSWORD is not valid Unicode".into()),
        (Ok(_), Err(NotPresent)) => {
            Err("OPERATON_USER is set but OPERATON_PASSWORD is not: set both or neither".into())
        }
        (Err(NotPresent), Ok(_)) => {
            Err("OPERATON_PASSWORD is set but OPERATON_USER is not: set both or neither".into())
        }
    }
}

#[cfg(test)]
mod tests {
    use super::credentials;
    use std::env::VarError::{NotPresent, NotUnicode};
    use std::ffi::OsString;

    #[test]
    fn both_or_none() {
        assert_eq!(
            credentials(Ok("demo".into()), Ok("demo".into())).unwrap(),
            Some(("demo".to_owned(), "demo".to_owned()))
        );
        assert_eq!(
            credentials(Ok("demo".into()), Ok(String::new()))
                .unwrap()
                .unwrap()
                .1,
            ""
        );
        assert!(credentials(Err(NotPresent), Err(NotPresent))
            .unwrap()
            .is_none());
    }

    #[test]
    fn one_alone_or_not_unicode_is_an_error_naming_the_variable() {
        let message = |u, p| credentials(u, p).unwrap_err().to_string();
        assert!(message(Ok("demo".into()), Err(NotPresent)).contains("OPERATON_PASSWORD"));
        assert!(message(Err(NotPresent), Ok("demo".into())).contains("OPERATON_USER"));
        let bad = || NotUnicode(OsString::from("x"));
        assert!(message(Err(bad()), Ok("p".into())).contains("OPERATON_USER"));
        assert!(message(Ok("u".into()), Err(bad())).contains("OPERATON_PASSWORD"));
        assert!(message(Err(NotPresent), Err(bad())).contains("OPERATON_PASSWORD"));
    }
}
