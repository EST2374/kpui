// harfbuzzjs loads its WebAssembly in Node.js through `import("module")`, a branch that never
// runs in a browser; webpack must not look for that module.
config.resolve = config.resolve || {};
config.resolve.fallback = Object.assign(config.resolve.fallback || {}, { module: false });
