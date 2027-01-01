# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.1.1](https://github.com/kthoms/operaton-extensions/compare/connectors/azure-eventhubs/v0.1.0...connectors/azure-eventhubs/v0.1.1) (2027-01-01)

### Build

- **deps-dev:** Bump org.codehaus.mojo:exec-maven-plugin in /clients/java-rest (#460) ([7b1329f](https://github.com/kthoms/operaton-extensions/commit/7b1329fa180545bad54e6bd4bee475f2f9101f41))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/azure-eventhubs/v0.1.0/connectors/azure-eventhubs) (2026-12-24)

### Features

- **connector-azure-eventhubs:** Azure Event Hubs send and consume with checkpoints (#395) ([cc690a2](https://github.com/kthoms/operaton-extensions/commit/cc690a2a56e129fbd1029f123c3913c686153eb8))

### Bug Fixes

- **connector-azure-eventhubs:** a partition closed by an error is read again within one balancing cycle, not after minutes (#401) ([1b1c11b](https://github.com/kthoms/operaton-extensions/commit/1b1c11b618e7011ba419203976928c0745caea42))

### Tests

- **connector-azure-eventhubs:** RebalanceTest claims exactly-once only where the connector promises it (#403) ([9e633dc](https://github.com/kthoms/operaton-extensions/commit/9e633dc4dcf4fb0d02836d767fa80166266b6352))

### Other Changes

- license headers in every comment-capable file; [skip-build] for header-only changes (#393) ([6da79ad](https://github.com/kthoms/operaton-extensions/commit/6da79adb94b40779c8323c581c2f9a366b12fdfc))
