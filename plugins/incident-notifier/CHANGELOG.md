# Changelog

All notable changes to this extension. Generated at release time from Conventional Commits; do not edit by hand.

## [0.2.0](https://github.com/kthoms/operaton-extensions/compare/plugins/incident-notifier/v0.1.0...plugins/incident-notifier/v0.2.0) (2026-12-16)

### ⚠ Breaking Changes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))

### Features

- give every Java extension its own Maven Wrapper (#212) ([6a4eacf](https://github.com/kthoms/operaton-extensions/commit/6a4eacf5cad7aa08d3c9ae25a4fa0368c393b0f8))
- **backport:** agent that brings upstream changes into ported extensions (#204) ([3c92ce5](https://github.com/kthoms/operaton-extensions/commit/3c92ce5e69a8cb31a08a706e98954f9de0f888fa))

### Bug Fixes

- **extensions:** refuse plain http to non-loopback hosts unless opted in (SEC-3) (#306) ([788412e](https://github.com/kthoms/operaton-extensions/commit/788412ed546da64644783b0c9828c34f9076cc76))
- **extensions:** bound the size of answers read from external systems (#287) ([9b42eaf](https://github.com/kthoms/operaton-extensions/commit/9b42eaf849e4fcbbc3ba271b16e8fb826767b20d))
- **plugin-incident-notifier:** close() returns only after the interrupted sends reported their outcome ([4d1cbfd](https://github.com/kthoms/operaton-extensions/commit/4d1cbfd37648292da0b8c80bbfc11c6098491702))
- **plugin-incident-notifier:** a sink failure never skips later COMMITTED listeners, shutdown names abandoned digests ([a41ea51](https://github.com/kthoms/operaton-extensions/commit/a41ea51b53efd58b9bbbff640d125e21cbfd00ec))
- **examples:** publish example ports on the loopback interface only (#222) ([18aaf3b](https://github.com/kthoms/operaton-extensions/commit/18aaf3b6f518adbeccbc64b1c237c1909be2c4b5))
- bound the whole HTTP exchange, response body included, by the request timeout (#171) ([97d4b35](https://github.com/kthoms/operaton-extensions/commit/97d4b357fda2b9b6c92bf0e86205039c5893d320))
- **connectors:** fall back to the shared registry outside a command on Operaton 2.2 (#163) ([c7f8e08](https://github.com/kthoms/operaton-extensions/commit/c7f8e08b8073dd9adb6fb1d1218d0759875bacd9))

## [0.1.0](https://github.com/kthoms/operaton-extensions/tree/plugins/incident-notifier/v0.1.0/plugins/incident-notifier) (2026-12-06)

### Features

- **release:** record released versions in install metadata; operaton-starter includes; Dependabot minor on release branches (#142) ([1be1ed3](https://github.com/kthoms/operaton-extensions/commit/1be1ed391ebfb95ce30ab428f6de4ef083a7efdf))
- **plugin-incident-notifier:** notify operators about incidents by mail, webhook, Slack and Teams ([c79e30f](https://github.com/kthoms/operaton-extensions/commit/c79e30f1499e2adc0a4a1d62c9f7538d3a14893b))

### Bug Fixes

- sibling defects in merged extensions found by the new-extension reviews (#123) ([5fc0d38](https://github.com/kthoms/operaton-extensions/commit/5fc0d38b39e34e4b88419dadd64262f107f3ffeb))

### Documentation

- BPMN PNGs in the example READMEs (#97) ([f6dc7ef](https://github.com/kthoms/operaton-extensions/commit/f6dc7ef938e58d84e1658d72f7e7da94e33c2bbf))

### Build

- move groupIds and Java packages to io.github.kthoms.operaton for Maven Central (#84) ([faccd5f](https://github.com/kthoms/operaton-extensions/commit/faccd5feebe71c81801aa53984752e68c2205105))
- **deps-dev:** bump com.icegreen:greenmail-junit5 in /plugins (#66) ([a4efaf0](https://github.com/kthoms/operaton-extensions/commit/a4efaf0538b065e762674908b991b2c9005ab2c8))
- Maven coordinates grouped per extension ([b8ef225](https://github.com/kthoms/operaton-extensions/commit/b8ef22574e4ec8f17ece74b2cdc4009fdf5d91dd))
