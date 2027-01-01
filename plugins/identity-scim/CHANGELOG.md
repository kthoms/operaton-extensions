# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.1](https://github.com/kthoms/operaton-extensions/compare/plugins/identity-scim/v0.2.0...plugins/identity-scim/v0.2.1) (2027-01-01)

### Features

- **release:** released-version metadata on release/connectors/s3/0.1.x (s3 records 0.1.0) (#143) ([a5020ba](https://github.com/kthoms/operaton-extensions/commit/a5020bacde2d33d4a2af336a97d465def34e5dfb))

### Bug Fixes

- **release:** link to HEAD instead of the deleted develop branch on release (#365) ([54d6623](https://github.com/kthoms/operaton-extensions/commit/54d662383ef7b272716d8634b128a44e197eca3b))
- **release:** manifests on the current schema (requires dropped, connector technologies) (#331) ([e5c6409](https://github.com/kthoms/operaton-extensions/commit/e5c64094ce3afc451f65600bb948e94f3d00af95))

### Dependencies

- **deps:** Bump com.fasterxml.jackson:jackson-bom in /connectors (#351) ([a55a367](https://github.com/kthoms/operaton-extensions/commit/a55a367b71b2a134e477ae9538395ca3ba925fec))

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/plugins/identity-scim/v0.1.0...plugins/identity-scim/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))
- **backport:** agent that brings upstream changes into ported extensions (#204) ([3c92ce5](https://github.com/kthoms/operaton-extensions/commit/3c92ce5e69a8cb31a08a706e98954f9de0f888fa))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **extensions:** bound the size of answers read from external systems (#287) ([9b42eaf](https://github.com/kthoms/operaton-extensions/commit/9b42eaf849e4fcbbc3ba271b16e8fb826767b20d))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- **connectors:** refuse dot segments in URL paths built from process input (#166) ([9875639](https://github.com/kthoms/operaton-extensions/commit/9875639b383079a313b5c076be289b9d5ea277fe))
- bound the whole HTTP exchange, response body included, by the request timeout (#171) ([97d4b35](https://github.com/kthoms/operaton-extensions/commit/97d4b357fda2b9b6c92bf0e86205039c5893d320))

### Tests

- **plugin-identity-scim:** read a real resource id in the body-timeout test (#180) ([9c33e3c](https://github.com/kthoms/operaton-extensions/commit/9c33e3c9dd82deedf0c67f3bded68d0119812c40))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/plugins/identity-scim/v0.1.0/plugins/identity-scim) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **plugin-identity-scim:** read-only identity provider backed by a SCIM 2.0 server ([04fd49d](https://github.com/kthoms/operaton-extensions/commit/04fd49df24cc2479af8a085d41c3922fc6483806))

### Bug Fixes

- sibling defects in merged extensions found by the new-extension reviews (#123) ([5fc0d38](https://github.com/kthoms/operaton-extensions/commit/5fc0d38b39e34e4b88419dadd64262f107f3ffeb))

### Documentation

- BPMN PNGs in the example READMEs (#97) ([f6dc7ef](https://github.com/kthoms/operaton-extensions/commit/f6dc7ef938e58d84e1658d72f7e7da94e33c2bbf))

### Dependencies

- **deps:** bump com.fasterxml.jackson.core:jackson-databind (#76) ([a4e9210](https://github.com/kthoms/operaton-extensions/commit/a4e9210b7d946ed9f698d23fcd97f51002911b87))

### Build

- import jackson-bom wherever a module pins jackson-databind (#85) ([ef88f99](https://github.com/kthoms/operaton-extensions/commit/ef88f997100eee73b98c7526d20e9c2be5198c8c))
- move groupIds and Java packages to io.github.kthoms.operaton for Maven Central (#84) ([faccd5f](https://github.com/kthoms/operaton-extensions/commit/faccd5feebe71c81801aa53984752e68c2205105))

### Other Changes

- integrate the second wave of extensions, new Maven coordinates ([b2812aa](https://github.com/kthoms/operaton-extensions/commit/b2812aa4959d8c843206af0b9a2772916376ba9a))
