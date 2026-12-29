# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/connectors/sms/v0.1.0/connectors/sms) (2026-12-29)

### Features

- **manifest:** declare connector technologies, drop requires (#320) ([fe7fa43](https://github.com/kthoms/operaton-extensions/commit/fe7fa436b3c196e90302191ae4ec83b5b34ee58a))
- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))
- **connector-sms:** SMS connector (#194) ([db6c41f](https://github.com/kthoms/operaton-extensions/commit/db6c41fbca0449f7b6ba2e8ab7ce19934ac118ca))

### Bug Fixes

- **examples:** listen on loopback only and ship no inbound secrets (#391) ([0d752f7](https://github.com/kthoms/operaton-extensions/commit/0d752f7b80b9aa4d95fc66910144585dcf25e6d3))
- **connectors:** bound String variables with the string-variable-limit (CFG-9 sweep) (#317) ([121d910](https://github.com/kthoms/operaton-extensions/commit/121d910276c15d65f5bfb71acb5b35ca70e5e1f1))
- **connector-sms:** a watchdog that fires while the body is read cannot let the delivery through ([1115ec8](https://github.com/kthoms/operaton-extensions/commit/1115ec81dfc544ea1288d10417cc1504ef046826))
- **connector-sms:** correlate executions only ([431eccd](https://github.com/kthoms/operaton-extensions/commit/431eccd40c411fdeb3bc85efbaa3f0672956c69f))
- **connectors:** validate and use a private copy of each connection config (#239) ([74d7db9](https://github.com/kthoms/operaton-extensions/commit/74d7db9843454bbd07ba2295ab0fd4e098603673))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))

### Documentation

- **connector-sms:** example README: tunnel only the callback endpoint (#386) ([89aff34](https://github.com/kthoms/operaton-extensions/commit/89aff34baa5a5b93ea7f46526a0a359fcadcca79))

### Other Changes

- license headers in every comment-capable file; [skip-build] for header-only changes (#393) ([6da79ad](https://github.com/kthoms/operaton-extensions/commit/6da79adb94b40779c8323c581c2f9a366b12fdfc))
- remove the develop branch, main is now the sole integration/release-start branch (#343) ([e25f84b](https://github.com/kthoms/operaton-extensions/commit/e25f84b34b856589ebdecf94e2f40093238a5b70))
