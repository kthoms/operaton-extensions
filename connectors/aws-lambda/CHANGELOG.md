# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.1](https://github.com/kthoms/operaton-extensions/compare/connectors/aws-lambda/v0.2.0...connectors/aws-lambda/v0.2.1) (2027-01-01)

### Bug Fixes

- **release:** link to HEAD instead of the deleted develop branch on release (#365) ([54d6623](https://github.com/kthoms/operaton-extensions/commit/54d662383ef7b272716d8634b128a44e197eca3b))
- **release:** manifests on the current schema (requires dropped, connector technologies) (#331) ([e5c6409](https://github.com/kthoms/operaton-extensions/commit/e5c64094ce3afc451f65600bb948e94f3d00af95))

### Dependencies

- **deps:** Bump software.amazon.awssdk:bom in /connectors (#352) ([80d934c](https://github.com/kthoms/operaton-extensions/commit/80d934c195409ec70cc8600b57dd446349addf4d))
- **deps:** Bump com.fasterxml.jackson:jackson-bom in /connectors (#351) ([a55a367](https://github.com/kthoms/operaton-extensions/commit/a55a367b71b2a134e477ae9538395ca3ba925fec))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#337) ([0b98b2c](https://github.com/kthoms/operaton-extensions/commit/0b98b2ccee4e4244f944038effcb30729a1422ac))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#297) ([2f9070c](https://github.com/kthoms/operaton-extensions/commit/2f9070cd02fd3314c0f3bb6504ae38be6e580b8b))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#276) ([a364a7a](https://github.com/kthoms/operaton-extensions/commit/a364a7a2794fe33ded2eaefb3ec9b757dc340112))

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/aws-lambda/v0.1.0...connectors/aws-lambda/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **connectors:** poller starvation and claims, unknown inputs, refused input names (#311) ([f89f7b2](https://github.com/kthoms/operaton-extensions/commit/f89f7b2e7e8ca1af40d93325b0aad92e3763df25))
- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))

### Dependencies

- **deps:** Bump software.amazon.awssdk:bom in /connectors (#313) ([7bcba3b](https://github.com/kthoms/operaton-extensions/commit/7bcba3b01500429a6f5419c617a2abafd335a7c6))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#296) ([97d9ed1](https://github.com/kthoms/operaton-extensions/commit/97d9ed11e45c3bf6487b4ef28448051ec62a96ef))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#285) ([dce6297](https://github.com/kthoms/operaton-extensions/commit/dce6297f34dd6fb60e63386f4b31ef030bef05c0))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#230) ([403dfaf](https://github.com/kthoms/operaton-extensions/commit/403dfaf66191683bb18c4da9e594932926191874))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/aws-lambda/v0.1.0/connectors/aws-lambda) (2026-12-10)

### Features

- **connector:** aws-lambda (#217) ([4de62db](https://github.com/kthoms/operaton-extensions/commit/4de62db2396c8af111065b93a94af9f2161a6558))

### Bug Fixes

- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
