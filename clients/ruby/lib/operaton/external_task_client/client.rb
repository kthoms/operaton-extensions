# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "securerandom"

module Operaton
  module ExternalTaskClient
    # The handle {Client#subscribe} returns.
    class Subscription
      attr_reader :topic

      def initialize(topic, &on_unsubscribe)
        @topic = topic
        @on_unsubscribe = on_unsubscribe
      end

      # Stops fetching tasks for the topic; handlers already running are not interrupted.
      def unsubscribe = @on_unsubscribe.call
    end

    # An external task client: polls the engine with fetch-and-lock, runs the handler subscribed to
    # each task's topic and reports the result. All durations are seconds.
    #
    #   client = Operaton::ExternalTaskClient::Client.new(base_url: "http://localhost:8080/engine-rest")
    #   client.subscribe("charge-card", variables: %w[amount]) do |task, service|
    #     service.complete(charged: task.variables["amount"])
    #   end
    #   client.run # blocks until SIGINT or SIGTERM, then finishes the running handlers
    class Client
      # Raised into the polling thread to cancel a long poll in progress.
      class PollAborted < Exception; end # rubocop:disable Lint/InheritException

      DEFAULTS = {
        max_tasks: 10, async_response_timeout: 30, lock_duration: 50, interval: 0.3, request_timeout: 30,
        max_attempts: 3, retry_timeout: 5, backoff_factor: 2, backoff_max_delay: 60
      }.freeze
      SUBSCRIPTION_OPTIONS = %i[
        lock_duration variables local_variables business_key process_definition_id process_definition_ids
        process_definition_key process_definition_keys process_definition_version_tag process_variables
        tenant_id tenant_ids without_tenant_id include_extension_properties
      ].freeze
      Entry = Struct.new(:topic, :handler, :options)

      # The task actions, for use outside of a handler (task given as {ExternalTask} or id).
      attr_reader :task_service, :worker_id

      # @param base_url [String] REST root of the engine, e.g. http://localhost:8080/engine-rest
      # @param worker_id [String, nil] identifies this worker in locks (default: a random id per client)
      # @param max_tasks [Integer] tasks per fetch-and-lock request
      # @param max_parallel_executions [Integer, nil] handlers at the same time (default: max_tasks)
      # @param async_response_timeout [Numeric] long polling: how long the engine holds a fetch open; 0 disables
      # @param lock_duration [Numeric] default lock duration of a topic
      # @param interval [Numeric] pause between polls (not applied right after a poll that returned tasks)
      # @param backoff_factor [Numeric] the pause after failed polls grows by this factor per failure ...
      # @param backoff_max_delay [Numeric] ... up to this
      # @param use_priority [Boolean] fetch tasks by priority
      # @param sorting [Array<Hash>, nil] e.g. [{ sort_by: "createTime", sort_order: "asc" }]
      # @param auth [#call, nil] {Auth.basic} or {Auth.bearer}
      # @param interceptors [Array<#call>] called with the {Request} of every call, after +auth+
      # @param logger [#debug, #info, #warn, #error, nil] default: {StderrLogger}; {NullLogger} logs nothing
      # @param request_timeout [Numeric] timeout of a single request (a long poll gets +async_response_timeout+ on top)
      # @param max_attempts [Integer] a failing handler: the first failure sets retries to max_attempts - 1
      # @param retry_timeout [Numeric] seconds before a failed task is fetched again
      # @param ca_file [String, nil] CA bundle for https
      # @param auto_start [Boolean] start polling right away
      def initialize(base_url:, worker_id: nil, max_tasks: DEFAULTS[:max_tasks], max_parallel_executions: nil,
                     async_response_timeout: DEFAULTS[:async_response_timeout], lock_duration: DEFAULTS[:lock_duration],
                     interval: DEFAULTS[:interval], backoff_factor: DEFAULTS[:backoff_factor],
                     backoff_max_delay: DEFAULTS[:backoff_max_delay], use_priority: true, sorting: nil, auth: nil,
                     interceptors: [], logger: nil, request_timeout: DEFAULTS[:request_timeout],
                     max_attempts: DEFAULTS[:max_attempts], retry_timeout: DEFAULTS[:retry_timeout], ca_file: nil,
                     auto_start: false)
        @worker_id = (worker_id || "operaton-ruby-#{SecureRandom.uuid}").to_s
        raise ClientError, "worker_id must not be empty" if @worker_id.empty?

        @logger = logger || StderrLogger.new
        @max_tasks = positive_integer("max_tasks", max_tasks)
        @max_parallel = positive_integer("max_parallel_executions", max_parallel_executions || @max_tasks)
        @async_response_timeout_ms = non_negative("async_response_timeout", async_response_timeout).zero? ? 0 : Durations.to_ms(async_response_timeout, "async_response_timeout")
        @lock_duration_ms = Durations.to_ms(lock_duration, "lock_duration")
        @interval = non_negative("interval", interval)
        @backoff_factor = positive("backoff_factor", backoff_factor)
        @backoff_max_delay = positive("backoff_max_delay", backoff_max_delay)
        @use_priority = use_priority ? true : false
        @sorting = sorting && sorting_wire(sorting)
        @max_attempts = positive_integer("max_attempts", max_attempts)
        @retry_timeout = non_negative("retry_timeout", retry_timeout)
        Durations.to_ms(request_timeout, "request_timeout")

        @engine = EngineService.new(
          base_url: base_url, worker_id: @worker_id, request_timeout: request_timeout, ca_file: ca_file,
          interceptors: [*auth, *interceptors].each { |i| raise ClientError, "an interceptor must respond to call" unless i.respond_to?(:call) }
        )
        @task_service = TaskService.new(@engine)

        @mutex = Mutex.new
        @cond = ConditionVariable.new
        @subscriptions = {}
        @handler_threads = Set.new
        @running = false
        @in_request = false
        @poll_thread = nil
        start if auto_start
      end

      # Subscribes a handler to the tasks of +topic+; the handler is the block or +handler+ (a callable
      # taking the {ExternalTask} and a {BoundTaskService}).
      #
      # The handler must end the task with one of +complete+, +handle_failure+, +handle_bpmn_error+ or
      # +unlock+. If it raises, the task is reported as failed (a raised {BpmnError} becomes a BPMN error);
      # if it returns without ending the task, the task is unlocked.
      #
      # @param variables [Array<String>, nil] names of the variables to fetch; all when nil, none when empty
      # @param process_variables [Hash, nil] only tasks of instances having these process variable values
      # @return [Subscription]
      # @raise [ClientError] when the topic already has a handler
      def subscribe(topic, handler = nil, **options, &block)
        raise ClientError, "Couldn't subscribe: a topic name is required" if topic.nil? || topic.to_s.empty?

        handler ||= block
        raise ClientError, MISSING_HANDLER unless handler.respond_to?(:call)

        unknown = options.keys - SUBSCRIPTION_OPTIONS
        raise ClientError, "unknown subscription option(s): #{unknown.join(', ')}" unless unknown.empty?

        Durations.to_ms(options[:lock_duration], "lock_duration") if options.key?(:lock_duration)
        topic = topic.to_s
        entry = Entry.new(topic, handler, options)
        @mutex.synchronize do
          raise ClientError, "#{ALREADY_SUBSCRIBED}: #{topic}" if @subscriptions.key?(topic)

          @subscriptions[topic] = entry
        end
        Subscription.new(topic) { @mutex.synchronize { @subscriptions.delete(topic) if @subscriptions[topic].equal?(entry) } }
      end

      def running? = @mutex.synchronize { @running }

      # Number of handlers running right now.
      def active_tasks = @mutex.synchronize { @handler_threads.size }

      # Starts polling in a background thread. Does nothing when already started.
      def start
        @mutex.synchronize do
          return self if @running
          raise ClientError, "The client is still stopping; wait for stop to return before start" if @poll_thread

          @running = true
          @poll_thread = Thread.new { poll_loop }
          @poll_thread.name = "operaton-poll"
        end
        self
      end

      # Stops polling and waits for the running handlers to finish. A long poll in progress is
      # cancelled; tasks the engine locked at that very moment are released when their lock expires.
      #
      # @param timeout [Numeric, nil] seconds to wait for handlers; raises {ClientError} when some still run
      #   (they keep running)
      def stop(timeout: nil)
        deadline = timeout && (now + timeout)
        poll_thread = @mutex.synchronize do
          @running = false
          thread = @poll_thread
          thread.raise(PollAborted) if thread&.alive? && @in_request && thread != Thread.current
          @cond.broadcast
          thread
        end
        poll_thread&.join unless poll_thread == Thread.current
        wait_for_handlers(deadline, timeout)
        @mutex.synchronize { @poll_thread = nil if @poll_thread.equal?(poll_thread) }
        nil
      end

      # Starts the client, blocks until one of +signals+ arrives, then stops it (running handlers finish).
      def run(signals: %w[INT TERM])
        queue = Queue.new
        previous = signals.to_h { |signal| [signal, Signal.trap(signal) { queue << signal }] }
        begin
          start
          queue.pop
        ensure
          stop
          previous.each { |signal, handler| Signal.trap(signal, handler || "DEFAULT") }
        end
      end

      private

      def now = Process.clock_gettime(Process::CLOCK_MONOTONIC)

      def wait_for_handlers(deadline, timeout)
        @mutex.synchronize do
          loop do
            others = @handler_threads.size - (@handler_threads.include?(Thread.current) ? 1 : 0)
            return if others.zero?

            remaining = deadline && (deadline - now)
            raise ClientError, "stop(): #{others} handler(s) still running after #{timeout} s" if remaining && remaining <= 0

            @cond.wait(@mutex, remaining)
          end
        end
      end

      def poll_loop
        failures = 0
        while running?
          delay = @interval
          begin
            received = poll_once
            failures = 0
            delay = 0 if received.positive?
          rescue StandardError => e
            unless running?
              @logger.warn("poll failed while stopping: #{describe(e)}")
              break
            end

            failures += 1
            delay = [[@interval, 0.001].max * (@backoff_factor**failures), @backoff_max_delay].min
            @logger.error("poll failed (#{failures} in a row), next poll in #{delay.round(3)} s: #{describe(e)}")
          end
          sleep_for(delay) if running? && delay.positive?
        end
      rescue PollAborted
        @logger.debug("poll cancelled by stop")
      end

      # One fetch-and-lock round; returns the number of tasks received (0 when it did not fetch).
      # Only the HTTP call can be interrupted by stop: tasks that arrived are always dispatched.
      def poll_once
        Thread.handle_interrupt(PollAborted => :never) do
          payload = build_request
          next 0 unless payload

          tasks = begin
            @mutex.synchronize { @in_request = true }
            Thread.handle_interrupt(PollAborted => :immediate) { @engine.fetch_and_lock(payload, @async_response_timeout_ms) }
          ensure
            @mutex.synchronize { @in_request = false }
          end
          tasks.each { |task| dispatch(task) }
          tasks.size
        end
      end

      def build_request
        entries, free = @mutex.synchronize { [@subscriptions.values, @max_parallel - @handler_threads.size] }
        count = [@max_tasks, free].min
        return nil if count <= 0 || entries.empty? || !running?

        payload = { "maxTasks" => count, "usePriority" => @use_priority, "topics" => entries.map { |entry| topic_wire(entry) } }
        payload["asyncResponseTimeout"] = @async_response_timeout_ms if @async_response_timeout_ms.positive?
        payload["sorting"] = @sorting if @sorting
        payload
      end

      def topic_wire(entry) # rubocop:disable Metrics/AbcSize, Metrics/CyclomaticComplexity
        o = entry.options
        topic = { "topicName" => entry.topic,
                  "lockDuration" => o.key?(:lock_duration) ? Durations.to_ms(o[:lock_duration], "lock_duration") : @lock_duration_ms }
        topic["variables"] = o[:variables].map(&:to_s) unless o[:variables].nil?
        topic["localVariables"] = o[:local_variables] unless o[:local_variables].nil?
        topic["businessKey"] = o[:business_key] unless o[:business_key].nil?
        topic["processDefinitionId"] = o[:process_definition_id] unless o[:process_definition_id].nil?
        topic["processDefinitionIdIn"] = o[:process_definition_ids] unless o[:process_definition_ids].nil?
        topic["processDefinitionKey"] = o[:process_definition_key] unless o[:process_definition_key].nil?
        topic["processDefinitionKeyIn"] = o[:process_definition_keys] unless o[:process_definition_keys].nil?
        topic["processDefinitionVersionTag"] = o[:process_definition_version_tag] unless o[:process_definition_version_tag].nil?
        topic["processVariables"] = o[:process_variables].transform_keys(&:to_s) unless o[:process_variables].nil?
        topic["tenantIdIn"] = [*o[:tenant_ids], *o[:tenant_id]] if o.key?(:tenant_ids) || o.key?(:tenant_id)
        topic["withoutTenantId"] = o[:without_tenant_id] unless o[:without_tenant_id].nil?
        topic["includeExtensionProperties"] = o.fetch(:include_extension_properties, false) ? true : false
        topic
      end

      def sleep_for(seconds)
        deadline = now + seconds
        @mutex.synchronize do
          while @running && (remaining = deadline - now).positive?
            @cond.wait(@mutex, remaining)
          end
        end
      end

      def dispatch(fetched)
        thread = nil
        @mutex.synchronize do
          thread = Thread.new do
            @mutex.synchronize { nil } # wait until dispatch registered this thread
            handle(fetched)
          ensure
            @mutex.synchronize do
              @handler_threads.delete(Thread.current)
              @cond.broadcast
            end
          end
          @handler_threads << thread
        end
        thread
      end

      def handle(fetched)
        entry, running = @mutex.synchronize { [@subscriptions[fetched["topicName"]], @running] }
        if entry && running
          execute(fetched, entry)
        else
          why = entry ? "the client is stopping" : "topic '#{fetched['topicName']}' is no longer subscribed"
          release(fetched["id"], why)
        end
      end

      def release(id, why)
        @logger.warn("releasing task #{id}: #{why}")
        @task_service.unlock(id)
      rescue StandardError => e
        @logger.error("could not unlock task #{id}; its lock expires on its own: #{describe(e)}")
      end

      def execute(fetched, entry)
        variables = Variables.new(fetched["variables"] || {}, read_only: true,
                                                              file_loader: ->(name) { @engine.file_content(fetched["processInstanceId"], fetched["executionId"], name) })
        task = ExternalTask.from_wire(fetched, variables)
        ended = false
        service = @task_service.bind(task) { ended = true }
        begin
          entry.handler.call(task, service)
        rescue SignalException, SystemExit, NoMemoryError
          raise
        rescue Exception => e # rubocop:disable Lint/RescueException -- SystemStackError and custom Exception subclasses must not kill the worker thread with the task locked
          report_handler_error(entry, task, service, e, ended)
          return
        end
        return if ended

        @logger.warn("handler for topic '#{entry.topic}' returned without ending task #{task.id}; unlocking it")
        release(task.id, "the handler did not complete, fail or unlock it")
      end

      def report_handler_error(entry, task, service, error, ended)
        if error.is_a?(BpmnError)
          @logger.info("handler for topic '#{entry.topic}' raised BPMN error #{error.code} on task #{task.id}")
        else
          @logger.error("handler for topic '#{entry.topic}' failed on task #{task.id}: #{describe(error)}")
          @logger.debug((error.backtrace || []).join("\n"))
        end
        return if ended # the task was already ended; nothing left to report

        begin
          if error.is_a?(BpmnError)
            service.handle_bpmn_error(error.code, error.message, error.variables)
          else
            service.handle_failure(**failure_for(task, error))
          end
        rescue StandardError => e
          @logger.error("could not report the failure of task #{task.id}; its lock expires on its own: #{describe(e)}")
        end
      end

      def failure_for(task, error)
        retries = task.retries.nil? ? @max_attempts - 1 : task.retries - 1
        message = error.message.to_s.empty? ? (error.class.name || error.class.inspect) : error.message
        { error_message: message, error_details: ["#{error.class}: #{error.message}", *error.backtrace].join("\n"),
          retries: [retries, 0].max, retry_timeout: @retry_timeout }
      end

      def describe(error) = "#{error.class}: #{error.message}"

      def sorting_wire(sorting)
        raise ClientError, "sorting must be an Array of Hashes" unless sorting.is_a?(Array) && sorting.all?(Hash)

        sorting.map do |entry|
          sort_by = entry[:sort_by] || entry["sort_by"] || entry["sortBy"]
          order = entry[:sort_order] || entry["sort_order"] || entry["sortOrder"]
          raise ClientError, "sorting: sort_by must be createTime" unless sort_by.to_s == "createTime"
          raise ClientError, "sorting: sort_order must be asc or desc" unless %w[asc desc].include?(order.to_s)

          { "sortBy" => "createTime", "sortOrder" => order.to_s }
        end
      end

      def positive(name, value)
        valid = value.is_a?(Numeric) && !value.is_a?(Complex) && value.to_f.finite? && value.positive?
        raise ClientError, "Option #{name} must be a positive number, got #{value.inspect}" unless valid

        value
      end

      def non_negative(name, value)
        valid = value.is_a?(Numeric) && !value.is_a?(Complex) && value.to_f.finite? && value >= 0
        raise ClientError, "Option #{name} must be zero or positive, got #{value.inspect}" unless valid

        value
      end

      def positive_integer(name, value)
        raise ClientError, "Option #{name} must be a positive Integer, got #{value.inspect}" unless value.is_a?(Integer) && value.positive?

        value
      end
    end
  end
end
