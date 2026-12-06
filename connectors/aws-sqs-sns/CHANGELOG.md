# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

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
