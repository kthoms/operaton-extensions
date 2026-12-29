# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

module Operaton
  module ExternalTaskClient
    TASK_WIRE_KEYS = {
      id: "id", topic_name: "topicName", worker_id: "workerId", retries: "retries", priority: "priority",
      lock_expiration_time: "lockExpirationTime", activity_id: "activityId",
      activity_instance_id: "activityInstanceId", execution_id: "executionId",
      process_definition_id: "processDefinitionId", process_definition_key: "processDefinitionKey",
      process_definition_version_tag: "processDefinitionVersionTag", process_instance_id: "processInstanceId",
      tenant_id: "tenantId", business_key: "businessKey", error_message: "errorMessage",
      error_details: "errorDetails", suspended: "suspended", create_time: "createTime",
      extension_properties: "extensionProperties"
    }.freeze

    # An external task as the engine reports it, with read-only typed {Variables}.
    ExternalTask = Data.define(
      :id, :topic_name, :worker_id, :retries, :priority, :lock_expiration_time, :activity_id,
      :activity_instance_id, :execution_id, :process_definition_id, :process_definition_key,
      :process_definition_version_tag, :process_instance_id, :tenant_id, :business_key, :error_message,
      :error_details, :suspended, :create_time, :extension_properties, :variables
    ) do
      # @api private
      def self.from_wire(hash, variables)
        new(**TASK_WIRE_KEYS.transform_values { |key| hash[key] }, variables: variables)
      end

      # The task without its variables, as a Hash.
      def info = to_h.except(:variables)
    end

    # The actions on a locked external task, addressed by task (or task id). Durations are seconds.
    class TaskService
      def initialize(engine)
        @engine = engine
      end

      # Completes the task, optionally with process variables and variables local to the execution.
      def complete(task, variables = nil, local_variables = nil)
        id = task_id(task)
        @engine.complete(id, Variables.to_wire(variables), Variables.to_wire(local_variables))
        nil
      end

      # Reports a technical failure; with +retries+ 0 the engine creates an incident.
      def handle_failure(task, error_message:, error_details: nil, retries: 0, retry_timeout: 0)
        id = task_id(task)
        raise ClientError, MISSING_ERROR_MESSAGE if error_message.nil? || error_message.to_s.empty?
        raise ClientError, "retries must be an Integer of zero or more" unless retries.is_a?(Integer) && retries >= 0

        failure = { "errorMessage" => error_message.to_s, "retries" => retries, "retryTimeout" => Durations.to_ms(retry_timeout, "retry_timeout", allow_zero: true) }
        failure["errorDetails"] = error_details.to_s unless error_details.nil?
        @engine.handle_failure(id, failure)
        nil
      end

      # Reports a BPMN error, caught by an error boundary or event sub process with a matching code.
      def handle_bpmn_error(task, error_code, error_message = nil, variables = nil)
        id = task_id(task)
        raise ClientError, MISSING_ERROR_CODE if error_code.nil? || error_code.to_s.empty?

        @engine.handle_bpmn_error(id, error_code.to_s, error_message&.to_s, Variables.to_wire(variables))
        nil
      end

      # Sets the lock to +duration+ seconds from now.
      def extend_lock(task, duration)
        id = task_id(task)
        @engine.extend_lock(id, Durations.to_ms(duration, "duration"))
        nil
      end

      # Releases the lock without completing, so any worker can fetch the task again.
      def unlock(task)
        @engine.unlock(task_id(task))
        nil
      end

      # Sets variables on the task's process instance, or with +local: true+ on its execution.
      # The task must be an {ExternalTask}, not just its id.
      def set_variables(task, variables, local: false)
        task_id(task)
        raise ClientError, "set_variables needs the task object, not just its id" unless task.respond_to?(:process_instance_id) && task.respond_to?(:execution_id)

        wire = Variables.to_wire(variables) || {}
        if local
          @engine.set_variables(wire, execution_id: task.execution_id)
        else
          @engine.set_variables(wire, process_instance_id: task.process_instance_id)
        end
        nil
      end

      # A view of this service with the task fixed; +on_done+ is called after a call that ends the task.
      def bind(task, &on_done)
        BoundTaskService.new(self, task, on_done)
      end

      private

      def task_id(task)
        id = task.respond_to?(:id) ? task.id : task
        id = nil unless id.is_a?(String)
        raise ClientError, MISSING_TASK if id.nil? || id.to_s.empty?

        id.to_s
      end
    end

    # A {TaskService} with the task fixed: what a handler receives. A handler ends the task with
    # exactly one of +complete+, +handle_failure+, +handle_bpmn_error+ and +unlock+.
    class BoundTaskService
      def initialize(service, task, on_done)
        @service = service
        @task = task
        @on_done = on_done
      end

      def complete(variables = nil, local_variables = nil) = ending { @service.complete(@task, variables, local_variables) }

      def handle_failure(**options) = ending { @service.handle_failure(@task, **options) }

      def handle_bpmn_error(error_code, error_message = nil, variables = nil) = ending { @service.handle_bpmn_error(@task, error_code, error_message, variables) }

      def unlock = ending { @service.unlock(@task) }

      def extend_lock(duration) = @service.extend_lock(@task, duration)

      def set_variables(variables, local: false) = @service.set_variables(@task, variables, local: local)

      private

      def ending
        yield
        @on_done&.call
        nil
      end
    end

    # @api private
    module Durations
      # Seconds (Numeric) to whole milliseconds, rounded up.
      def self.to_ms(seconds, name, allow_zero: false)
        valid = seconds.is_a?(Numeric) && !seconds.is_a?(Complex) && seconds.to_f.finite? && (allow_zero ? seconds >= 0 : seconds.positive?)
        raise ClientError, "#{name} must be #{allow_zero ? 'zero or a positive' : 'a positive'} number of seconds, got #{seconds.inspect}" unless valid

        (seconds * 1000).ceil
      end
    end
  end
end
