# Module kpui-gpu

What a GPU renderer does before it talks to a graphics API: turning a `Scene` into batches of
instances, the glyph atlas that also holds the masks of paths, the WGSL shaders, and a CPU run
of the shaders' math that the tests hold against Skia. `kpui-wgpu` and `kpui-native` draw its
batches with WebGPU.
