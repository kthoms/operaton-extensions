# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.1](https://github.com/kthoms/operaton-extensions/compare/connectors/s3/v0.2.0...connectors/s3/v0.2.1) (2027-01-01)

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
- **deps:** bump software.amazon.awssdk:bom from 2.59.10 to 2.59.11 in /connectors/s3 in the patches group (#133) ([3f475fe](https://github.com/kthoms/operaton-extensions/commit/3f475fe6852837918a8eb8a74f46c9ee5ad19c1a))

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/s3/v0.1.0...connectors/s3/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))
- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))

### Bug Fixes

- **connectors:** poller starvation and claims, unknown inputs, refused input names (#311) ([f89f7b2](https://github.com/kthoms/operaton-extensions/commit/f89f7b2e7e8ca1af40d93325b0aad92e3763df25))
- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-s3:** review fixes for the string-variable-limit change ([8516b6f](https://github.com/kthoms/operaton-extensions/commit/8516b6f5ac92bbb4711fd56b9064ad9f9d4f081e))
- **connector-s3:** bound String variables with the string-variable-limit setting ([5baaaba](https://github.com/kthoms/operaton-extensions/commit/5baaabae15158c07342b322cb5d5df985b35aede))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- **connectors:** never read engine-host files named by process input (#175) ([1a1646a](https://github.com/kthoms/operaton-extensions/commit/1a1646a47473e0e5db432258e4be72eb95861b0d))

### Dependencies

- **deps:** Bump software.amazon.awssdk:bom in /connectors (#313) ([7bcba3b](https://github.com/kthoms/operaton-extensions/commit/7bcba3b01500429a6f5419c617a2abafd335a7c6))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#296) ([97d9ed1](https://github.com/kthoms/operaton-extensions/commit/97d9ed11e45c3bf6487b4ef28448051ec62a96ef))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#285) ([dce6297](https://github.com/kthoms/operaton-extensions/commit/dce6297f34dd6fb60e63386f4b31ef030bef05c0))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#221) ([85f05ef](https://github.com/kthoms/operaton-extensions/commit/85f05ef71e77ed4cb5452d4c5f44d399a7520cb6))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#211) ([275e8a9](https://github.com/kthoms/operaton-extensions/commit/275e8a9a1d93b8f144a4100f7ae2ad6197aa3ccd))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#199) ([49026a0](https://github.com/kthoms/operaton-extensions/commit/49026a0ae809569798d9399571754455f331c092))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#183) ([30e1e05](https://github.com/kthoms/operaton-extensions/commit/30e1e0533a2a047fd830e9ac5cdc33be25475613))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#136) ([ce27fdb](https://github.com/kthoms/operaton-extensions/commit/ce27fdbcd9152a4f43551010aa6208d73aac3171))

### Build

- **release:** push next versions to develop with a deploy key; prepare connectors/s3 0.2.0-SNAPSHOT (#132) ([32c81ef](https://github.com/kthoms/operaton-extensions/commit/32c81ef6de1a85db5ba5f28820a6d82084fdbf86))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/s3/v0.1.0/connectors/s3) (2026-12-05)

### Features

- **connector-s3:** S3 connectors, delegates and Spring Boot starter ([baa1cad](https://github.com/kthoms/operaton-extensions/commit/baa1cad098fd908307cf9b5ee810f82ee043c2ff))

### Bug Fixes

- sibling defects in merged extensions found by the new-extension reviews (#123) ([5fc0d38](https://github.com/kthoms/operaton-extensions/commit/5fc0d38b39e34e4b88419dadd64262f107f3ffeb))
- **connector-s3:** make the missing-region test independent of the host ([f032a29](https://github.com/kthoms/operaton-extensions/commit/f032a29ba36a85c6e83a7ca5436bd17d77b0687c))

### Documentation

- BPMN PNGs in the example READMEs (#97) ([f6dc7ef](https://github.com/kthoms/operaton-extensions/commit/f6dc7ef938e58d84e1658d72f7e7da94e33c2bbf))

### Dependencies

- **deps:** bump software.amazon.awssdk:bom in /connectors (#79) ([d79e9b8](https://github.com/kthoms/operaton-extensions/commit/d79e9b890668ccef196f9cfc8c6ea8ef26ee856a))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#73) ([464fa2b](https://github.com/kthoms/operaton-extensions/commit/464fa2bb26a10ac08272cdaa9d19e62cb2b97ac0))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#72) ([6a0351c](https://github.com/kthoms/operaton-extensions/commit/6a0351c769fbfec818c9ed60f97d933e4ac295d7))
- **deps:** bump com.fasterxml.jackson:jackson-bom in /connectors ([aa702e4](https://github.com/kthoms/operaton-extensions/commit/aa702e446992c44e1fd19fde5d3ae7560a9558f9))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#64) ([af885d0](https://github.com/kthoms/operaton-extensions/commit/af885d0ea2dd2017be75d53c568f3f98a2dc6294))

### Build

- move groupIds and Java packages to io.github.kthoms.operaton for Maven Central (#84) ([faccd5f](https://github.com/kthoms/operaton-extensions/commit/faccd5feebe71c81801aa53984752e68c2205105))
- Maven coordinates grouped per extension ([b8ef225](https://github.com/kthoms/operaton-extensions/commit/b8ef22574e4ec8f17ece74b2cdc4009fdf5d91dd))
