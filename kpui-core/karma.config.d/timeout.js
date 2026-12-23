// A test that goes through thousands of random cases takes seconds in a browser, more on a slow
// machine, and mocha's own limit is 2 seconds. A minute still ends one that hangs.
config.client = config.client || {};
config.client.mocha = Object.assign(config.client.mocha || {}, { timeout: 60 * 1000 });
