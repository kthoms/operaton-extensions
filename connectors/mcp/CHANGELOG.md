# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/mcp/v0.1.0...connectors/mcp/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-mcp:** bound String variables with the string-variable-limit setting ([6f0ba47](https://github.com/kthoms/operaton-extensions/commit/6f0ba471ff5ec6e9d640d0f61af80f346658778b))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-mcp:** review fixes for the string-variable-limit change ([aef17fb](https://github.com/kthoms/operaton-extensions/commit/aef17fb48bd152ea7dc11395f5dccee53838ddf8))
- **connector-mcp:** bound String variables with the string-variable-limit setting ([6f0ba47](https://github.com/kthoms/operaton-extensions/commit/6f0ba471ff5ec6e9d640d0f61af80f346658778b))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))

### Build

- **deps-dev:** bump org.apache.tomcat.embed:tomcat-embed-core in /connectors (#203) ([487ddbd](https://github.com/kthoms/operaton-extensions/commit/487ddbd37a95e4b5898cdeefb04ecd8436aa8668))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/mcp/v0.1.0/connectors/mcp) (2026-12-06)

### Features

- **connector-mcp:** Model Context Protocol connector (#178) ([6210904](https://github.com/kthoms/operaton-extensions/commit/621090499ec314121a2b6e9474085bee247d059e))
