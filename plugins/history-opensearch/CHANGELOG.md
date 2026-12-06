# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/plugins/history-opensearch/v0.1.0/plugins/history-opensearch) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **plugin-history-opensearch:** index Operaton history into OpenSearch as current-state documents ([3736f0e](https://github.com/kthoms/operaton-extensions/commit/3736f0ec0eaf981febcd2c87a0927b4ad40748f7))

### Bug Fixes

- sibling defects in merged extensions found by the new-extension reviews (#123) ([5fc0d38](https://github.com/kthoms/operaton-extensions/commit/5fc0d38b39e34e4b88419dadd64262f107f3ffeb))
- **plugin-history-opensearch:** wait for the documents of every index in the example IT ([4d14d58](https://github.com/kthoms/operaton-extensions/commit/4d14d58b7315c1d2023d1d3ef36b67571df75882))
- **plugin-history-opensearch:** retry the transient 503 of a fresh index in the example IT ([5cddcba](https://github.com/kthoms/operaton-extensions/commit/5cddcbaa5ae8f3e8fc780c45eaa5c04513fd3449))

### Documentation

- BPMN PNGs in the example READMEs (#97) ([f6dc7ef](https://github.com/kthoms/operaton-extensions/commit/f6dc7ef938e58d84e1658d72f7e7da94e33c2bbf))

### Dependencies

- **deps:** bump com.fasterxml.jackson.core:jackson-databind (#76) ([a4e9210](https://github.com/kthoms/operaton-extensions/commit/a4e9210b7d946ed9f698d23fcd97f51002911b87))

### Build

- import jackson-bom wherever a module pins jackson-databind (#85) ([ef88f99](https://github.com/kthoms/operaton-extensions/commit/ef88f997100eee73b98c7526d20e9c2be5198c8c))
- move groupIds and Java packages to io.github.kthoms.operaton for Maven Central (#84) ([faccd5f](https://github.com/kthoms/operaton-extensions/commit/faccd5feebe71c81801aa53984752e68c2205105))

### Other Changes

- integrate the second wave of extensions, new Maven coordinates ([b2812aa](https://github.com/kthoms/operaton-extensions/commit/b2812aa4959d8c843206af0b9a2772916376ba9a))
