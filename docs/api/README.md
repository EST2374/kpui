# kpui API reference

The public declarations of kpui's libraries, made from their KDoc. For how the pieces fit
together, start with the [guides](https://est2374.github.io/kpui/docs/); for why they are built
this way, with [ARCHITECTURE.md](https://github.com/EST2374/kpui/blob/main/docs/ARCHITECTURE.md).

Everything an app writes comes from one package, `dev.kpui`, which spans `kpui-core` and
`kpui-components`: `import dev.kpui.*` is the whole DSL. Declarations marked
`@InternalKpuiApi` are for kpui's own modules and may change in any version.
