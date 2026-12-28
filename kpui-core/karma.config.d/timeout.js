// A test that goes through thousands of random cases takes seconds in a browser, more on a slow
// machine, and mocha's own limit is 2 seconds. A minute still ends one that hangs.
config.client = config.client || {};
config.client.mocha = Object.assign(config.client.mocha || {}, { timeout: 60 * 1000 });

// Such a test keeps the page busy, and so does starting it on a machine that builds other things
// meanwhile. After five silent seconds karma takes the page for lost and ends the run with
// "Disconnected, reconnect failed before timeout of 2000ms (ping timeout)", as CI's runners did
// now and then. Two minutes still end a page that is stuck.
config.pingTimeout = 2 * 60 * 1000;
config.browserNoActivityTimeout = 2 * 60 * 1000;
config.browserDisconnectTimeout = 2 * 60 * 1000;
