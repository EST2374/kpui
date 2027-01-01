// harfbuzzjs loads its WebAssembly in Node.js through `import("module")`, and the Matrix library
// has Node.js' `crypto` for when it runs there: branches that never run in a browser, which has
// its own (WebCrypto). webpack must not look for those modules.
config.resolve = config.resolve || {};
config.resolve.fallback = Object.assign(config.resolve.fallback || {}, { module: false, crypto: false });
