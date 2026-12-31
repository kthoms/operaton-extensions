# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

module Operaton
  module ExternalTaskClient
    # Base class of every error this gem raises.
    class Error < StandardError; end

    # Misuse of the client or a failure before or around a request: an invalid option, a missing
    # argument, a timeout, a connection failure, a response that is not JSON.
    class ClientError < Error; end

    # A variable value that cannot be represented, or a write to read-only variables.
    class VariableError < ClientError; end

    # The engine answered outside 2xx (a 3xx included: redirects are not followed).
    class EngineError < Error
      # @return [Integer] HTTP status
      attr_reader :status
      # @return [String, nil] the engine's exception type, e.g. "InvalidRequestException"
      attr_reader :type
      # @return [Integer, nil] the engine's error code
      attr_reader :code
      # @return [String, nil] method and URL of the failed request
      attr_reader :request

      def initialize(message, status:, type: nil, code: nil, request: nil)
        super(message)
        @status = status
        @type = type
        @code = code
        @request = request
      end
    end

    # Raise this from a handler to report a BPMN error (an error boundary or event sub process with
    # a matching code catches it) instead of a technical failure.
    class BpmnError < Error
      attr_reader :code, :variables

      def initialize(code, message = nil, variables = nil)
        super(message || code)
        @code = code
        @variables = variables
      end
    end

    MISSING_BASE_URL = "Couldn't instantiate Client: the option base_url is required"
    ALREADY_SUBSCRIBED = "Topic is already subscribed"
    MISSING_HANDLER = "Couldn't subscribe: a handler (a block or a callable) is required"
    MISSING_TASK = "Task or task id is required"
    MISSING_ERROR_CODE = "BPMN error requires an error code"
    MISSING_ERROR_MESSAGE = "Failure requires an error message"
    MISSING_DURATION = "A positive duration in seconds is required"
  end
end
