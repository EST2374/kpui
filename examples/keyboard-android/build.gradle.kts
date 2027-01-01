import com.android.build.api.artifact.SingleArtifact
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    alias(libs.plugins.android.application)
}

// The versionCode from kpui's version and the project's development key, as the development APK.
apply(from = rootProject.file("gradle/android-dev-app.gradle.kts"))
val kpuiVersionCode: Int by extra
val kpuiDevKeystore: File? by extra
val kpuiDevStorePassword: String by extra
val kpuiDevKeyAlias: String by extra
val kpuiDevKeyPassword: String by extra

// kpui's keyboard (APPS-ROADMAP.md, W10) as an app of its own, apart from the development APK:
// a permission belongs to a whole package, and that one asks for INTERNET for the apps that go
// online. This one asks for none, so nothing typed can leave the phone. Its id follows
// UPDATES-ROADMAP.md's R1 (`dev.kpui.<app>`).
android {
    namespace = "dev.kpui.examples.keyboard.android"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "dev.kpui.keyboard"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.compileSdk.get().toInt()
        versionName = project.version.toString()
        versionCode = kpuiVersionCode
    }

    signingConfigs {
        if (kpuiDevKeystore != null) {
            create("dev") {
                storeFile = kpuiDevKeystore
                storePassword = kpuiDevStorePassword
                keyAlias = kpuiDevKeyAlias
                keyPassword = kpuiDevKeyPassword
            }
        }
    }

    buildTypes {
        val signing = signingConfigs.findByName("dev") ?: signingConfigs.getByName("debug")
        debug {
            signingConfig = signing
        }
        // A keyboard is used all day: the release build is the one to install and measure, as
        // with the launcher. Signed with the same key, so the two install over each other.
        release {
            signingConfig = signing
            vcsInfo.include = false
        }
    }

    // As the development APK (UPDATES-ROADMAP.md, R2): the same APK from the same commit.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":examples:keyboard"))
    implementation(project(":examples:status-bar-teller"))
}

/**
 * Fails when the merged manifest asks for a permission. The keyboard's promise is that nothing
 * typed can leave the phone, which holds only while the package has no INTERNET; a library's
 * manifest could bring that (or another) in without anyone noticing, so the build checks the
 * manifest that goes into the APK, not the one written here.
 */
abstract class CheckNoPermissions : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifest.get().asFile)
        val asked = ArrayList<String>()
        // uses-permission-sdk-23 grants the same as uses-permission, from Android 6 on.
        for (tag in listOf("uses-permission", "uses-permission-sdk-23")) {
            val nodes = document.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                asked += nodes.item(i).attributes.getNamedItemNS("http://schemas.android.com/apk/res/android", "name")?.nodeValue ?: "?"
            }
        }
        if (asked.isNotEmpty()) {
            throw GradleException(
                "The keyboard's merged manifest asks for ${asked.joinToString()}; it must ask for none " +
                    "(no INTERNET above all: nothing typed may be able to leave the phone). Find the library " +
                    "that brings it in (build/intermediates/manifest_merge_blame_file) and remove it with " +
                    "tools:node=\"remove\" or drop the dependency.",
            )
        }
        report.get().asFile.writeText("No permissions in ${manifest.get().asFile.name}.\n")
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val check = tasks.register<CheckNoPermissions>("check${name}Permissions") {
            group = "verification"
            description = "Fails if the $name APK's merged manifest asks for any permission (INTERNET above all)."
            manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            report.set(layout.buildDirectory.file("permissions/${variant.name}.txt"))
        }
        // Every APK that is built is checked, and so is `check`.
        tasks.matching { it.name == "assemble$name" }.configureEach { dependsOn(check) }
        tasks.matching { it.name == "check" }.configureEach { dependsOn(check) }
    }
}
