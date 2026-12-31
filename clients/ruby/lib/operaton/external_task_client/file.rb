# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

module Operaton
  module ExternalTaskClient
    # A file variable. Create one with {.from_content} or {.from_path}; files received from the
    # engine are loaded on demand with {#load}.
    class OperatonFile
      attr_reader :filename, :mime_type, :encoding

      # @param content [String] bytes (or text, taken as UTF-8)
      def self.from_content(content, filename:, mime_type: nil, encoding: nil)
        raise ClientError, "a file needs a filename" if filename.nil? || filename.to_s.empty?
        raise ClientError, "file content must be a String, got #{content.class}" unless content.is_a?(String)

        new(filename.to_s, content.b, nil, mime_type, encoding)
      end

      # Reads a local file; the filename defaults to its base name.
      def self.from_path(path, filename: nil, mime_type: nil, encoding: nil)
        from_content(::File.binread(path), filename: filename || ::File.basename(path), mime_type: mime_type, encoding: encoding)
      end

      # @api private A file whose content is fetched on demand.
      def self.remote(filename, mime_type: nil, encoding: nil, &loader)
        raise ClientError, "a remote file needs a loader" unless loader

        new(filename, nil, loader, mime_type, encoding)
      end

      def initialize(filename, content, loader, mime_type, encoding)
        @filename = filename
        @content = content
        @loader = loader
        @mime_type = mime_type
        @encoding = encoding
      end
      private_class_method :new

      def loaded? = !@content.nil?

      # The content as a binary String. Raises when a remote file was not loaded yet.
      def content
        raise ClientError, "File '#{@filename}' is not loaded; call load first" if @content.nil?

        @content
      end

      # Fetches the content of a remote file (does nothing for a file that has its content).
      def load
        @content ||= @loader.call.b
        self
      end

      def inspect = "#<#{self.class.name} #{@filename}#{loaded? ? " #{@content.bytesize} bytes" : ' (not loaded)'}>"
    end
  end
end
