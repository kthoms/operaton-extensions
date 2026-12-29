# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

module Operaton
  module ExternalTaskClient
    # The default logger: one line per message on $stderr, level info and above.
    # Any object with debug, info, warn and error (a ::Logger) can replace it.
    class StderrLogger
      LEVELS = %i[debug info warn error].freeze

      def initialize(level: :info, io: $stderr)
        raise ArgumentError, "unknown log level #{level.inspect}" unless LEVELS.include?(level)

        @threshold = LEVELS.index(level)
        @io = io
      end

      LEVELS.each_with_index do |level, index|
        define_method(level) do |message|
          @io.puts("#{Time.now.utc.strftime('%FT%T.%LZ')} #{level.to_s.upcase} operaton-external-task-client: #{message}") if index >= @threshold
        end
      end
    end

    # Logs nothing.
    class NullLogger
      StderrLogger::LEVELS.each { |level| define_method(level) { |_message| nil } }
    end
  end
end
