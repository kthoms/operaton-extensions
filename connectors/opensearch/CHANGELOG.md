# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/opensearch/v0.1.0...connectors/opensearch/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **extensions:** bound the size of answers read from external systems (#287) ([9b42eaf](https://github.com/kthoms/operaton-extensions/commit/9b42eaf849e4fcbbc3ba271b16e8fb826767b20d))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/opensearch/v0.1.0/connectors/opensearch) (2026-12-06)

### Features

- **connector-opensearch:** OpenSearch connector (#167) ([15ae92e](https://github.com/kthoms/operaton-extensions/commit/15ae92e74ddfaa44d36c9403aade3ea7b8fffafa))
