# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/google-workspace/v0.1.0...connectors/google-workspace/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **connectors:** configurable string limit, default 2000 for Oracle (#195) ([4cdc18a](https://github.com/kthoms/operaton-extensions/commit/4cdc18afe190436ecc56486b18deb4b8be9ef844))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))
- **backport:** agent that brings upstream changes into ported extensions (#204) ([3c92ce5](https://github.com/kthoms/operaton-extensions/commit/3c92ce5e69a8cb31a08a706e98954f9de0f888fa))

### Bug Fixes

- **connectors:** bound a whole call across retries with max-call-duration (CFG-10) (#309) ([f1edb47](https://github.com/kthoms/operaton-extensions/commit/f1edb47887111e303d2914d45f0126d1e5e9e812))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **connectors:** refuse a write before the call when its result may not be storable (#232) ([7b0b86f](https://github.com/kthoms/operaton-extensions/commit/7b0b86f76e56dcbd93da03259cb29f6e6b9f08e3))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- **connectors:** configurable string limit, default 2000 for Oracle (#195) ([4cdc18a](https://github.com/kthoms/operaton-extensions/commit/4cdc18afe190436ecc56486b18deb4b8be9ef844))
- **connector-google-workspace,connector-msgraph:** store results over 4000 characters (#191) ([7145a2b](https://github.com/kthoms/operaton-extensions/commit/7145a2bdc1f11d683404fa7f6dd44f124cb26a06))
- **connectors:** refuse dot segments in URL paths built from process input (#166) ([9875639](https://github.com/kthoms/operaton-extensions/commit/9875639b383079a313b5c076be289b9d5ea277fe))
- bound the whole HTTP exchange, response body included, by the request timeout (#171) ([97d4b35](https://github.com/kthoms/operaton-extensions/commit/97d4b357fda2b9b6c92bf0e86205039c5893d320))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/google-workspace/v0.1.0/connectors/google-workspace) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **connector:** google-workspace (#103) ([15f0e54](https://github.com/kthoms/operaton-extensions/commit/15f0e54238d2be49d232256d6bffb8e8b5073d43))
