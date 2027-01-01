# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.1](https://github.com/kthoms/operaton-extensions/compare/connectors/a2a/v0.2.0...connectors/a2a/v0.2.1) (2027-01-01)

### Features

- **release:** released-version metadata on release/connectors/s3/0.1.x (s3 records 0.1.0) (#143) ([a5020ba](https://github.com/kthoms/operaton-extensions/commit/a5020bacde2d33d4a2af336a97d465def34e5dfb))

### Bug Fixes

- **release:** link to HEAD instead of the deleted develop branch on release (#365) ([54d6623](https://github.com/kthoms/operaton-extensions/commit/54d662383ef7b272716d8634b128a44e197eca3b))
- **release:** manifests on the current schema (requires dropped, connector technologies) (#331) ([e5c6409](https://github.com/kthoms/operaton-extensions/commit/e5c64094ce3afc451f65600bb948e94f3d00af95))

### Dependencies

- **deps:** Bump com.fasterxml.jackson:jackson-bom in /connectors (#351) ([a55a367](https://github.com/kthoms/operaton-extensions/commit/a55a367b71b2a134e477ae9538395ca3ba925fec))

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/a2a/v0.1.0...connectors/a2a/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-a2a:** bound String variables with the string-variable-limit setting ([65903e5](https://github.com/kthoms/operaton-extensions/commit/65903e536b00bec372010e95d96f558616baa3b3))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-a2a:** review fixes for the string-variable-limit change ([5525ba7](https://github.com/kthoms/operaton-extensions/commit/5525ba75399d58a421d6bef932bb41f017d8091c))
- **connector-a2a:** bound String variables with the string-variable-limit setting ([65903e5](https://github.com/kthoms/operaton-extensions/commit/65903e536b00bec372010e95d96f558616baa3b3))
- **connector-a2a:** correlate executions only ([2651a62](https://github.com/kthoms/operaton-extensions/commit/2651a62a3e6a2e0b362b3131219783be2f934853))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- **connectors:** refuse dot segments in URL paths built from process input (#166) ([9875639](https://github.com/kthoms/operaton-extensions/commit/9875639b383079a313b5c076be289b9d5ea277fe))
- bound the whole HTTP exchange, response body included, by the request timeout (#171) ([97d4b35](https://github.com/kthoms/operaton-extensions/commit/97d4b357fda2b9b6c92bf0e86205039c5893d320))
- **connector-a2a:** derive the client identity from the token, not its list position (#177) ([37a9970](https://github.com/kthoms/operaton-extensions/commit/37a99701163b448a8d97f59a364d63e4a85cdb52))
- **connectors:** fall back to the shared registry outside a command on Operaton 2.2 (#163) ([c7f8e08](https://github.com/kthoms/operaton-extensions/commit/c7f8e08b8073dd9adb6fb1d1218d0759875bacd9))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/a2a/v0.1.0/connectors/a2a) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **connector:** a2a (#90) ([2bbafa0](https://github.com/kthoms/operaton-extensions/commit/2bbafa0684431d903ebe44dea62d40c6be406e21))

### Bug Fixes

- **connectors:** keep payload fragments out of JSON parse errors (#96) ([bfe4df8](https://github.com/kthoms/operaton-extensions/commit/bfe4df8735c82813c87eb759cf03ae4a32c4d4a7))

### Documentation

- BPMN PNGs in the example READMEs (#97) ([f6dc7ef](https://github.com/kthoms/operaton-extensions/commit/f6dc7ef938e58d84e1658d72f7e7da94e33c2bbf))

### Tests

- **connector-a2a:** build the follow-up messages anew instead of by a string replace (#156) ([a8d340a](https://github.com/kthoms/operaton-extensions/commit/a8d340adac313096cee0cd260487121696d41563))
