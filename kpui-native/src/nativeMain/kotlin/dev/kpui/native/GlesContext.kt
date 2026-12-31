package dev.kpui.native

import dev.kpui.native.gles.*
import dev.kpui.native.sdl.*
import kotlinx.cinterop.*

/**
 * An OpenGL ES 3.0 context on an SDL window that was made for one ([prepare]), for [GlesRenderer].
 * OpenGL draws with whatever context is current on the thread, so whoever uses one calls
 * [makeCurrent] first. Every window has a context of its own.
 */
internal class GlesContext private constructor(
    private val window: CPointer<cnames.structs.SDL_Window>,
    private val context: SDL_GLContext,
    private val ownsWindow: Boolean,
) {
    /** The driver's name for the GPU. */
    val rendererName: String

    /** The version as the driver writes it, `OpenGL ES 3.2 Mesa 26.0` for instance. */
    val version: String

    init {
        makeCurrent()
        rendererName = kpui_gl_string(0x1F01u)?.toKString().orEmpty()
        version = kpui_gl_string(0x1F02u)?.toKString().orEmpty()
    }

    /** Whether the CPU draws for this context, as Mesa's llvmpipe and softpipe do, and not a GPU. */
    val isSoftware: Boolean get() = SOFTWARE.any { rendererName.contains(it, ignoreCase = true) }

    fun makeCurrent() {
        check(SDL_GL_MakeCurrent(window, context)) { "OpenGL ES: ${sdlError()}" }
    }

    /** Waits until the GPU has done all that was asked of it. */
    fun finish() {
        makeCurrent()
        kpui_gl_finish()
    }

    /** Throws if OpenGL rejected something since the last call; it tells only when asked. For tests. */
    fun checkErrors() {
        makeCurrent()
        val error = kpui_gl_error()
        check(error == 0u) { "OpenGL ES: error 0x${error.toString(16)}" }
    }

    fun close() {
        SDL_GL_DestroyContext(context)
        if (ownsWindow) SDL_DestroyWindow(window)
    }

    companion object {
        private val SOFTWARE = listOf("llvmpipe", "softpipe", "swrast", "swiftshader", "software")
        private var loaded: Boolean? = null

        /**
         * Tells SDL what the next window made for OpenGL has to be able to: OpenGL ES 3.0, and
         * with [transparent] a picture the desktop shows through. No depth buffer: the renderer
         * brings its own where one is needed.
         */
        fun prepare(transparent: Boolean) {
            SDL_GL_ResetAttributes()
            SDL_GL_SetAttribute(SDL_GLAttr.SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_ES)
            SDL_GL_SetAttribute(SDL_GLAttr.SDL_GL_CONTEXT_MAJOR_VERSION, 3)
            SDL_GL_SetAttribute(SDL_GLAttr.SDL_GL_CONTEXT_MINOR_VERSION, 0)
            SDL_GL_SetAttribute(SDL_GLAttr.SDL_GL_RED_SIZE, 8)
            SDL_GL_SetAttribute(SDL_GLAttr.SDL_GL_GREEN_SIZE, 8)
            SDL_GL_SetAttribute(SDL_GLAttr.SDL_GL_BLUE_SIZE, 8)
            SDL_GL_SetAttribute(SDL_GLAttr.SDL_GL_ALPHA_SIZE, if (transparent) 8 else 0)
            SDL_GL_SetAttribute(SDL_GLAttr.SDL_GL_DEPTH_SIZE, 0)
            SDL_GL_SetAttribute(SDL_GLAttr.SDL_GL_DOUBLEBUFFER, 1)
        }

        /** A context on [window], or null, with SDL's or the driver's reason said, where there is none that fits. */
        fun create(window: CPointer<cnames.structs.SDL_Window>, ownsWindow: Boolean = false): GlesContext? {
            val context = SDL_GL_CreateContext(window) ?: return refuse(sdlError())
            if (!SDL_GL_MakeCurrent(window, context) || !load()) {
                SDL_GL_DestroyContext(context)
                return refuse("its driver lacks functions of OpenGL ES 3.0")
            }
            // A driver may give an older version than was asked for.
            val major = kpui_gl_integer(0x821Bu)
            if (major < 3) {
                SDL_GL_DestroyContext(context)
                return refuse("its driver has no OpenGL ES 3.0")
            }
            return GlesContext(window, context, ownsWindow)
        }

        /**
         * A context without a window to see, for [GlesTarget]s, or null where there is none. SDL's
         * video has to run ([EventLoop.start]).
         */
        fun open(): GlesContext? {
            prepare(transparent = false)
            val window = SDL_CreateWindow("", 1, 1, SDL_WINDOW_HIDDEN or SDL_WINDOW_OPENGL) ?: return refuse(sdlError())
            return create(window, ownsWindow = true) ?: null.also { SDL_DestroyWindow(window) }
        }

        internal fun refuse(reason: String): GlesContext? {
            println("kpui: no OpenGL ES: $reason")
            return null
        }

        /** Looks up the functions of gles.def, once, with a context current. */
        private fun load(): Boolean = loaded ?: run {
            var all = true
            for (i in 0 until kpui_gl_function_count()) {
                val address = SDL_GL_GetProcAddress(kpui_gl_function_name(i)!!.toKString())
                if (address == null) all = false
                kpui_gl_set_function(i, address)
            }
            // SDL unloads the driver's library with the last window made for OpenGL, and the
            // addresses with it; asked for once more, it stays for the windows that come later.
            if (all) SDL_GL_LoadLibrary(null)
            all.also { loaded = it }
        }
    }
}
