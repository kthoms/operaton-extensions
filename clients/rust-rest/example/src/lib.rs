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
    process_definition_api, task_api,
};
use operaton_rest_client::{format_date, models, Configuration, Error, Upload};
use serde_json::{json, Value};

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
    /// The due date of the first task as the engine returned it.
    pub first_due: DateTime<FixedOffset>,
    /// Status, `type` and message of the engine's answer to completing a task a second time.
    pub second_completion: (u16, String, String),
}

/// A run of the scenario against the engine at `base_url`.
pub async fn run(base_url: &str) -> Result<Summary, Box<dyn std::error::Error>> {
    let configuration = Configuration::builder().base_url(base_url).build()?;
    // an engine with basic authentication: OPERATON_USER and OPERATON_PASSWORD
    let configuration = match (
        std::env::var("OPERATON_USER"),
        std::env::var("OPERATON_PASSWORD"),
    ) {
        (Ok(user), Ok(password)) => Configuration::builder()
            .base_url(base_url)
            .basic_auth(user, password)
            .build()?,
        _ => configuration,
    };

    // 1. deploy the model; the upload keeps its file name
    let deployment = deployment_api::create_deployment(
        &configuration,
        None,
        None,
        None,
        None,
        Some("expense-approval"),
        None,
        Some(Upload::from_bytes("expense-approval.bpmn", MODEL)?),
    )
    .await?;
    let deployment_id = text(&serde_json::to_value(&deployment)?, "id")?;
    println!("deployed expense-approval ({deployment_id})");

    // 2. start two instances with typed variables
    for (key, who, amount) in [("EXP-1001", "Alice", 89.90), ("EXP-1002", "Bob", 12400.0)] {
        let start: models::StartProcessInstanceDto = serde_json::from_value(json!({
            "businessKey": key,
            "variables": {
                "employee": {"type": "String", "value": who},
                "amount": {"type": "Double", "value": amount},
            },
        }))?;
        process_definition_api::start_process_instance_by_key(
            &configuration,
            "expense-approval",
            Some(start),
        )
        .await?;
    }

    // 3. a due date for each task: tomorrow, and the day after. PUT /task replaces the whole task,
    // so each update starts from the task that was read
    let tasks = tasks_of(&configuration).await?;
    let now = DateTime::from_timestamp(
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_secs() as i64,
        0,
    )
    .ok_or("the clock is out of range")?
    .fixed_offset();
    for (index, task) in tasks.iter().enumerate() {
        let mut update = task.clone();
        update["due"] = json!(format_date(&(now + Duration::days(1 + index as i64)))?);
        let dto: models::TaskDto = serde_json::from_value(update)?;
        task_api::update_task(&configuration, &text(task, "id")?, Some(dto)).await?;
    }
    // the due date comes back as a date; GET /task takes its date filters as strings, so the
    // formatter writes them in the engine's form
    let before = format_date(&(now + Duration::hours(36)))?;
    let after = format_date(&now)?;
    let due_soon = tasks_due_between(&configuration, &after, &before).await?;
    println!("due within 36 hours: {}", due_soon.join(", "));
    let first = tasks_of(&configuration).await?;
    let first = first
        .iter()
        .find(|t| t["processInstanceId"] == tasks[0]["processInstanceId"])
        .ok_or("the first task is gone")?;
    let first_due =
        operaton_rest_client::parse_date(first["due"].as_str().ok_or("the task has no due date")?)?;

    // 4. decide: the first expense is approved, the second rejected
    let mut first_task = None;
    for task in &tasks_of(&configuration).await? {
        let id = text(task, "id")?;
        let approved = task["processInstanceId"] == tasks[0]["processInstanceId"];
        let complete: models::CompleteTaskDto = serde_json::from_value(
            json!({"variables": {"approved": {"type": "Boolean", "value": approved}}}),
        )?;
        task_api::complete(&configuration, &id, Some(complete)).await?;
        if approved {
            first_task = Some(id);
        }
    }

    // 5. how did each instance end: the history
    let query: models::HistoricProcessInstanceQueryDto = serde_json::from_value(
        json!({"processDefinitionKey": "expense-approval", "finished": true, "sortBy": "businessKey", "sortOrder": "asc"}),
    )?;
    let finished = historic_process_instance_api::query_historic_process_instances(
        &configuration,
        None,
        None,
        Some(query),
    )
    .await?;
    let mut ended = vec![];
    for h in &finished {
        let h = serde_json::to_value(h)?;
        let end_events: models::HistoricActivityInstanceQueryDto = serde_json::from_value(
            json!({"processInstanceId": h["id"], "activityType": "noneEndEvent"}),
        )?;
        let events = historic_activity_instance_api::query_historic_activity_instances(
            &configuration,
            None,
            None,
            Some(end_events),
        )
        .await?;
        let event =
            serde_json::to_value(events.first().ok_or("an instance without an end event")?)?;
        ended.push((text(&h, "businessKey")?, text(&event, "activityName")?));
    }
    let end_of = |key: &str| {
        ended
            .iter()
            .find(|(k, _)| k == key)
            .map(|(_, end)| end.clone())
            .ok_or(format!("{key} has not ended"))
    };
    let (approved_ended_at, rejected_ended_at) = (end_of("EXP-1001")?, end_of("EXP-1002")?);
    println!("EXP-1001: {approved_ended_at}; EXP-1002: {rejected_ended_at}");

    // 6. an error: the task no longer exists
    let again: models::CompleteTaskDto = serde_json::from_value(json!({}))?;
    let first_task = first_task.ok_or("no task was completed")?;
    let second_completion = match task_api::complete(&configuration, &first_task, Some(again)).await
    {
        Err(error @ Error::ResponseError(_)) => (
            error
                .status()
                .map(|s| s.as_u16())
                .ok_or("an error without a status")?,
            error.engine_type().unwrap_or_default().to_owned(),
            error.engine_message().unwrap_or_default().to_owned(),
        ),
        Err(other) => return Err(other.into()),
        Ok(_) => return Err("completing a task twice did not fail".into()),
    };
    println!(
        "completing it again: {} {}: {}",
        second_completion.0, second_completion.1, second_completion.2
    );

    deployment_api::delete_deployment(&configuration, &deployment_id, Some(true), None, None)
        .await?;
    Ok(Summary {
        deployment_id,
        due_soon,
        approved_ended_at,
        rejected_ended_at,
        first_due,
        second_completion,
    })
}

