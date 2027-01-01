# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.1](https://github.com/kthoms/operaton-extensions/compare/connectors/sftp/v0.2.0...connectors/sftp/v0.2.1) (2027-01-01)

### Features

- **release:** released-version metadata on release/connectors/s3/0.1.x (s3 records 0.1.0) (#143) ([a5020ba](https://github.com/kthoms/operaton-extensions/commit/a5020bacde2d33d4a2af336a97d465def34e5dfb))

### Bug Fixes

- **release:** link to HEAD instead of the deleted develop branch on release (#365) ([54d6623](https://github.com/kthoms/operaton-extensions/commit/54d662383ef7b272716d8634b128a44e197eca3b))
- **release:** manifests on the current schema (requires dropped, connector technologies) (#331) ([e5c6409](https://github.com/kthoms/operaton-extensions/commit/e5c64094ce3afc451f65600bb948e94f3d00af95))

### Dependencies

- **deps:** Bump com.fasterxml.jackson:jackson-bom in /connectors (#351) ([a55a367](https://github.com/kthoms/operaton-extensions/commit/a55a367b71b2a134e477ae9538395ca3ba925fec))

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/sftp/v0.1.0...connectors/sftp/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **connector-sftp:** correlate executions only, lock-free registry ([50632d7](https://github.com/kthoms/operaton-extensions/commit/50632d7d298f15fe9c2493aa6d53e15c9088eb65))
- **connector-sftp:** never read the engine user's ~/.ssh/config (#190) ([a342975](https://github.com/kthoms/operaton-extensions/commit/a342975a2c57bf7a1bd8d71a67c31d0840faa2ba))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **connectors:** poller starvation and claims, unknown inputs, refused input names (#311) ([f89f7b2](https://github.com/kthoms/operaton-extensions/commit/f89f7b2e7e8ca1af40d93325b0aad92e3763df25))
- **connector-sftp:** review fixes for the string-variable-limit change ([2d6897f](https://github.com/kthoms/operaton-extensions/commit/2d6897f92b702caa8553bd60e2dad95d7cc556d4))
- **connector-sftp:** bound String variables with the string-variable-limit setting ([454e49c](https://github.com/kthoms/operaton-extensions/commit/454e49c5331916b1fb3ac6d73ab3dad8096b2f90))
- **connector-sftp:** correlate executions only, lock-free registry ([50632d7](https://github.com/kthoms/operaton-extensions/commit/50632d7d298f15fe9c2493aa6d53e15c9088eb65))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- **connector-sftp:** never read the engine user's ~/.ssh/config (#190) ([a342975](https://github.com/kthoms/operaton-extensions/commit/a342975a2c57bf7a1bd8d71a67c31d0840faa2ba))
- **connectors:** never read engine-host files named by process input (#175) ([1a1646a](https://github.com/kthoms/operaton-extensions/commit/1a1646a47473e0e5db432258e4be72eb95861b0d))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/sftp/v0.1.0/connectors/sftp) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **connector-sftp:** SFTP connectors, delegates and inbound poller ([30a63ef](https://github.com/kthoms/operaton-extensions/commit/30a63ef10728e5d39c7946a2905fce1b0639714f))

### Bug Fixes

- sibling defects in merged extensions found by the new-extension reviews (#123) ([5fc0d38](https://github.com/kthoms/operaton-extensions/commit/5fc0d38b39e34e4b88419dadd64262f107f3ffeb))

### Documentation

- BPMN PNGs in the example READMEs (#97) ([f6dc7ef](https://github.com/kthoms/operaton-extensions/commit/f6dc7ef938e58d84e1658d72f7e7da94e33c2bbf))

### Dependencies

- **deps:** bump com.fasterxml.jackson:jackson-bom in /connectors ([aa702e4](https://github.com/kthoms/operaton-extensions/commit/aa702e446992c44e1fd19fde5d3ae7560a9558f9))

### Build

- move groupIds and Java packages to io.github.kthoms.operaton for Maven Central (#84) ([faccd5f](https://github.com/kthoms/operaton-extensions/commit/faccd5feebe71c81801aa53984752e68c2205105))

### Other Changes

- integrate the second wave of extensions, new Maven coordinates ([b2812aa](https://github.com/kthoms/operaton-extensions/commit/b2812aa4959d8c843206af0b9a2772916376ba9a))
