// As in kpui-core: tests that go through hundreds of random texts take seconds in a browser, more on
// a machine that builds other things meanwhile, and mocha's own limit is 2 seconds. A minute still
// ends one that hangs.
config.client = config.client || {};
config.client.mocha = Object.assign(config.client.mocha || {}, { timeout: 60 * 1000 });

// While such a test runs the page is silent, and after five silent seconds karma takes it for lost.
config.pingTimeout = 2 * 60 * 1000;
config.browserNoActivityTimeout = 2 * 60 * 1000;
config.browserDisconnectTimeout = 2 * 60 * 1000;
