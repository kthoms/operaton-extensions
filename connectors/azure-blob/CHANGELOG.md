# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/azure-blob/v0.1.0...connectors/azure-blob/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **connectors:** poller starvation and claims, unknown inputs, refused input names (#311) ([f89f7b2](https://github.com/kthoms/operaton-extensions/commit/f89f7b2e7e8ca1af40d93325b0aad92e3763df25))
- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-azure-blob:** review fixes for the string-variable-limit change ([f673dca](https://github.com/kthoms/operaton-extensions/commit/f673dca6556d2661d645c16b11fe98d09e1f604f))
- **connector-azure-blob:** bound String variables with the string-variable-limit setting ([cea6e41](https://github.com/kthoms/operaton-extensions/commit/cea6e41e88c1dc95125ac733a35bee59b4af72c6))
- **connector-azure-blob:** use the engine's Jackson so Operaton 2.0 and 2.1 pass (#224) ([62e84d3](https://github.com/kthoms/operaton-extensions/commit/62e84d39cf7be138194f451b10d1acc1cb7d0b75))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))

### Dependencies

- **deps:** bump com.fasterxml.jackson:jackson-bom in /connectors (#182) ([a63f0f8](https://github.com/kthoms/operaton-extensions/commit/a63f0f8ea2441f019100a6ff75b6aaa08accb85f))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/azure-blob/v0.1.0/connectors/azure-blob) (2026-12-06)

### Features

- **connector-azure-blob:** Azure Blob Storage connector (#176) ([bb611a6](https://github.com/kthoms/operaton-extensions/commit/bb611a6a7485065bf4ff2961ef51a50810c6f4e7))
