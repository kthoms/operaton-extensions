# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/plugins/history-kafka/v0.1.0/plugins/history-kafka) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **plugin-history-kafka:** publish history events to Kafka after commit ([716e70b](https://github.com/kthoms/operaton-extensions/commit/716e70b0ee83a550108094e8c24719f393dff7c9))

### Bug Fixes

- sibling defects in merged extensions found by the new-extension reviews (#123) ([5fc0d38](https://github.com/kthoms/operaton-extensions/commit/5fc0d38b39e34e4b88419dadd64262f107f3ffeb))

### Documentation

- BPMN PNGs in the example READMEs (#97) ([f6dc7ef](https://github.com/kthoms/operaton-extensions/commit/f6dc7ef938e58d84e1658d72f7e7da94e33c2bbf))

### Dependencies

- **deps:** bump com.fasterxml.jackson.core:jackson-databind (#76) ([a4e9210](https://github.com/kthoms/operaton-extensions/commit/a4e9210b7d946ed9f698d23fcd97f51002911b87))
- **deps:** bump org.apache.kafka:kafka-clients in /connectors (#74) ([9b6b29a](https://github.com/kthoms/operaton-extensions/commit/9b6b29a0c4d45d5d76ee3ae3ae92c48b9630a9a2))

### Build

- import jackson-bom wherever a module pins jackson-databind (#85) ([ef88f99](https://github.com/kthoms/operaton-extensions/commit/ef88f997100eee73b98c7526d20e9c2be5198c8c))
- move groupIds and Java packages to io.github.kthoms.operaton for Maven Central (#84) ([faccd5f](https://github.com/kthoms/operaton-extensions/commit/faccd5feebe71c81801aa53984752e68c2205105))
- Maven coordinates grouped per extension ([b8ef225](https://github.com/kthoms/operaton-extensions/commit/b8ef22574e4ec8f17ece74b2cdc4009fdf5d91dd))
