// Where the Windows build of the native modules (roadmap M6 part 6) finds FreeType, HarfBuzz,
// ICU, libpng and SDL3: in MSYS2's ucrt64 environment, looked for in C:/msys64 unless
// -Pkpui.msys2=<its directory> says otherwise.
//   pacman -S mingw-w64-ucrt-x86_64-{freetype,harfbuzz,icu,libpng,sdl3,pkgconf}
// Those DLLs run on Windows' universal C runtime, Kotlin/Native's programs on the older msvcrt.
// (MSYS2's mingw64, which has msvcrt too, lost FreeType and HarfBuzz at the end of 2026.) Two C
// runtimes in one process are fine as long as nothing that belongs to one is handed to the other:
// no FILE*, no memory one allocated and the other frees, no setjmp across the border. So the
// libraries open files by path themselves, and give their memory back through their own functions
// (SDL_free, png_image_free, hb_blob_destroy).
val msys2Prefix = File(providers.gradleProperty("kpui.msys2").getOrElse("C:/msys64"), "ucrt64")

// The import libraries of those DLLs alone. With MSYS2's whole lib directory on the linker's path
// a machine that has its compiler too would link the program itself against the other runtime:
// its libmsvcrt.a stands for the universal one.
tasks.register<Sync>("collectWindowsImportLibraries") {
    description = "Copies the import libraries kpui-native links on Windows out of MSYS2."
    from(msys2Prefix.resolve("lib")) {
        for (library in listOf("freetype", "harfbuzz", "icuuc", "png16", "SDL3")) include("lib$library.dll.a")
    }
    into(layout.buildDirectory.dir("msys2/lib"))
}

// What the modules need to find them.
extra["msys2Prefix"] = msys2Prefix
extra["windowsImportLibraries"] = layout.buildDirectory.dir("msys2/lib").get().asFile
