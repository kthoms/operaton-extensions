# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/vector-store/v0.1.0...connectors/vector-store/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connectors:** configurable string limit, default 2000 for Oracle (#195) ([4cdc18a](https://github.com/kthoms/operaton-extensions/commit/4cdc18afe190436ecc56486b18deb4b8be9ef844))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **examples:** add the REST starter where the walkthrough calls /engine-rest (#237) ([3ef0537](https://github.com/kthoms/operaton-extensions/commit/3ef053782394cb08e8bf3db3a6576874a3f52c49))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- **connectors:** configurable string limit, default 2000 for Oracle (#195) ([4cdc18a](https://github.com/kthoms/operaton-extensions/commit/4cdc18afe190436ecc56486b18deb4b8be9ef844))
- bound the whole HTTP exchange, response body included, by the request timeout (#171) ([97d4b35](https://github.com/kthoms/operaton-extensions/commit/97d4b357fda2b9b6c92bf0e86205039c5893d320))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/vector-store/v0.1.0/connectors/vector-store) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **connector:** vector-store (#122) ([bfcb61a](https://github.com/kthoms/operaton-extensions/commit/bfcb61a061bd545bba42ad431fa1d7c17d1a4a5b))