fn text(value: &Value, field: &str) -> Result<String, String> {
    Ok(value[field]
        .as_str()
        .ok_or(format!("{field} is missing in {value}"))?
        .to_owned())
}

/// The open tasks of the process, as JSON, in the order of their business keys.
async fn tasks_of(configuration: &Configuration) -> Result<Vec<Value>, Box<dyn std::error::Error>> {
    let query: models::TaskQueryDto = serde_json::from_value(
        json!({"processDefinitionKey": "expense-approval", "sorting": [{"sortBy": "created", "sortOrder": "asc"}]}),
    )?;
    let found = task_api::query_tasks(configuration, None, None, Some(query)).await?;
    Ok(found
        .iter()
        .map(serde_json::to_value)
        .collect::<Result<_, _>>()?)
}

/// The business keys of the tasks due between the two dates, through the string filters of `GET /task`.
async fn tasks_due_between(
    configuration: &Configuration,
    after: &str,
    before: &str,
) -> Result<Vec<String>, Box<dyn std::error::Error>> {
    let all = tasks_of(configuration).await?;
    let mut keys = vec![];
    for task in all {
        let instance = text(&task, "processInstanceId")?;
        let found = get_tasks_of_instance(configuration, &instance, after, before).await?;
        if found > 0 {
            let process = operaton_rest_client::apis::process_instance_api::get_process_instance(
                configuration,
                &instance,
            )
            .await?;
            keys.push(text(&serde_json::to_value(process)?, "businessKey")?);
        }
    }
    keys.sort();
    Ok(keys)
}

async fn get_tasks_of_instance(
    configuration: &Configuration,
    instance: &str,
    after: &str,
    before: &str,
) -> Result<usize, Error<task_api::GetTasksError>> {
    let (pi, da, db) = (Some(instance), Some(after), Some(before));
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
