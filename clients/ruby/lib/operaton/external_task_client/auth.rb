# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

module Operaton
  module ExternalTaskClient
    # The request an interceptor may change: method (String), url (String), headers (Hash) and body.
    Request = Struct.new(:method, :url, :headers, :body)

    # Authentication: callables that put an Authorization header on a request.
    # Credentials never appear in inspect, to_s or an error message.
    module Auth
      HEADER_VALUE_FORBIDDEN = /[\u0000-\u001f\u007f]/

      # Sends HTTP basic credentials.
      class Basic
        def initialize(username, password)
          raise ClientError, "basic authentication needs a username" if username.nil? || username.to_s.empty?
          raise ClientError, "basic authentication needs a password" if password.nil? || password.to_s.empty?
          raise ClientError, "the user name of basic authentication must not contain ':'" if username.to_s.include?(":")

          @header = "Basic #{["#{username}:#{password}".b].pack('m0')}"
          freeze
        end

        def call(request)
          request.headers["Authorization"] = @header
        end

        def inspect = "#<#{self.class.name} (credentials hidden)>"
        alias to_s inspect
      end

      # Sends a bearer token. The token is a String, or a callable returning the current token,
      # which is called for every request (token refresh).
      class Bearer
        def initialize(token)
          @source = token
          check(token) unless token.respond_to?(:call)
        end

        def call(request)
          token = @source.respond_to?(:call) ? @source.call : @source
          check(token)
          request.headers["Authorization"] = "Bearer #{token}"
        end

        def inspect = "#<#{self.class.name} (token hidden)>"
        alias to_s inspect

        private

        def check(token)
          raise ClientError, "bearer authentication needs a token (got #{token.nil? ? 'nil' : 'an empty or non-String value'})" unless token.is_a?(String) && !token.empty?
          raise ClientError, "the bearer token must not contain line breaks or control characters" if token.match?(HEADER_VALUE_FORBIDDEN)
        end
      end

      def self.basic(username, password) = Basic.new(username, password)

      # @param token [String, nil] the token
      # @yield returns the current token, when no token String is given
      def self.bearer(token = nil, &block)
        raise ClientError, "bearer authentication needs a token or a block" if token.nil? && block.nil?

        Bearer.new(token || block)
      end
    end
  end
end
