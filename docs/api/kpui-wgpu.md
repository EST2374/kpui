# Module kpui-wgpu

The WebGPU backend of the JVM: wgpu-native reached through Java's foreign function interface,
so it needs Java 22 or later. With it on the class path, `KPUI_RENDERER=gpu` makes desktop
windows draw with the GPU renderer instead of Skia (Linux and Windows for now).
