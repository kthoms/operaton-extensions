# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/salesforce/v0.1.0/connectors/salesforce) (2026-12-29)

### Features

- **manifest:** declare connector technologies, drop requires (#320) ([fe7fa43](https://github.com/kthoms/operaton-extensions/commit/fe7fa436b3c196e90302191ae4ec83b5b34ee58a))
- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))
- **backport:** agent that brings upstream changes into ported extensions (#204) ([3c92ce5](https://github.com/kthoms/operaton-extensions/commit/3c92ce5e69a8cb31a08a706e98954f9de0f888fa))
- **connector-salesforce:** Salesforce connector (#192) ([024c3d4](https://github.com/kthoms/operaton-extensions/commit/024c3d4707c4418039266ec3e41f0db42b823dac))

### Bug Fixes

- **examples:** listen on loopback only and ship no inbound secrets (#391) ([0d752f7](https://github.com/kthoms/operaton-extensions/commit/0d752f7b80b9aa4d95fc66910144585dcf25e6d3))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **connectors:** refuse a write before the call when its result may not be storable (#232) ([7b0b86f](https://github.com/kthoms/operaton-extensions/commit/7b0b86f76e56dcbd93da03259cb29f6e6b9f08e3))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))

### Other Changes

- license headers in every comment-capable file; [skip-build] for header-only changes (#393) ([6da79ad](https://github.com/kthoms/operaton-extensions/commit/6da79adb94b40779c8323c581c2f9a366b12fdfc))
- remove the develop branch, main is now the sole integration/release-start branch (#343) ([e25f84b](https://github.com/kthoms/operaton-extensions/commit/e25f84b34b856589ebdecf94e2f40093238a5b70))
