# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "test_helper"
require "support/fake_engine"

class ClientTest < Minitest::Test
  include TestSupport

  FETCH = "POST /engine-rest/external-task/fetchAndLock"

  # Collects log lines.
  class MemoryLogger
    attr_reader :lines

    def initialize
      @lines = Queue.new
      @all = []
    end

    %i[debug info warn error].each do |level|
      define_method(level) { |message| @all << "#{level.upcase} #{message}" }
    end

    def messages = @all.dup
  end

  def setup
    @engine = FakeEngine.new
    @logger = MemoryLogger.new
    @clients = []
    @tasks = Queue.new # tasks the fake engine hands out, one fetch each
    @engine.on(/POST .*(complete|failure|bpmnError|extendLock|unlock)\z/) { [204, nil] }
    @engine.on(FETCH) do |req|
      batch = []
      batch << @tasks.pop while batch.size < req.json["maxTasks"] && !@tasks.empty?
      sleep 0.02 if batch.empty? # a short "long poll"
      [200, batch]
    end
  end

  def teardown
    @clients.each { |c| c.stop(timeout: 10) }
    @engine.stop
  end

  def client(**)
    c = Client.new(base_url: @engine.url, logger: @logger, interval: 0.005, async_response_timeout: 0, **)
    @clients << c
    c
  end

  def calls(suffix) = @engine.requests.select { |r| r.method == "POST" && r.path.end_with?(suffix) }

  def fetches = @engine.requests_to(FETCH)

  def offer(overrides = {}) = @tasks << wire_task(overrides)

  # --- configuration -------------------------------------------------------------------------

  def test_invalid_options_are_refused
    {
      base_url: [nil, "", "ftp://h"], max_tasks: [0, -1, 1.5, "10"], max_parallel_executions: [0, 2.5], lock_duration: [0, -5, "x"],
      async_response_timeout: [-1, "x"], interval: [-1, nil], backoff_factor: [0, -2], backoff_max_delay: [0],
      max_attempts: [0, 2.5], retry_timeout: [-1], request_timeout: [0, nil], worker_id: [""]
    }.each do |option, values|
      values.each do |bad|
        args = { base_url: @engine.url, logger: @logger }
        args[option] = bad
        assert_raises(ClientError, "#{option}: #{bad.inspect}") { Client.new(**args) }
      end
    end
    assert_raises(ClientError) { Client.new(base_url: @engine.url, interceptors: [42]) }
    assert_raises(ClientError) { Client.new(base_url: @engine.url, sorting: [{ sort_by: "x", sort_order: "asc" }]) }
    assert_raises(ClientError) { Client.new(base_url: @engine.url, sorting: [{ sort_by: "createTime", sort_order: "up" }]) }
  end

  def test_a_random_worker_id_per_client
    a = Client.new(base_url: @engine.url)
    b = Client.new(base_url: @engine.url)
    refute_equal a.worker_id, b.worker_id
    assert_match(/\Aoperaton-ruby-/, a.worker_id)
    assert_equal "mine", Client.new(base_url: @engine.url, worker_id: "mine").worker_id
  end

  def test_subscription_rules
    c = client
    assert_raises(ClientError) { c.subscribe("", ->(*) {}) }
    assert_raises(ClientError) { c.subscribe(nil) { nil } }
    assert_raises(ClientError) { c.subscribe("t") }
    assert_raises(ClientError) { c.subscribe("t", 42) }
    assert_raises(ClientError) { c.subscribe("t", ->(*) {}, bogus: 1) }
    assert_raises(ClientError) { c.subscribe("t", ->(*) {}, lock_duration: 0) }
    sub = c.subscribe("t") { nil }
    assert_equal "t", sub.topic
    error = assert_raises(ClientError) { c.subscribe("t") { nil } }
    assert_match(/already subscribed: t/, error.message)
    sub.unsubscribe
    c.subscribe("t") { nil } # free again
  end

  # --- the request ---------------------------------------------------------------------------

  def test_fetch_and_lock_request_carries_every_option
    c = client(max_tasks: 4, lock_duration: 20, use_priority: false, async_response_timeout: 7.5, worker_id: "wk-1",
               sorting: [{ sort_by: "createTime", sort_order: "desc" }])
    c.subscribe("plain") { nil }
    c.subscribe("full", lock_duration: 1.5, variables: %w[a b], local_variables: true, business_key: "bk",
                        process_definition_id: "pd:1", process_definition_ids: %w[x y], process_definition_key: "pk",
                        process_definition_keys: %w[k1 k2], process_definition_version_tag: "v1",
                        process_variables: { env: "prod", n: 1, ok: true }, tenant_id: "t0", tenant_ids: %w[t1 t2],
                        without_tenant_id: false, include_extension_properties: true) { nil }
    c.start
    eventually { fetches.first }
    body = fetches.first.json
    assert_equal "wk-1", body["workerId"]
    assert_equal 4, body["maxTasks"]
    assert_equal false, body["usePriority"]
    assert_equal 7500, body["asyncResponseTimeout"]
    assert_equal [{ "sortBy" => "createTime", "sortOrder" => "desc" }], body["sorting"]
    plain, full = body["topics"]
    assert_equal({ "topicName" => "plain", "lockDuration" => 20_000, "includeExtensionProperties" => false }, plain)
    assert_equal(
      { "topicName" => "full", "lockDuration" => 1500, "variables" => %w[a b], "localVariables" => true, "businessKey" => "bk",
        "processDefinitionId" => "pd:1", "processDefinitionIdIn" => %w[x y], "processDefinitionKey" => "pk",
        "processDefinitionKeyIn" => %w[k1 k2], "processDefinitionVersionTag" => "v1",
        "processVariables" => { "env" => "prod", "n" => 1, "ok" => true }, "tenantIdIn" => %w[t1 t2 t0],
        "withoutTenantId" => false, "includeExtensionProperties" => true },
      full
    )
  end

  def test_long_polling_can_be_switched_off_and_empty_variable_list_is_sent
    c = client
    c.subscribe("t", variables: []) { nil }
    c.start
    eventually { fetches.first }
    body = fetches.first.json
    refute body.key?("asyncResponseTimeout")
    refute body.key?("sorting")
    assert_equal [], body["topics"].first["variables"]
  end

  def test_nothing_is_fetched_without_a_subscription
    c = client
    c.start
    sleep 0.05
    assert_empty fetches
  end

  def test_basic_auth_and_interceptors_are_sent_on_every_call
    c = client(auth: Auth.basic("demo", "demo"), interceptors: [->(req) { req.headers["X-Trace"] = "abc" }])
    c.subscribe("topic-a") { |_task, service| service.complete }
    offer
    c.start
    eventually { calls("/complete").first }
    [fetches.first, calls("/complete").first].each do |r|
      assert_equal "Basic ZGVtbzpkZW1v", r.headers["authorization"]
      assert_equal "abc", r.headers["x-trace"]
    end
  end

  def test_bearer_auth
    c = client(auth: Auth.bearer("tok"))
    c.subscribe("topic-a") { nil }
    c.start
    eventually { fetches.first }
    assert_equal "Bearer tok", fetches.first.headers["authorization"]
  end

  # --- handlers ------------------------------------------------------------------------------

  def test_handler_completes_with_typed_variables
    c = client
    seen = nil
    c.subscribe("topic-a") do |task, service|
      seen = [task.id, task.business_key, task.variables["amount"], task.variables.typed("amount").type]
      service.complete({ approved: true, total: 12.5 }, { step: "done" })
    end
    offer("variables" => { "amount" => { "type" => "Long", "value" => 5_000_000_000 } })
    c.start
    eventually { calls("/complete").first }
    assert_equal ["task-1", "bk", 5_000_000_000, "Long"], seen
    body = calls("/complete").first.json
    assert_equal({ "type" => "Boolean", "value" => true, "valueInfo" => {} }, body["variables"]["approved"])
    assert_equal "Double", body["variables"]["total"]["type"]
    assert_equal "String", body["localVariables"]["step"]["type"]
    eventually { c.active_tasks.zero? }
  end

  def test_handler_callable_object_and_both_arguments
    c = client
    handler = ->(task, service) { service.complete(id: task.id) }
    c.subscribe("topic-a", handler)
    offer
    c.start
    eventually { calls("/complete").first }
  end

  def test_first_failure_sets_retries_to_max_attempts_minus_one
    c = client(max_attempts: 4, retry_timeout: 2.5)
    c.subscribe("topic-a") { |_t, _s| raise ArgumentError, "bad input" }
    offer("retries" => nil)
    c.start
    eventually { calls("/failure").first }
    body = calls("/failure").first.json
    assert_equal "bad input", body["errorMessage"]
    assert_equal 3, body["retries"]
    assert_equal 2500, body["retryTimeout"]
    assert_match(/ArgumentError: bad input\n.*client_test\.rb/, body["errorDetails"])
  end

  def test_later_failures_decrement_retries_down_to_zero
    c = client
    c.subscribe("topic-a") { |_t, _s| raise "boom" }
    offer("id" => "a", "retries" => 2)
    offer("id" => "b", "retries" => 1)
    offer("id" => "c", "retries" => 0)
    c.start
    eventually { calls("/failure").size == 3 }
    retries = calls("/failure").to_h { |r| [r.path[%r{task/(.)/}, 1], r.json["retries"]] }
    assert_equal({ "a" => 1, "b" => 0, "c" => 0 }, retries)
  end

  def test_an_error_without_a_message_reports_its_class
    c = client
    c.subscribe("topic-a") { |_t, _s| raise Class.new(StandardError), "" }
    offer
    c.start
    eventually { calls("/failure").first }
    refute_empty calls("/failure").first.json["errorMessage"]
  end

  def test_not_implemented_error_in_a_handler_is_reported_as_failure
    c = client
    c.subscribe("topic-a") { |_t, _s| raise NotImplementedError, "not implemented: x" }
    offer
    c.start
    eventually { calls("/failure").first }
  end

  class Boom < Exception # rubocop:disable Lint/InheritException -- the point of the test
  end

  def test_a_system_stack_error_in_a_handler_is_reported_as_failure
    c = client
    c.subscribe("topic-a") do |_t, _s|
      recurse = ->(n) { recurse.call(n + 1) }
      recurse.call(0)
    end
    offer
    c.start
    eventually { calls("/failure").first }
    assert_includes calls("/failure").first.json["errorDetails"], "SystemStackError"
    eventually { c.active_tasks.zero? }
  end

  def test_a_custom_exception_subclass_in_a_handler_is_reported_as_failure
    c = client
    c.subscribe("topic-a") { |_t, _s| raise Boom, "boom" }
    offer
    c.start
    eventually { calls("/failure").first }
    assert_equal "boom", calls("/failure").first.json["errorMessage"]
    assert_includes calls("/failure").first.json["errorDetails"], "Boom"
    eventually { c.active_tasks.zero? }
  end

  def test_an_interrupt_from_a_handler_is_not_swallowed
    c = client
    task = ExternalTask.from_wire({ "id" => "a", "topicName" => "topic-a" }, Variables.new({}, read_only: true))
    entry = Struct.new(:topic, :handler).new("topic-a", ->(_t, _s) { raise Interrupt })
    c.subscribe("topic-a") { |_t, s| s.complete }
    assert_raises(Interrupt) do
      c.send(:execute, { "id" => task.id, "topicName" => "topic-a", "variables" => {} }, entry)
    end
    assert_empty calls("/failure")
  end

  def test_a_script_error_in_a_handler_is_reported_as_failure
    c = client
    c.subscribe("topic-a") { |_t, _s| raise LoadError, "cannot load such file -- missing_gem" }
    offer
    c.start
    eventually { calls("/failure").first }
    assert_match(/missing_gem/, calls("/failure").first.json["errorMessage"])
    assert_includes calls("/failure").first.json["errorDetails"], "LoadError"
    eventually { c.active_tasks.zero? }
  end

  def test_the_client_survives_a_handler_that_raised_a_script_error
    c = client
    c.subscribe("topic-a") do |t, s|
      raise LoadError, "x" if t.id == "a"

      s.complete
    end
    offer("id" => "a")
    c.start
    eventually { calls("/failure").size == 1 }
    offer("id" => "b")
    eventually { calls("/complete").size == 1 }
  end

  def test_bpmn_error_from_a_handler
    c = client
    c.subscribe("topic-a") { |_t, _s| raise BpmnError.new("NO_STOCK", "sold out", { left: 0 }) }
    offer
    c.start
    eventually { calls("/bpmnError").first }
    body = calls("/bpmnError").first.json
    assert_equal "NO_STOCK", body["errorCode"]
    assert_equal "sold out", body["errorMessage"]
    assert_equal 0, body["variables"]["left"]["value"]
    assert_empty calls("/failure")
  end

  def test_explicit_failure_and_bpmn_error_through_the_service
    c = client
    c.subscribe("topic-a") do |task, service|
      if task.id == "f"
        service.handle_failure(error_message: "down", retries: 1, retry_timeout: 3)
      else
        service.handle_bpmn_error("E1")
      end
    end
    offer("id" => "f")
    offer("id" => "e")
    c.start
    eventually { calls("/failure").first && calls("/bpmnError").first }
    assert_equal({ "errorMessage" => "down", "retries" => 1, "retryTimeout" => 3000, "workerId" => c.worker_id }, calls("/failure").first.json)
  end

  def test_a_handler_that_returns_without_ending_the_task_unlocks_it
    c = client
    c.subscribe("topic-a") { |_t, _s| nil }
    offer
    c.start
    eventually { calls("/unlock").first }
    assert(@logger.messages.any? { |m| m.start_with?("WARN") && m.include?("returned without ending task task-1") })
  end

  def test_extend_lock_does_not_end_the_task
    c = client
    c.subscribe("topic-a") do |_t, service|
      service.extend_lock(120)
      service.complete
    end
    offer
    c.start
    eventually { calls("/complete").first }
    assert_equal 120_000, calls("/extendLock").first.json["newDuration"]
    assert_empty calls("/unlock")
  end

  def test_a_handler_that_raises_after_ending_the_task_reports_nothing_more
    c = client
    c.subscribe("topic-a") do |_t, service|
      service.complete
      raise "late"
    end
    offer
    c.start
    eventually { c.active_tasks.zero? && calls("/complete").first }
    assert_empty calls("/failure")
    assert(@logger.messages.any? { |m| m.include?("late") })
  end

  def test_when_the_failure_cannot_be_reported_it_is_logged_and_the_client_goes_on
    @engine.on(%r{POST .*/failure\z}) { [500, { "type" => "X", "message" => "engine down" }] }
    c = client
    c.subscribe("topic-a") { |_t, _s| raise "boom" }
    offer("id" => "a")
    c.start
    eventually { @logger.messages.any? { |m| m.include?("could not report the failure of task a") && m.include?("engine down") } }
    offer("id" => "b")
    eventually { calls("/failure").size == 2 }
  end

  # A URL an interceptor broke raises URI::InvalidURIError from the transport: not a gem error.
  def breaking(suffix) = ->(req) { req.url = "http://exa mple/" if req.url.end_with?(suffix) }

  def test_a_foreign_error_while_reporting_a_failure_is_logged_and_the_client_goes_on
    c = client(interceptors: [breaking("/failure")])
    c.subscribe("topic-a") { |_t, _s| raise "boom" }
    offer("id" => "a")
    c.start
    eventually { @logger.messages.any? { |m| m.include?("could not report the failure of task a") && m.include?("URI::InvalidURIError") } }
    offer("id" => "b")
    eventually { @logger.messages.any? { |m| m.include?("could not report the failure of task b") } }
    assert c.running?
  end

  def test_a_foreign_error_while_unlocking_is_logged_and_the_client_goes_on
    c = client(interceptors: [breaking("/unlock")])
    c.subscribe("other") { nil }
    offer("id" => "a") # topic-a has no handler: the client unlocks it
    c.start
    eventually { @logger.messages.any? { |m| m.include?("could not unlock task a") && m.include?("URI::InvalidURIError") } }
    assert c.running?
    offer("id" => "b")
    eventually { @logger.messages.any? { |m| m.include?("could not unlock task b") } }
  end

  def test_a_poll_error_while_stopping_is_logged
    holder = []
    stopper = lambda do |req|
      next unless req.url.end_with?("fetchAndLock")

      holder.first.stop
      raise "transport broke"
    end
    c = client(interceptors: [stopper])
    holder << c
    c.subscribe("topic-a") { nil }
    c.start
    eventually { @logger.messages.any? { |m| m.start_with?("WARN") && m.include?("poll failed while stopping") && m.include?("transport broke") } }
    refute c.running?
  end

  def test_tasks_of_an_unsubscribed_topic_are_unlocked
    c = client
    c.subscribe("other") { nil }
    offer("topicName" => "gone")
    c.start
    eventually { calls("/unlock").first }
    assert_match(/no longer subscribed/, @logger.messages.find { |m| m.include?("releasing") })
  end

  def test_read_only_variables_make_a_handler_fail_loudly
    c = client
    c.subscribe("topic-a") { |task, _s| task.variables["x"] = 1 }
    offer
    c.start
    eventually { calls("/failure").first }
    assert_match(/read-only/, calls("/failure").first.json["errorMessage"])
  end

  def test_file_variable_is_loaded_through_the_engine
    @engine.on("GET /engine-rest/process-instance/pi-1/variables/doc/data") { [200, "PDF-bytes".b] }
    c = client
    content = nil
    c.subscribe("topic-a") do |task, service|
      content = task.variables["doc"].load.content
      service.complete
    end
    offer("variables" => { "doc" => { "type" => "File", "value" => nil, "valueInfo" => { "filename" => "a.pdf" } } })
    c.start
    eventually { calls("/complete").first }
    assert_equal "PDF-bytes", content
  end

  # --- polling, back-off and lifecycle -------------------------------------------------------

  def test_poll_errors_back_off_and_recover
    failures = 0
    @engine.on(FETCH) do
      failures += 1
      next [503, { "type" => "X", "message" => "unavailable" }] if failures <= 3

      [200, []]
    end
    c = client(interval: 0.01, backoff_factor: 2, backoff_max_delay: 0.05)
    c.subscribe("topic-a") { nil }
    started = Process.clock_gettime(Process::CLOCK_MONOTONIC)
    c.start
    eventually { fetches.size >= 5 }
    elapsed = Process.clock_gettime(Process::CLOCK_MONOTONIC) - started
    assert_operator elapsed, :>=, 0.02 + 0.04 + 0.05 # 0.01*2, 0.01*4, capped at 0.05 between the three failures and the next poll
    assert(@logger.messages.count { |m| m.start_with?("ERROR poll failed") } >= 3)
    assert_match(/\(3 in a row\)/, @logger.messages.find { |m| m.include?("(3 in a row)") })
  end

  def test_a_successful_poll_resets_the_failure_count
    answers = Queue.new
    [503, 200, 503, 200, 200].each { |status| answers << status }
    @engine.on(FETCH) do
      status = answers.empty? ? 200 : answers.pop
      status == 200 ? [200, []] : [status, { "message" => "x" }]
    end
    c = client
    c.subscribe("topic-a") { nil }
    c.start
    eventually { fetches.size >= 5 }
    lines = @logger.messages.select { |m| m.start_with?("ERROR poll failed") }
    assert(lines.all? { |m| m.include?("(1 in a row)") }, lines.inspect)
  end

  def test_unexpected_engine_answers_do_not_kill_the_loop
    calls = 0
    @engine.on(FETCH) do
      calls += 1
      calls == 1 ? [200, "not json"] : [200, []]
    end
    c = client
    c.subscribe("topic-a") { nil }
    c.start
    eventually { fetches.size >= 3 }
    assert c.running?
  end

  def test_stop_waits_for_running_handlers_and_does_not_fetch_again
    release = Queue.new
    started = Queue.new
    c = client
    c.subscribe("topic-a") do |_t, service|
      started << true
      release.pop
      service.complete
    end
    offer
    c.start
    started.pop
    stopper = Thread.new { c.stop }
    eventually { !c.running? }
    sleep 0.05
    assert_predicate stopper, :alive?, "stop must wait for the running handler"
    fetched = fetches.size
    release << true
    stopper.join(10)
    refute_predicate stopper, :alive?
    assert_equal 1, calls("/complete").size
    assert_equal fetched, fetches.size, "no fetch after stop"
    assert_equal 0, c.active_tasks
  end

  def test_stop_cancels_a_long_poll_in_progress
    @engine.on(FETCH) do
      sleep 5
      [200, []]
    end
    c = client(async_response_timeout: 30)
    c.subscribe("topic-a") { nil }
    c.start
    eventually { fetches.first }
    started = Process.clock_gettime(Process::CLOCK_MONOTONIC)
    c.stop
    assert_operator Process.clock_gettime(Process::CLOCK_MONOTONIC) - started, :<, 2
    refute c.running?
  end

  def test_stop_with_timeout_raises_when_handlers_still_run
    release = Queue.new
    started = Queue.new
    c = client
    c.subscribe("topic-a") do |_t, service|
      started << true
      release.pop
      service.complete
    end
    offer
    c.start
    started.pop
    error = assert_raises(ClientError) { c.stop(timeout: 0.1) }
    assert_match(/1 handler\(s\) still running/, error.message)
    release << true
    c.stop(timeout: 10)
    assert_equal 1, calls("/complete").size
  end

  def test_start_is_idempotent_and_restart_after_stop_works
    c = client
    c.subscribe("topic-a") { |_t, s| s.complete }
    assert_same c, c.start
    assert_same c, c.start
    c.stop
    refute c.running?
    c.start
    offer
    eventually { calls("/complete").first }
  end

  def test_stop_without_start_is_harmless
    client.stop
  end

  def test_max_parallel_executions_bounds_the_handlers
    release = Queue.new
    running = Queue.new
    max_seen = 0
    active = 0
    lock = Mutex.new
    c = client(max_tasks: 5, max_parallel_executions: 2)
    c.subscribe("topic-a") do |_t, service|
      lock.synchronize do
        active += 1
        max_seen = [max_seen, active].max
      end
      running << true
      release.pop
      lock.synchronize { active -= 1 }
      service.complete
    end
    5.times { |i| offer("id" => "t#{i}") }
    c.start
    2.times { running.pop }
    sleep 0.1
    assert_equal 2, c.active_tasks
    assert(fetches.all? { |f| f.json["maxTasks"] <= 2 }, "never fetches more than the free slots")
    5.times { release << true }
    eventually { calls("/complete").size == 5 }
    assert_equal 2, max_seen
  end

  def test_auto_start
    c = client(auto_start: true)
    assert c.running?
  end

  def test_run_stops_on_a_signal_and_restores_the_previous_handler
    c = client
    c.subscribe("topic-a") { |_t, s| s.complete }
    offer
    previous = Signal.trap("USR1", "IGNORE")
    runner = Thread.new { c.run(signals: %w[USR1]) }
    eventually { c.running? }
    eventually { calls("/complete").first }
    Process.kill("USR1", Process.pid)
    runner.join(10)
    refute_predicate runner, :alive?
    refute c.running?
    assert_equal "IGNORE", Signal.trap("USR1", previous || "DEFAULT")
  end

  def test_stop_from_inside_a_handler_does_not_deadlock
    c = client
    c.subscribe("topic-a") do |_t, service|
      service.complete
      c.stop
    end
    offer
    c.start
    eventually { !c.running? }
    eventually { c.active_tasks.zero? }
  end
end
