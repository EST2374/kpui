// As in kpui-core: the browser writes and reads real pictures in these tests, which takes more than mocha's
// own limit of 2 seconds on a machine that builds other things meanwhile. It fails then with a bare "Error".
config.client = config.client || {};
config.client.mocha = Object.assign(config.client.mocha || {}, { timeout: 60 * 1000 });

// A page that is silent for so long is not lost either.
config.pingTimeout = 2 * 60 * 1000;
config.browserNoActivityTimeout = 2 * 60 * 1000;
config.browserDisconnectTimeout = 2 * 60 * 1000;
