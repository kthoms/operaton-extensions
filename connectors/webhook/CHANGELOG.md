# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.1.1](https://github.com/kthoms/operaton-extensions/compare/connectors/webhook/v0.1.0...connectors/webhook/v0.1.1) (2027-01-01)

### Features

- **release:** released-version metadata on release/connectors/s3/0.1.x (s3 records 0.1.0) (#143) ([a5020ba](https://github.com/kthoms/operaton-extensions/commit/a5020bacde2d33d4a2af336a97d465def34e5dfb))

### Bug Fixes

- **release:** link to HEAD instead of the deleted develop branch on release (#365) ([54d6623](https://github.com/kthoms/operaton-extensions/commit/54d662383ef7b272716d8634b128a44e197eca3b))
- **release:** manifests on the current schema (requires dropped, connector technologies) (#331) ([e5c6409](https://github.com/kthoms/operaton-extensions/commit/e5c64094ce3afc451f65600bb948e94f3d00af95))

### Dependencies

- **deps:** Bump com.fasterxml.jackson:jackson-bom in /connectors (#351) ([a55a367](https://github.com/kthoms/operaton-extensions/commit/a55a367b71b2a134e477ae9538395ca3ba925fec))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/webhook/v0.1.0/connectors/webhook) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **connector-webhook:** inbound HTTP webhooks that start processes and correlate messages ([353011b](https://github.com/kthoms/operaton-extensions/commit/353011b632c545ed692291f80c6c616edcc5b597))

### Bug Fixes

- sibling defects in merged extensions found by the new-extension reviews (#123) ([5fc0d38](https://github.com/kthoms/operaton-extensions/commit/5fc0d38b39e34e4b88419dadd64262f107f3ffeb))
- **connectors:** keep payload fragments out of JSON parse errors (#96) ([bfe4df8](https://github.com/kthoms/operaton-extensions/commit/bfe4df8735c82813c87eb759cf03ae4a32c4d4a7))

### Documentation

- BPMN PNGs in the example READMEs (#97) ([f6dc7ef](https://github.com/kthoms/operaton-extensions/commit/f6dc7ef938e58d84e1658d72f7e7da94e33c2bbf))

### Dependencies

- **deps:** bump com.fasterxml.jackson.core:jackson-databind (#76) ([a4e9210](https://github.com/kthoms/operaton-extensions/commit/a4e9210b7d946ed9f698d23fcd97f51002911b87))

### Build

- import jackson-bom wherever a module pins jackson-databind (#85) ([ef88f99](https://github.com/kthoms/operaton-extensions/commit/ef88f997100eee73b98c7526d20e9c2be5198c8c))
- move groupIds and Java packages to io.github.kthoms.operaton for Maven Central (#84) ([faccd5f](https://github.com/kthoms/operaton-extensions/commit/faccd5feebe71c81801aa53984752e68c2205105))

### Other Changes

- integrate the second wave of extensions, new Maven coordinates ([b2812aa](https://github.com/kthoms/operaton-extensions/commit/b2812aa4959d8c843206af0b9a2772916376ba9a))
