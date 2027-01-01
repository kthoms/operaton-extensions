# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.1](https://github.com/kthoms/operaton-extensions/compare/plugins/history-archive-s3/v0.2.0...plugins/history-archive-s3/v0.2.1) (2027-01-01)

### Features

- **release:** released-version metadata on release/connectors/s3/0.1.x (s3 records 0.1.0) (#143) ([a5020ba](https://github.com/kthoms/operaton-extensions/commit/a5020bacde2d33d4a2af336a97d465def34e5dfb))

### Bug Fixes

- **release:** link to HEAD instead of the deleted develop branch on release (#365) ([54d6623](https://github.com/kthoms/operaton-extensions/commit/54d662383ef7b272716d8634b128a44e197eca3b))
- **release:** manifests on the current schema (requires dropped, connector technologies) (#331) ([e5c6409](https://github.com/kthoms/operaton-extensions/commit/e5c64094ce3afc451f65600bb948e94f3d00af95))

### Dependencies

- **deps:** Bump software.amazon.awssdk:bom in /connectors (#352) ([80d934c](https://github.com/kthoms/operaton-extensions/commit/80d934c195409ec70cc8600b57dd446349addf4d))
- **deps:** Bump com.fasterxml.jackson:jackson-bom in /connectors (#351) ([a55a367](https://github.com/kthoms/operaton-extensions/commit/a55a367b71b2a134e477ae9538395ca3ba925fec))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#337) ([0b98b2c](https://github.com/kthoms/operaton-extensions/commit/0b98b2ccee4e4244f944038effcb30729a1422ac))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#297) ([2f9070c](https://github.com/kthoms/operaton-extensions/commit/2f9070cd02fd3314c0f3bb6504ae38be6e580b8b))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#276) ([a364a7a](https://github.com/kthoms/operaton-extensions/commit/a364a7a2794fe33ded2eaefb3ec9b757dc340112))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#198) ([f559aac](https://github.com/kthoms/operaton-extensions/commit/f559aac9086bbfc342eaba1e40ad14fd3847e447))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#158) ([66e16ea](https://github.com/kthoms/operaton-extensions/commit/66e16ea0b30b8924ea33ee6d9cff7ab1e96fbe4d))

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/plugins/history-archive-s3/v0.1.0...plugins/history-archive-s3/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connectors:** configurable string limit, default 2000 for Oracle (#195) ([4cdc18a](https://github.com/kthoms/operaton-extensions/commit/4cdc18afe190436ecc56486b18deb4b8be9ef844))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **extensions:** bound the size of answers read from external systems (#287) ([9b42eaf](https://github.com/kthoms/operaton-extensions/commit/9b42eaf849e4fcbbc3ba271b16e8fb826767b20d))
- **examples:** add the REST starter where the walkthrough calls /engine-rest (#237) ([3ef0537](https://github.com/kthoms/operaton-extensions/commit/3ef053782394cb08e8bf3db3a6576874a3f52c49))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- **connectors:** configurable string limit, default 2000 for Oracle (#195) ([4cdc18a](https://github.com/kthoms/operaton-extensions/commit/4cdc18afe190436ecc56486b18deb4b8be9ef844))

### Dependencies

- **deps:** Bump software.amazon.awssdk:bom in /connectors (#313) ([7bcba3b](https://github.com/kthoms/operaton-extensions/commit/7bcba3b01500429a6f5419c617a2abafd335a7c6))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#296) ([97d9ed1](https://github.com/kthoms/operaton-extensions/commit/97d9ed11e45c3bf6487b4ef28448051ec62a96ef))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#285) ([dce6297](https://github.com/kthoms/operaton-extensions/commit/dce6297f34dd6fb60e63386f4b31ef030bef05c0))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#221) ([85f05ef](https://github.com/kthoms/operaton-extensions/commit/85f05ef71e77ed4cb5452d4c5f44d399a7520cb6))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#211) ([275e8a9](https://github.com/kthoms/operaton-extensions/commit/275e8a9a1d93b8f144a4100f7ae2ad6197aa3ccd))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#199) ([49026a0](https://github.com/kthoms/operaton-extensions/commit/49026a0ae809569798d9399571754455f331c092))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#183) ([30e1e05](https://github.com/kthoms/operaton-extensions/commit/30e1e0533a2a047fd830e9ac5cdc33be25475613))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/plugins/history-archive-s3/v0.1.0/plugins/history-archive-s3) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **plugin:** history-archive-s3 (#106) ([775863a](https://github.com/kthoms/operaton-extensions/commit/775863a01a7d1c8061ef1a5d36288c62bc38ee9e))

### Dependencies

- **deps:** bump software.amazon.awssdk:bom in /connectors (#136) ([ce27fdb](https://github.com/kthoms/operaton-extensions/commit/ce27fdbcd9152a4f43551010aa6208d73aac3171))
