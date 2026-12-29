# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "json"

module Operaton
  module ExternalTaskClient
    # A value together with its engine type. Create with the {Typed} helpers; {Variables#typed}
    # returns instances. A plain Hash is never mistaken for a typed value.
    TypedValue = Struct.new(:type, :value, :value_info) do
      def initialize(type, value, value_info = {})
        super
      end
    end

    # Explicitly typed values, for when inference from the Ruby value is not what you want.
    module Typed
      def self.string(value) = TypedValue.new("String", value)
      def self.boolean(value) = TypedValue.new("Boolean", value)
      def self.short(value) = TypedValue.new("Short", value)
      def self.integer(value) = TypedValue.new("Integer", value)
      def self.long(value) = TypedValue.new("Long", value)
      def self.double(value) = TypedValue.new("Double", value)
      # @param value [Time]
      def self.date(value) = TypedValue.new("Date", value)
      # A JSON document: a String is taken as JSON text, anything else is serialized with JSON.generate.
      def self.json(value) = TypedValue.new("Json", value)
      def self.xml(value) = TypedValue.new("Xml", value)
      def self.bytes(value) = TypedValue.new("Bytes", value)
      # @param value [OperatonFile]
      def self.file(value) = TypedValue.new("File", value)
      def self.null = TypedValue.new("Null", nil)

      # A serialized Java object. +value+ is a String in +serialization_data_format+ or, for a JSON
      # format, any value JSON.generate accepts.
      def self.object(value, object_type_name, serialization_data_format = "application/json")
        TypedValue.new("Object", value, { "objectTypeName" => object_type_name, "serializationDataFormat" => serialization_data_format })
      end
    end

    # Process variables with their engine types. The variables of a fetched task are read-only; create
    # writable ones with {.from} or {.new} and pass them to +complete+ or +set_variables+ (a Hash is
    # accepted there as well).
    class Variables
      INT16 = (-(2**15)..((2**15) - 1))
      INT32 = (-(2**31)..((2**31) - 1))
      INT64 = (-(2**63)..((2**63) - 1))
      CANONICAL = %w[Null Boolean Short Integer Long Double String Date Json Xml Bytes Object File].to_h { |t| [t.downcase, t] }.freeze
      DATE_RE = /\A(\d{4})-(\d\d)-(\d\d)T(\d\d):(\d\d):(\d\d)(?:\.(\d+))?(Z|[+-]\d\d:?\d\d)\z/

      # Writable variables holding +values+ (a Hash; each type inferred, or a {TypedValue}).
      def self.from(values)
        new.set_all(values)
      end

      # @api private
      # @param wire [Hash{String => Hash}] variables as the REST API sends them
      def initialize(wire = {}, read_only: false, file_loader: nil)
        @wire = wire.dup
        @dirty = {}
        @read_only = read_only
        @file_loader = file_loader
      end

      def names = @wire.keys
      def key?(name) = @wire.key?(name.to_s)
      alias has? key?

      # The value of a variable, or nil if there is none (use {#key?} to tell a Null variable apart).
      def [](name) = typed(name)&.value
      alias get []

      # The value and its engine type ({TypedValue}), or nil if there is no such variable.
      def typed(name)
        name = name.to_s
        wire = @wire[name]
        wire.nil? ? nil : deserialize(name, wire)
      end

      def to_h = @wire.to_h { |name, wire| [name, deserialize(name, wire).value] }
      def typed_to_h = @wire.to_h { |name, wire| [name, deserialize(name, wire)] }

      # Sets a variable; the type is inferred from the value. Returns self.
      def set(name, value) = set_typed(name, infer(name.to_s, value))
      alias []= set

      # Sets a variable with an explicit type ({Typed}).
      def set_typed(name, typed_value)
        name = name.to_s
        assert_writable(name)
        raise VariableError, "Variable '#{name}': name must not be empty" if name.empty?
        raise VariableError, "Variable '#{name}': expected a TypedValue, got #{typed_value.class}" unless typed_value.is_a?(TypedValue)

        wire = serialize(name, typed_value)
        @wire[name] = wire
        @dirty[name] = wire
        self
      end

      # Sets a variable that is not persisted in history.
      def set_transient(name, value)
        tv = infer(name.to_s, value)
        set_typed(name, TypedValue.new(tv.type, tv.value, tv.value_info.merge("transient" => true)))
      end

      def set_all(values)
        raise VariableError, "variables must be given as a Hash, got #{values.class}" unless values.respond_to?(:each_pair)

        values.each_pair { |name, value| set(name, value) }
        self
      end

      # What changed since creation, in wire format: the variables to send to the engine.
      def dirty_wire = @dirty.dup

      # @api private
      def self.to_wire(input)
        case input
        when nil then nil
        when Variables then input.dirty_wire
        else from(input).dirty_wire
        end
      end

      private

      def assert_writable(name)
        return unless @read_only

        raise VariableError, "Variable '#{name}': the variables of a fetched task are read-only; " \
                             "create new ones with Variables.from({...}) and pass them to complete"
      end

      def infer(name, value)
        case value
        when TypedValue then value
        when nil then Typed.null
        when true, false then Typed.boolean(value)
        when String then Typed.string(value)
        when Integer then infer_integer(name, value)
        when Float
          raise VariableError, "Variable '#{name}': #{value} is not a finite number" unless value.finite?

          Typed.double(value)
        when Time then Typed.date(value)
        when OperatonFile then Typed.file(value)
        when Hash, Array then Typed.json(value)
        else
          raise VariableError, "Variable '#{name}': a #{value.class} cannot be inferred as a variable value; wrap it with Operaton::ExternalTaskClient::Typed"
        end
      end

      def infer_integer(name, value)
        return Typed.integer(value) if INT32.cover?(value)
        return Typed.long(value) if INT64.cover?(value)

        raise VariableError, "Variable '#{name}': #{value} does not fit into 64 bits"
      end

      def serialize(name, tv) # rubocop:disable Metrics/AbcSize, Metrics/CyclomaticComplexity
        type = tv.type
        value = tv.value
        info = (tv.value_info || {}).transform_keys(&:to_s)
        bad = ->(expected) { raise VariableError, "Variable '#{name}': a #{type} value must be #{expected}" }
        case type
        when "Null" then bad.call("nil") unless value.nil?
        when "Boolean" then bad.call("true or false") unless [true, false].include?(value)
        when "Short" then bad.call("a 16-bit Integer") unless value.is_a?(Integer) && INT16.cover?(value)
        when "Integer" then bad.call("a 32-bit Integer") unless value.is_a?(Integer) && INT32.cover?(value)
        when "Long" then bad.call("a 64-bit Integer") unless value.is_a?(Integer) && INT64.cover?(value)
        when "Double" then bad.call("a finite Float or Integer") unless value.is_a?(Numeric) && !value.is_a?(Complex) && value.to_f.finite?
        when "String", "Xml" then value = text(name, type, value)
        when "Date" then value = format_date(name, value)
        when "Json" then value = value.is_a?(String) ? text(name, type, value) : generate_json(name, value)
        when "Bytes"
          bad.call("a String of bytes") unless value.is_a?(String)
          value = [value.b].pack("m0")
        when "File"
          bad.call("an OperatonFile") unless value.is_a?(OperatonFile)
          info["filename"] = value.filename
          info["mimetype"] = value.mime_type if value.mime_type
          info["encoding"] = value.encoding if value.encoding
          value = [value.content].pack("m0")
        when "Object" then value, info = serialize_object(name, value, info)
        else raise VariableError, "Variable '#{name}': unknown type '#{type}'"
        end
        value = value.to_f if type == "Double"
        { "type" => type, "value" => value, "valueInfo" => info }
      end

      def serialize_object(name, value, info)
        raise VariableError, "Variable '#{name}': an Object value needs an objectTypeName" if info["objectTypeName"].to_s.empty?

        info["serializationDataFormat"] ||= "application/json"
        return [value, info] if value.is_a?(String)

        raise VariableError, "Variable '#{name}': an Object value in #{info['serializationDataFormat']} must be a String" unless info["serializationDataFormat"].include?("json")

        [generate_json(name, value), info]
      end

      def text(name, type, value)
        raise VariableError, "Variable '#{name}': a #{type} value must be a String" unless value.is_a?(String)

        utf8 = value.encoding == Encoding::BINARY ? value.dup.force_encoding(Encoding::UTF_8) : value.encode(Encoding::UTF_8)
        raise VariableError, "Variable '#{name}': the #{type} value is not valid UTF-8 text; use Typed.bytes for binary data" unless utf8.valid_encoding?

        utf8
      rescue EncodingError => e
        raise VariableError, "Variable '#{name}': the #{type} value cannot be converted to UTF-8 (#{e.message}); use Typed.bytes for binary data"
      end

      def generate_json(name, value)
        JSON.generate(value)
      rescue JSON::JSONError, EncodingError => e
        raise VariableError, "Variable '#{name}': the value cannot be serialized as JSON (#{e.message})"
      end

      def format_date(name, value)
        raise VariableError, "Variable '#{name}': a Date value must be a Time" unless value.is_a?(Time)

        value.getutc.strftime("%Y-%m-%dT%H:%M:%S.%L+0000")
      end

      def deserialize(name, wire)
        raw_type = wire["type"].to_s
        type = CANONICAL[raw_type.downcase]
        info = wire["valueInfo"] || {}
        value = wire["value"]
        case type
        when nil then TypedValue.new(raw_type, value, info) # a type this client does not know: handed over untouched
        when "Null" then TypedValue.new(type, nil, info)
        when "Short", "Integer", "Long" then TypedValue.new(type, integer_value(name, type, value), info)
        when "Double" then TypedValue.new(type, double_value(name, value), info)
        when "Date" then TypedValue.new(type, value.nil? ? nil : parse_date(name, value), info)
        when "Json" then TypedValue.new(type, parse_json(name, value), info)
        when "Object"
          json = info["serializationDataFormat"].to_s.include?("json")
          TypedValue.new(type, json ? parse_json(name, value) : value, info)
        when "Bytes" then TypedValue.new(type, value.is_a?(String) ? value.unpack1("m") : value, info)
        when "File" then TypedValue.new(type, file_value(name, value, info), info)
        else TypedValue.new(type, value, info)
        end
      end

      def integer_value(name, type, value)
        return value if value.nil? || value.is_a?(Integer)
        return Integer(value, 10) if value.is_a?(String)

        raise VariableError, "Variable '#{name}': a #{type} value must be a number, got #{value.class}"
      rescue ArgumentError
        raise VariableError, "Variable '#{name}': cannot read '#{value}' as #{type}"
      end

      def double_value(name, value)
        return value.to_f if value.is_a?(Numeric)
        return value if value.nil?

        Float(value)
      rescue ArgumentError, TypeError
        raise VariableError, "Variable '#{name}': cannot read #{value.inspect} as Double"
      end

      def parse_date(name, text)
        m = DATE_RE.match(text.is_a?(String) ? text : nil)
        raise VariableError, "Variable '#{name}': cannot parse date #{text.inspect}" unless m

        seconds = Rational(m[6].to_i) + (m[7] ? Rational("0.#{m[7]}") : 0)
        offset = m[8] == "Z" ? "UTC" : m[8].sub(/\A([+-]\d\d)(\d\d)\z/, '\1:\2')
        Time.new(m[1].to_i, m[2].to_i, m[3].to_i, m[4].to_i, m[5].to_i, seconds, offset)
      rescue ArgumentError => e
        raise VariableError, "Variable '#{name}': cannot parse date #{text.inspect} (#{e.message})"
      end

      def parse_json(name, value)
        return value unless value.is_a?(String)

        JSON.parse(value)
      rescue JSON::ParserError => e
        raise VariableError, "Variable '#{name}': the value is not valid JSON (#{e.message})"
      end

      def file_value(name, value, info)
        filename = info["filename"] || name
        return OperatonFile.from_content(value.unpack1("m"), filename: filename, mime_type: info["mimetype"], encoding: info["encoding"]) if value.is_a?(String)

        loader = @file_loader
        OperatonFile.remote(filename, mime_type: info["mimetype"], encoding: info["encoding"]) do
          raise ClientError, "Variable '#{name}': no way to load the file content" unless loader

          loader.call(name)
        end
      end
    end
  end
end
