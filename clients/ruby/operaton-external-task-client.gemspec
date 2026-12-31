# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require_relative "lib/operaton/external_task_client/version"

Gem::Specification.new do |spec|
  spec.name = "operaton-external-task-client"
  spec.version = Operaton::ExternalTaskClient::VERSION
  spec.authors = ["Karsten Thoms"]
  spec.summary = "External task client for Operaton in Ruby"
  spec.description = "External task client for Operaton in Ruby with long polling, typed variables, " \
                     "retries, BPMN errors, lock extension, back-off and graceful shutdown. " \
                     "Standard library only."
  spec.homepage = "https://github.com/kthoms/operaton-extensions/blob/HEAD/clients/ruby/README.md"
  spec.license = "Apache-2.0"
  spec.required_ruby_version = ">= 3.2"

  spec.metadata["homepage_uri"] = spec.homepage
  spec.metadata["source_code_uri"] = "https://github.com/kthoms/operaton-extensions/tree/HEAD/clients/ruby"
  spec.metadata["bug_tracker_uri"] = "https://github.com/kthoms/operaton-extensions/issues"
  # Kept with trusted publishing: rubygems.org checks the MFA requirement only for pushes made with a
  # user's API key (app/models/pusher.rb, verify_mfa_requirement: `!api_key.user? || owner.mfa_enabled? || ...`);
  # a push with the short-lived key of a trusted publisher (OIDC) is not a user key and passes.
  spec.metadata["rubygems_mfa_required"] = "true"

  # A glob, not `git ls-files`: the release packs from an extracted source archive, not a checkout.
  spec.files = Dir["lib/**/*.rb"] + %w[LICENSE README.md]
  spec.require_paths = ["lib"]
end
