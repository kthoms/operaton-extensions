# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "erb"
require "json"
require "net/http"
require "openssl"
require "uri"

module Operaton
  module ExternalTaskClient
    # The REST calls of the external task API, over Net::HTTP. A new connection per request; redirects
    # are not followed (a 3xx is an {EngineError}).
    class EngineService
      NETWORK_ERRORS = [SystemCallError, IOError, EOFError, SocketError, OpenSSL::SSL::SSLError, Net::ProtocolError].freeze
      TIMEOUTS = [Net::OpenTimeout, Net::ReadTimeout, Net::WriteTimeout].freeze
      MAX_BODY_IN_MESSAGE = 2000 # characters of an error body quoted in an error message

      attr_reader :worker_id

      # @param base_url [String] e.g. http://localhost:8080/engine-rest
      def initialize(base_url:, worker_id:, interceptors:, request_timeout:, ca_file: nil)
        @base_url = self.class.normalize_base_url(base_url)
        @worker_id = worker_id
        @interceptors = interceptors
        @request_timeout = request_timeout
        @ca_file = ca_file
      end

      # @return [String] the base URL without a trailing slash
      def self.normalize_base_url(value)
        raise ClientError, MISSING_BASE_URL if value.nil? || value.to_s.strip.empty?

        uri = URI.parse(value.to_s.strip)
        raise ClientError, "base_url must be an http or https URL with a host" unless uri.is_a?(URI::HTTP) && uri.host && !uri.host.empty?
        raise ClientError, "base_url must not contain user info; pass credentials with auth:" if uri.userinfo
        raise ClientError, "base_url must not contain a query or a fragment" if uri.query || uri.fragment

        uri.to_s.sub(%r{/+\z}, "")
      rescue URI::InvalidURIError
        raise ClientError, "base_url is not a valid URL"
      end

      # Sends a request and returns the parsed JSON body (nil for an empty body).
      def request(method, path, json: nil, extra_timeout: 0)
        response = send_request(method, path, json, extra_timeout)
        text = response.body.to_s.dup.force_encoding(Encoding::UTF_8)
        return nil if text.strip.empty?

        JSON.parse(text)
      rescue JSON::ParserError => e
        raise ClientError, "#{method} #{@base_url}#{path}: the response is not JSON (#{e.message})"
      end

      # Sends a request and returns the raw body (a binary String).
      def request_bytes(method, path)
        send_request(method, path, nil, 0).body.to_s.b
      end

      def fetch_and_lock(payload, async_response_timeout_ms)
        result = request("POST", "/external-task/fetchAndLock", json: payload.merge("workerId" => @worker_id),
                                                                extra_timeout: async_response_timeout_ms / 1000.0)
        raise ClientError, "fetchAndLock: expected a JSON array, got #{result.class}" unless result.is_a?(Array)

        result
      end

      def complete(id, variables, local_variables)
        request("POST", "/external-task/#{enc(id)}/complete",
                json: { "workerId" => @worker_id, "variables" => variables, "localVariables" => local_variables }.compact)
      end

      def handle_failure(id, failure)
        request("POST", "/external-task/#{enc(id)}/failure", json: failure.merge("workerId" => @worker_id))
      end

      def handle_bpmn_error(id, error_code, error_message, variables)
        request("POST", "/external-task/#{enc(id)}/bpmnError",
                json: { "workerId" => @worker_id, "errorCode" => error_code, "errorMessage" => error_message, "variables" => variables }.compact)
      end

      def extend_lock(id, new_duration_ms)
        request("POST", "/external-task/#{enc(id)}/extendLock", json: { "workerId" => @worker_id, "newDuration" => new_duration_ms })
      end

      def unlock(id)
        request("POST", "/external-task/#{enc(id)}/unlock", json: {})
      end

      # Sets variables on the process instance, or on the execution when +execution_id+ is given.
      def set_variables(modifications, process_instance_id: nil, execution_id: nil)
        path = if execution_id
                 "/execution/#{enc(execution_id)}/localVariables"
               else
                 "/process-instance/#{enc(process_instance_id)}/variables"
               end
        request("POST", path, json: { "modifications" => modifications })
      end

      # The content of a file variable of a process instance; falls back to the execution's local variable.
      def file_content(process_instance_id, execution_id, name)
        request_bytes("GET", "/process-instance/#{enc(process_instance_id)}/variables/#{enc(name)}/data")
      rescue EngineError => e
        raise unless e.status == 404

        request_bytes("GET", "/execution/#{enc(execution_id)}/localVariables/#{enc(name)}/data")
      end

      private

      def enc(segment)
        segment = segment.to_s
        raise ClientError, "a path segment must not be empty, '.' or '..' (got #{segment.inspect})" if ["", ".", ".."].include?(segment)

        ERB::Util.url_encode(segment)
      end

      def send_request(method, path, json, extra_timeout)
        url = "#{@base_url}#{path}"
        describe = "#{method} #{url}"
        request = Request.new(method, url, { "Accept" => "application/json" }, nil)
        if json
          request.headers["Content-Type"] = "application/json"
          request.body = JSON.generate(json)
        end
        @interceptors.each do |interceptor|
          interceptor.call(request)
        rescue StandardError => e
          raise ClientError, "#{describe}: a request interceptor failed (#{e.class}: #{e.message})"
        end

        response = perform(request, describe, @request_timeout + extra_timeout)
        raise engine_error(describe, response) unless response.is_a?(Net::HTTPSuccess)

        response
      end

      def perform(request, describe, timeout)
        uri = URI.parse(request.url)
        http = Net::HTTP.new(uri.host, uri.port)
        http.use_ssl = uri.scheme == "https"
        http.ca_file = @ca_file if @ca_file
        http.open_timeout = @request_timeout
        http.read_timeout = timeout
        http.write_timeout = @request_timeout
        http.max_retries = 0
        net_request = Net::HTTP.const_get(request.method.capitalize).new(uri.request_uri, request.headers)
        net_request.body = request.body if request.body
        http.start { |connection| connection.request(net_request) }
      rescue *TIMEOUTS => e
        raise ClientError, "#{describe} timed out (#{e.class})"
      rescue *NETWORK_ERRORS => e
        raise ClientError, "#{describe} failed (#{e.class}: #{e.message})"
      end

      def excerpt(text)
        return text if text.length <= MAX_BODY_IN_MESSAGE

        "#{text[0, MAX_BODY_IN_MESSAGE]}... (truncated, #{text.length} characters)"
      end

      def engine_error(describe, response)
        text = response.body.to_s.dup.force_encoding(Encoding::UTF_8)
        type = code = nil
        message = text.empty? ? response.message.to_s : text
        begin
          body = JSON.parse(text)
          if body.is_a?(Hash)
            type = body["type"]
            code = body["code"]
            message = body["message"] || message
          end
        rescue JSON::ParserError
          # not JSON: the raw text stays the message
          nil
        end
        status = response.code.to_i
        message = excerpt(message.to_s)
        EngineError.new("#{describe} -> #{status}#{" #{type}" if type}: #{message}", status: status, type: type, code: code, request: describe)
      end
    end
  end
end
