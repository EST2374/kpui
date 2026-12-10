import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The GPU renderer of roadmap M5 on WebGPU, through wgpu-native and Java's foreign function
// interface. That interface is final from Java 22 on, so this module is built with JDK 25 and
// runs on 22 or later; everything else in kpui stays on 17.
kotlin {
    jvmToolchain(25)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_22) }
}

java {
    targetCompatibility = JavaVersion.VERSION_22
}

dependencies {
    api(project(":kpui-gpu"))
    testImplementation(kotlin("test"))
    testImplementation(skikoRuntime)
    testImplementation(project(":examples:gallery"))
}

// wgpu-native is fetched once for the build by the root project (gradle/wgpu-native.gradle.kts).
val wgpuLibraryName = rootProject.extra["wgpuLibraryName"] as String
val wgpuNativeDirectory = rootProject.extra["wgpuNativeDirectory"] as File

// The library goes into the module's jar, as Skiko's does, so that an application that depends
// on kpui-wgpu needs nothing else: WgpuContext unpacks it when it first opens a device.
tasks.processResources {
    dependsOn(":fetchWgpuNative")
    from(wgpuNativeDirectory.resolve("lib")) {
        include(wgpuLibraryName)
        into("dev/kpui/wgpu/native")
    }
    // Its licenses travel with it, since its release archive carries none (META-INF/licenses).
    val wgpuVersion = rootProject.extra["wgpuVersion"] as String
    inputs.property("wgpuVersion", wgpuVersion)
    filesMatching("META-INF/licenses/wgpu-native/README") { expand("wgpuVersion" to wgpuVersion) }
}

tasks.test {
    dependsOn(":fetchWgpuNative")
    val library = wgpuNativeDirectory.resolve("lib/$wgpuLibraryName")
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dkpui.wgpu.library=${library.absolutePath}") })
    // Calls into native code are allowed for this module; the JVM warns about them otherwise.
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

mavenPublishing {
    pom {
        name.set("kpui-wgpu")
        description.set("kpui WebGPU backend for the JVM: wgpu-native through the Java foreign function interface (Java 22 or later, Linux).")
    }
}
