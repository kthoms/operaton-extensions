# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.1](https://github.com/kthoms/operaton-extensions/compare/connectors/aws-sqs-sns/v0.2.0...connectors/aws-sqs-sns/v0.2.1) (2027-01-01)

### Features

- **release:** released-version metadata on release/connectors/s3/0.1.x (s3 records 0.1.0) (#143) ([a5020ba](https://github.com/kthoms/operaton-extensions/commit/a5020bacde2d33d4a2af336a97d465def34e5dfb))

### Bug Fixes

- **release:** link to HEAD instead of the deleted develop branch on release (#365) ([54d6623](https://github.com/kthoms/operaton-extensions/commit/54d662383ef7b272716d8634b128a44e197eca3b))
- **release:** manifests on the current schema (requires dropped, connector technologies) (#331) ([e5c6409](https://github.com/kthoms/operaton-extensions/commit/e5c64094ce3afc451f65600bb948e94f3d00af95))

### Dependencies

- **deps:** Bump software.amazon.awssdk:bom in /connectors (#352) ([80d934c](https://github.com/kthoms/operaton-extensions/commit/80d934c195409ec70cc8600b57dd446349addf4d))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#337) ([0b98b2c](https://github.com/kthoms/operaton-extensions/commit/0b98b2ccee4e4244f944038effcb30729a1422ac))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#297) ([2f9070c](https://github.com/kthoms/operaton-extensions/commit/2f9070cd02fd3314c0f3bb6504ae38be6e580b8b))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#276) ([a364a7a](https://github.com/kthoms/operaton-extensions/commit/a364a7a2794fe33ded2eaefb3ec9b757dc340112))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#198) ([f559aac](https://github.com/kthoms/operaton-extensions/commit/f559aac9086bbfc342eaba1e40ad14fd3847e447))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#158) ([66e16ea](https://github.com/kthoms/operaton-extensions/commit/66e16ea0b30b8924ea33ee6d9cff7ab1e96fbe4d))

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/connectors/aws-sqs-sns/v0.1.0...connectors/aws-sqs-sns/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-aws-sqs-sns:** correlate executions only, keep the plugin lock out of consumer start/stop, send after commit off the COMMITTED listener ([52bbdd6](https://github.com/kthoms/operaton-extensions/commit/52bbdd61049f9a30c7c87f4cd7dc2d26b251f19c))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **connector-aws-sqs-sns:** tests for the closing sites, a fatal Error is recorded first and no resource-close Error hides it ([8c7e378](https://github.com/kthoms/operaton-extensions/commit/8c7e378ba1e754c8c81ebe0c0543f484c2e7d7da))
- **connector-aws-sqs-sns:** an Error from the failure handler cannot skip abandoned messages or the closing ([add5dc7](https://github.com/kthoms/operaton-extensions/commit/add5dc7c961fad5ab818aaee774bbcaf8dd53751))
- **connector-aws-sqs-sns:** an Error from the failure handler cannot skip the later undelivered entries ([f75de20](https://github.com/kthoms/operaton-extensions/commit/f75de200c0584456b82a3685dae214d013902f86))
- **connector-aws-sqs-sns:** unstorable inbound text is poison at once, startup WARN, upgrade notes ([e806035](https://github.com/kthoms/operaton-extensions/commit/e806035f6060a5375abf7656400610352cf11ffc))
- **connector-aws-sqs-sns:** bound String variables with the string-variable-limit setting ([92c112e](https://github.com/kthoms/operaton-extensions/commit/92c112eb7eb459ad8f999bbc4c22f9f383962c3a))
- **connector-aws-sqs-sns:** close() returns only after the interrupted sends reported their outcome ([9299253](https://github.com/kthoms/operaton-extensions/commit/929925390689d5cdb19a1f87a8fd8e15f79f308b))
- **connector-aws-sqs-sns:** the after-commit batch cannot leak a command context or drop deliveries silently ([af449b2](https://github.com/kthoms/operaton-extensions/commit/af449b2f281947be5bfb02151cbe9f7a32424490))
- **connector-aws-sqs-sns:** correlate executions only, keep the plugin lock out of consumer start/stop, send after commit off the COMMITTED listener ([52bbdd6](https://github.com/kthoms/operaton-extensions/commit/52bbdd61049f9a30c7c87f4cd7dc2d26b251f19c))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))

### Dependencies

- **deps:** Bump software.amazon.awssdk:bom in /connectors (#313) ([7bcba3b](https://github.com/kthoms/operaton-extensions/commit/7bcba3b01500429a6f5419c617a2abafd335a7c6))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#296) ([97d9ed1](https://github.com/kthoms/operaton-extensions/commit/97d9ed11e45c3bf6487b4ef28448051ec62a96ef))
- **deps:** Bump software.amazon.awssdk:bom in /connectors (#285) ([dce6297](https://github.com/kthoms/operaton-extensions/commit/dce6297f34dd6fb60e63386f4b31ef030bef05c0))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#221) ([85f05ef](https://github.com/kthoms/operaton-extensions/commit/85f05ef71e77ed4cb5452d4c5f44d399a7520cb6))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#211) ([275e8a9](https://github.com/kthoms/operaton-extensions/commit/275e8a9a1d93b8f144a4100f7ae2ad6197aa3ccd))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#199) ([49026a0](https://github.com/kthoms/operaton-extensions/commit/49026a0ae809569798d9399571754455f331c092))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#183) ([30e1e05](https://github.com/kthoms/operaton-extensions/commit/30e1e0533a2a047fd830e9ac5cdc33be25475613))

### Tests

- **connector-aws-sqs-sns:** the full-queue outage test waits until the sender took the first task ([6e25978](https://github.com/kthoms/operaton-extensions/commit/6e25978688c2846e678ec36e480868617956d0ea))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/aws-sqs-sns/v0.1.0/connectors/aws-sqs-sns) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **connector-aws-sqs-sns:** send to SQS, publish to SNS and consume SQS in Operaton processes ([a91a1c2](https://github.com/kthoms/operaton-extensions/commit/a91a1c2422de8bef7e9b309aa76fb7b763b2c3cd))

### Bug Fixes

- **connectors:** keep payload fragments out of JSON parse errors (#96) ([bfe4df8](https://github.com/kthoms/operaton-extensions/commit/bfe4df8735c82813c87eb759cf03ae4a32c4d4a7))

### Documentation

- BPMN PNGs in the example READMEs (#97) ([f6dc7ef](https://github.com/kthoms/operaton-extensions/commit/f6dc7ef938e58d84e1658d72f7e7da94e33c2bbf))

### Dependencies

- **deps:** bump software.amazon.awssdk:bom in /connectors (#136) ([ce27fdb](https://github.com/kthoms/operaton-extensions/commit/ce27fdbcd9152a4f43551010aa6208d73aac3171))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#79) ([d79e9b8](https://github.com/kthoms/operaton-extensions/commit/d79e9b890668ccef196f9cfc8c6ea8ef26ee856a))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#73) ([464fa2b](https://github.com/kthoms/operaton-extensions/commit/464fa2bb26a10ac08272cdaa9d19e62cb2b97ac0))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#72) ([6a0351c](https://github.com/kthoms/operaton-extensions/commit/6a0351c769fbfec818c9ed60f97d933e4ac295d7))
- **deps:** bump software.amazon.awssdk:bom in /connectors (#64) ([af885d0](https://github.com/kthoms/operaton-extensions/commit/af885d0ea2dd2017be75d53c568f3f98a2dc6294))

### Tests

- **connector-aws-sqs-sns:** assert the SNS FIFO sequence, not LocalStack's delivery order (#78) ([d6182bc](https://github.com/kthoms/operaton-extensions/commit/d6182bc019fef6ee8342f7f8f75f0f9c314f5194))

### Build

- move groupIds and Java packages to io.github.kthoms.operaton for Maven Central (#84) ([faccd5f](https://github.com/kthoms/operaton-extensions/commit/faccd5feebe71c81801aa53984752e68c2205105))

### Other Changes

- integrate the second wave of extensions, new Maven coordinates ([b2812aa](https://github.com/kthoms/operaton-extensions/commit/b2812aa4959d8c843206af0b9a2772916376ba9a))
