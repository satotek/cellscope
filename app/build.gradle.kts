import com.android.build.api.artifact.SingleArtifact
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import java.util.Properties
import java.util.regex.Pattern

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.aboutlibraries.android)
}

// One version for the APK and the priv-app module; a release tag must match it.
val appVersion = providers.gradleProperty("cellscope.versionName").get()
val appVersionCode = appVersion.split(".").map(String::toInt).let { (major, minor, patch) ->
    require(minor < 100 && patch < 100) { "versionName $appVersion does not fit the versionCode scheme" }
    major * 10_000 + minor * 100 + patch
}

// CI passes the release key through the environment; a workstation keeps it in a properties
// file outside the repository. Without either, builds fall back to the per-machine debug key.
val releaseSigning: Map<String, String>? = run {
    val env = System.getenv()
    if (env["CELLSCOPE_KEYSTORE"] != null) {
        return@run mapOf(
            "storeFile" to env.getValue("CELLSCOPE_KEYSTORE"),
            "storePassword" to env.getValue("CELLSCOPE_KEYSTORE_PASSWORD"),
            "keyAlias" to env.getValue("CELLSCOPE_KEY_ALIAS"),
            "keyPassword" to env.getValue("CELLSCOPE_KEY_PASSWORD"),
        )
    }
    val file = providers.gradleProperty("cellscope.signing").orNull?.let(::File)
        ?: File(System.getProperty("user.home"), ".config/cellscope/keystore.properties")
    if (!file.isFile) return@run null
    Properties().apply { file.inputStream().use(::load) }.let { p -> p.stringPropertyNames().associateWith(p::getProperty) }
}
if (releaseSigning == null && providers.gradleProperty("cellscope.requireReleaseSigning").isPresent) {
    throw GradleException("Release signing requested but no key is configured")
}

android {
    namespace = "dev.satotek.cellscope"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "dev.satotek.cellscope"
        minSdk = 34
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion
        // MapLibre ships ~13 MB of native code per ABI, stored uncompressed. CellScope's audience
        // runs KernelSU/Magisk on arm64 GKI kernels (and Apple-silicon emulators are arm64 too),
        // so the other three ABIs would only add ~36 MB nobody installs.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        releaseSigning?.let { k ->
            create("release") {
                storeFile = file(k.getValue("storeFile"))
                storePassword = k.getValue("storePassword")
                keyAlias = k.getValue("keyAlias")
                keyPassword = k.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        // Debug builds are a separate, debug-key app: a debuggable APK under the release key could
        // replace a release install and expose its data through run-as.
        debug {
            // JaCoCo for the JVM tests: ./gradlew :app:createDebugUnitTestCoverageReport
            enableUnitTestCoverage = true
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // R8 drops the unused ~40 MB of material-icons-extended; nothing we reflect on lives in our own code.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // installDebug/installRelease grant the runtime permissions up front, as `adb install -g` did.
    installation {
        installOptions += "-g"
    }
    lint {
        lintConfig = file("lint.xml")
        warningsAsErrors = true
        abortOnError = true
        checkDependencies = false
    }
    testOptions {
        // Robolectric-based Compose UI tests need the merged resources (strings, themes).
        unitTests.isIncludeAndroidResources = true
        screenshotTests.create("screenshotTest") {
            engineVersion = libs.versions.screenshotValidation.get()
            targetVariants.add("debug")

            dependencies {
                implementation(libs.androidx.compose.ui.tooling)
                implementation(libs.screenshot.validation.api)
            }
        }
    }
}

// The KernelSU/Magisk priv-app module: the tracked ksu-module/ tree plus the release APK, with
// module.prop stamped from appVersion/appVersionCode so the module can never claim a different
// version from the APK inside it. update.json in the release reads versionCode back from here.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val apkDir = variant.artifacts.get(SingleArtifact.APK)
        tasks.register<Zip>("packagePrivappModule") {
            group = "distribution"
            description = "Packages the release APK as the KernelSU/Magisk priv-app module in dist/."
            archiveFileName = "cellscope-privapp-v$appVersion.zip"
            destinationDirectory = rootProject.layout.projectDirectory.dir("dist")
            from(rootProject.layout.projectDirectory.dir("ksu-module")) {
                exclude("**/.DS_Store", "**/.gitkeep")
                // Zip drops the executable bit unless told; keep the one git tracks on this script.
                filesMatching("post-fs-data.sh") { permissions { unix("rwxr-xr-x") } }
                filesMatching("module.prop") {
                    filter { line ->
                        when {
                            line.startsWith("version=") -> "version=v$appVersion"
                            line.startsWith("versionCode=") -> "versionCode=$appVersionCode"
                            else -> line
                        }
                    }
                }
            }
            from(apkDir) {
                include("*.apk")
                rename { "CellScope.apk" }
                into("system/priv-app/CellScope")
            }
            // Same inputs, same bytes: a rebuilt module zip only differs when its contents do.
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
    }
}

// Generates R.raw.aboutlibraries from the runtime classpath, so the in-app notices follow the
// dependency graph instead of a hand-kept list. Only the generated JSON ships; the app parses it
// with org.json rather than pulling in aboutlibraries-core and kotlinx-serialization.
aboutLibraries {
    collect {
        // POM licences resolve to SPDX templates with "<copyright holders>" left blank; MIT and
        // BSD need the real notice, and OkHttp's bundled Public Suffix List has no POM at all.
        configPath = file("aboutlibraries")
    }
    library {
        // BOMs only pin versions; nothing from them ends up in the APK.
        exclusionPatterns.add(Pattern.compile(".*-bom(-beta)?"))
    }
    export {
        excludeFields.addAll("description", "scm", "funding", "organization", "metadata")
    }
    offlineMode = true
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.navigation.suite)
    implementation(libs.androidx.compose.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    implementation(libs.okhttp)
    implementation(libs.material.color.utilities)
    implementation(libs.maplibre)
    implementation(libs.reorderable)
}

// Robolectric loads app classes through its own class loader, which JaCoCo skips unless it is told
// to record classes without a code source; without this the Compose UI tests count for nothing.
// AGP adds the JaCoCo extension to test tasks after this script runs, hence afterEvaluate.
afterEvaluate {
    tasks.withType<Test>().configureEach {
        extensions.findByType<JacocoTaskExtension>()?.apply {
            isIncludeNoLocationClasses = true
            excludes = listOf("jdk.internal.*")
        }
    }
}
