# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/gcp-pubsub/v0.1.0...connectors/gcp-pubsub/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-gcp-pubsub:** a stalled publish no longer blocks an ordering key, correlate executions only, no lock during consumer start/stop ([04dd74b](https://github.com/kthoms/operaton-extensions/commit/04dd74b20d8a0c757c5307d4263b1be74236091f))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-gcp-pubsub:** unstorable inbound text is poison at once, startup WARN, upgrade notes ([8410064](https://github.com/kthoms/operaton-extensions/commit/84100646dba88ac2ae04c63d6dc238bbed4dfc76))
- **connector-gcp-pubsub:** bound String variables with the string-variable-limit setting ([f32729b](https://github.com/kthoms/operaton-extensions/commit/f32729beef47b3e66b257d60f0cd527b5713cf9e))
- **connector-gcp-pubsub:** reap the channel of a discarded publisher, accurate failure messages, ordering-key stall tests ([059fde7](https://github.com/kthoms/operaton-extensions/commit/059fde745653d6b1ec05ca870304f91a73fadaae))
- **connector-gcp-pubsub:** a stalled publish no longer blocks an ordering key, correlate executions only, no lock during consumer start/stop ([04dd74b](https://github.com/kthoms/operaton-extensions/commit/04dd74b20d8a0c757c5307d4263b1be74236091f))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- **connector-gcp-pubsub:** shut each publisher down once and log shutdown failures (#155) ([954a50d](https://github.com/kthoms/operaton-extensions/commit/954a50d58b5f898b21da5bc007270bd8a37f9f9b))

### Tests

- **connector-gcp-pubsub:** the id conversion test no longer depends on the emulator's message counter ([b04b731](https://github.com/kthoms/operaton-extensions/commit/b04b731abd1f2ec1d82c7cb7759ee6949fbf29ec))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/gcp-pubsub/v0.1.0/connectors/gcp-pubsub) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **connector:** gcp-pubsub (#124) ([289ead0](https://github.com/kthoms/operaton-extensions/commit/289ead073fa86ee5c839e4cb18edf2c1098cf255))
