# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require_relative "integration_helper"
require_relative "../../example/worker"
require_relative "../../example/deploy_and_start"

# Runs the example (example/) end to end: deploys its process, starts the sample tickets, runs its
# worker and asserts what the processes ended with.
class ExampleTest < Minitest::Test
  include TestSupport

  def test_the_example_triages_tickets_end_to_end
    engine = Engine.from_env
    ids = TicketDeployment.deploy_and_start(engine.url)
    assert_equal 3, ids.size
    broken = engine.post("/process-definition/key/ticket-triage/start", { "businessKey" => "T-broken", "variables" => { "body" => { "type" => "String", "value" => "no subject" } } })["id"]

    # max_attempts: 1 (the example keeps the default 3): an unexpected handler error opens an incident on
    # its first failure, so the test fails at once with the engine's error message instead of the task
    # being retried (retry_timeout 5 s, two more runs) and the wait below running into its 60 s timeout.
    client = TicketTriage.build_client(url: engine.url, logger: NullLogger.new, interval: 0.05, async_response_timeout: 2, max_attempts: 1)
    begin
      client.start
      billing, outage, spam = ids
      [billing, outage, spam].each do |id|
        eventually(timeout: 60, message: "instance #{id} did not end") { engine.get("/history/process-instance/#{id}")["state"] == "COMPLETED" }
      end
    ensure
      client.stop(timeout: 30)
    end

    assert_equal "ticketRouted", end_event(engine, billing)
    assert_equal "billing", history_variables(engine, billing)["team"]["value"]
    assert_equal "normal", history_variables(engine, billing)["priority"]["value"]
    assert_equal 24, history_variables(engine, billing)["slaHours"]["value"]
    assert_equal "Integer", history_variables(engine, billing)["slaHours"]["type"]

    vars = history_variables(engine, outage)
    assert_equal "engineering", vars["team"]["value"]
    assert_equal "urgent", vars["priority"]["value"], "a gold customer's high priority ticket is urgent"
    assert_equal "Date", vars["dueAt"]["type"]
    assert_equal({ "team" => "engineering", "notify" => "bob@example.com", "worker" => client.worker_id }, JSON.parse(vars["route"]["value"]))
    received = Time.parse(vars["receivedAt"]["value"])
    assert_in_delta received.to_f + (2 * 3600), Time.parse(vars["dueAt"]["value"]).to_f, 1

    assert_equal "ticketDiscarded", end_event(engine, spam)
    assert_equal "marker found", history_variables(engine, spam)["spamReason"]["value"]

    task = engine.external_task(broken)
    assert_equal 0, task["retries"]
    assert_equal "variable subject is missing", task["errorMessage"]
    assert_equal 1, engine.incidents(broken).size
  end

  private

  def end_event(engine, process_instance_id)
    engine.get("/history/activity-instance?processInstanceId=#{process_instance_id}&activityType=noneEndEvent").first["activityId"]
  end

  def history_variables(engine, process_instance_id)
    engine.get("/history/variable-instance?processInstanceId=#{process_instance_id}&deserializeValues=false").to_h { |v| [v["name"], v] }
  end
end
