# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.1](https://github.com/kthoms/operaton-extensions/compare/connectors/cloudevents/v0.2.0...connectors/cloudevents/v0.2.1) (2027-01-01)

### Features

- **release:** released-version metadata on release/connectors/s3/0.1.x (s3 records 0.1.0) (#143) ([a5020ba](https://github.com/kthoms/operaton-extensions/commit/a5020bacde2d33d4a2af336a97d465def34e5dfb))

### Bug Fixes

- **release:** link to HEAD instead of the deleted develop branch on release (#365) ([54d6623](https://github.com/kthoms/operaton-extensions/commit/54d662383ef7b272716d8634b128a44e197eca3b))
- **release:** manifests on the current schema (requires dropped, connector technologies) (#331) ([e5c6409](https://github.com/kthoms/operaton-extensions/commit/e5c64094ce3afc451f65600bb948e94f3d00af95))

### Dependencies

- **deps:** Bump com.fasterxml.jackson:jackson-bom in /connectors (#351) ([a55a367](https://github.com/kthoms/operaton-extensions/commit/a55a367b71b2a134e477ae9538395ca3ba925fec))

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/cloudevents/v0.1.0...connectors/cloudevents/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-cloudevents:** bound request time on the callback server, one COMMITTED listener per transaction ([55a6a85](https://github.com/kthoms/operaton-extensions/commit/55a6a8543c6efb0aef73694a0bd2f8c3a3a15ff1))
- **connectors:** configurable string limit, default 2000 for Oracle (#195) ([4cdc18a](https://github.com/kthoms/operaton-extensions/commit/4cdc18afe190436ecc56486b18deb4b8be9ef844))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-cloudevents:** tests for the closing sites, a fatal Error is recorded first and no resource-close Error hides it ([8503fc7](https://github.com/kthoms/operaton-extensions/commit/8503fc732ccb6c89755c1ceb65f3305191564443))
- **connector-cloudevents:** an Error from the failure handler cannot skip abandoned messages or the closing ([65a1829](https://github.com/kthoms/operaton-extensions/commit/65a18290b44293bc45acdb05486a01ebcb907884))
- **connector-cloudevents:** the after-commit buffer reports every undelivered event even when the handler throws an Error ([8cd81ed](https://github.com/kthoms/operaton-extensions/commit/8cd81ed12a165aeaac27cf1480a389207544bfc6))
- **connector-cloudevents:** bound request time on the callback server, one COMMITTED listener per transaction ([55a6a85](https://github.com/kthoms/operaton-extensions/commit/55a6a8543c6efb0aef73694a0bd2f8c3a3a15ff1))
- **connector-cloudevents:** close() returns only after the interrupted sends reported their outcome ([5f572ee](https://github.com/kthoms/operaton-extensions/commit/5f572eee352641156a744e972936c91755bf34e6))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- **connectors:** configurable string limit, default 2000 for Oracle (#195) ([4cdc18a](https://github.com/kthoms/operaton-extensions/commit/4cdc18afe190436ecc56486b18deb4b8be9ef844))
- bound the whole HTTP exchange, response body included, by the request timeout (#171) ([97d4b35](https://github.com/kthoms/operaton-extensions/commit/97d4b357fda2b9b6c92bf0e86205039c5893d320))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/cloudevents/v0.1.0/connectors/cloudevents) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **connector:** cloudevents (#102) ([edbfce7](https://github.com/kthoms/operaton-extensions/commit/edbfce72fac4da0558c07d299f38b408236b488b))

### Dependencies

- **deps:** bump com.fasterxml.jackson:jackson-bom in /connectors (#135) ([1e387d2](https://github.com/kthoms/operaton-extensions/commit/1e387d277f64c5a904a14cc2e5b7ba0c700533c6))
