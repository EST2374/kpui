package dev.kpui.wgpu

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The bindings of `Ffi.kt` against the headers of the pinned release, `webgpu.h` and wgpu-native's
 * own `wgpu.h`: every struct has the header's fields in the header's order, and every enum value
 * is the header's. A wrong offset often draws something plausible instead of failing, and the
 * surface sources of the OSes other than the one the tests run on are not drawn with at all, so
 * this is what checks them.
 */
class BindingsTest {
    private val header: String = run {
        val path = System.getProperty("kpui.wgpu.header") ?: fail("kpui.wgpu.header is not set")
        val webgpu = File(path)
        (webgpu.readText() + "\n" + File(webgpu.parentFile, "wgpu.h").readText())
            // Comments go first: doc comments in the header contain semicolons and braces.
            .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("//[^\n]*"), " ")
    }

    /** The field names of `WGPU<name>` in the headers, or `null` if they have no such struct. */
    private fun fieldsOf(name: String): List<String>? {
        val body = Regex("typedef struct WGPU$name\\s*\\{(.*?)\\}\\s*WGPU$name\\b", RegexOption.DOT_MATCHES_ALL)
            .find(header)?.groupValues?.get(1) ?: return null
        // A union counts as one field, as Ffi.kt stands in for it with its largest member.
        val flat = body.replace(Regex("union\\s*\\{[^}]*\\}"), "union")
        return flat.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { declaration ->
            Regex("([A-Za-z_][A-Za-z0-9_]*)\\s*$").find(declaration)?.groupValues?.get(1)
                ?: fail("cannot read the declaration '$declaration' of WGPU$name")
        }
    }

    // Structs whose name in Ffi.kt is not the header's; the header's callback infos all share one shape.
    private val structNames = mapOf("CallbackInfo" to "RequestAdapterCallbackInfo")

    @Test
    fun structsFollowTheHeader() {
        val structs = Structs::class.java.declaredFields.filter { it.type == CStruct::class.java }
        assertTrue(structs.size > 30, "found only ${structs.size} structs in Structs")
        val wrong = ArrayList<String>()
        for (field in structs) {
            field.isAccessible = true
            val struct = field.get(Structs) as CStruct
            val name = structNames[field.name] ?: field.name
            val expected = fieldsOf(name)
            if (expected == null) wrong += "the headers have no struct WGPU$name"
            else if (expected != struct.names) wrong += "WGPU$name has the fields $expected, Ffi.kt ${struct.names}"
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test
    fun theWindowsSurfaceSourceIsLaidOutAsInC() {
        val source = Structs.SurfaceSourceWindowsHWND
        assertEquals(0, source.at("chain.next"))
        assertEquals(8, source.at("chain.sType"))
        assertEquals(16, source.at("hinstance"))
        assertEquals(24, source.at("hwnd"))
        assertEquals(32, source.size)
    }

    // Constants of Enums whose name in the header has another prefix, and those that are no enum.
    // RequestStatus_Success stands for the adapter's and the device's, which are equal.
    private val enumNames = mapOf(
        "RequestStatus_Success" to "RequestAdapterStatus_Success",
        "SurfaceTexture_SuccessOptimal" to "SurfaceGetCurrentTextureStatus_SuccessOptimal",
        "SurfaceTexture_SuccessSuboptimal" to "SurfaceGetCurrentTextureStatus_SuccessSuboptimal",
    )
    private val notInTheHeader = setOf("DEPTH_SLICE_UNDEFINED", "WHOLE_SIZE")

    @Test
    fun enumsFollowTheHeader() {
        val constants = Enums::class.java.declaredFields.filter {
            java.lang.reflect.Modifier.isStatic(it.modifiers) && (it.type == Int::class.java || it.type == Long::class.java)
        }
        assertTrue(constants.size > 40, "found only ${constants.size} constants in Enums")
        val wrong = ArrayList<String>()
        for (field in constants) {
            if (field.name in notInTheHeader) continue
            field.isAccessible = true
            val ours = (field.get(null) as Number).toLong()
            val name = enumNames[field.name] ?: field.name
            val match = Regex("WGPU${Regex.escape(name)}\\s*=\\s*(0x[0-9A-Fa-f]+|\\d+)(\\s*<<\\s*(\\d+))?").find(header)
            if (match == null) {
                wrong += "the headers have no WGPU$name"
                continue
            }
            val text = match.groupValues[1]
            val value = if (text.startsWith("0x")) text.substring(2).toLong(16) else text.toLong()
            // Flags of wgpu.h are written as shifts: 1 << 3.
            val theirs = match.groupValues[3].toIntOrNull()?.let { value shl it } ?: value
            if (theirs != ours) wrong += "WGPU$name is $theirs in the headers, $ours in Ffi.kt"
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }
}
