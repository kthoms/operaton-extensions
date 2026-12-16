# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/telegram/v0.1.0...connectors/telegram/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))

### Bug Fixes

- **connectors:** poller starvation and claims, unknown inputs, refused input names (#311) ([f89f7b2](https://github.com/kthoms/operaton-extensions/commit/f89f7b2e7e8ca1af40d93325b0aad92e3763df25))
- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connectors:** bound a whole call across retries with max-call-duration (CFG-10) (#309) ([f1edb47](https://github.com/kthoms/operaton-extensions/commit/f1edb47887111e303d2914d45f0126d1e5e9e812))
- **connector-telegram:** a stop during start cannot leave an orphan poller ([4877867](https://github.com/kthoms/operaton-extensions/commit/4877867b1ccba450f747a2495075e8c56c137c52))
- **connector-telegram:** lifecycleLock and no monitor during start/stop ([7f1e886](https://github.com/kthoms/operaton-extensions/commit/7f1e8865a6a10eea1d509f681c6335ac63b6a82b))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/telegram/v0.1.0/connectors/telegram) (2026-12-11)

### Features

- **connector:** telegram (#236) ([22b3696](https://github.com/kthoms/operaton-extensions/commit/22b369602aa296c2d1cfbb1b98d681440c8acaef))
