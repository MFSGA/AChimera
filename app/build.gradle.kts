plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.ktlint)
}

val baseVersionName = "0.10.0"
val clashDependencySection = Regex(
    """(?ms)^\[dependencies\.clash-lib\]\s*(.*?)(?=^\[|\z)""",
).find(rootProject.file("uniffi/chimera-ffi/Cargo.toml").readText())
    ?.groupValues
    ?.get(1)
    ?: error("Unable to read the clash-lib dependency from uniffi/chimera-ffi/Cargo.toml")
val clashRevision = Regex("""(?m)^rev = "([0-9a-f]{40})"$""").find(clashDependencySection)
    ?.groupValues
    ?.get(1)
    ?: error("Unable to read the locked Chimera_Client revision from uniffi/chimera-ffi/Cargo.toml")
val clashLockEntries = Regex(
    """(?s)\[\[package\]\]\s*name = "clash-lib"\s*version = "([^"]+)"\s*source = "git\+https://github\.com/MFSGA/Chimera_Client\.git\?rev=$clashRevision#([0-9a-f]{40})""",
).findAll(rootProject.file("uniffi/Cargo.lock").readText())
    .toList()
val clashCoreVersion = clashLockEntries.singleOrNull()
    ?.let { match ->
        val lockedCommit = match.groupValues[2]
        if (lockedCommit != clashRevision) {
            error("The locked Chimera_Client commit does not match its manifest revision")
        }
        match.groupValues[1]
    }
    ?: error("Unable to find exactly one locked Chimera_Client clash-lib version in uniffi/Cargo.lock")

fun hasReleaseTag(
    baseVersionName: String,
    tagsAtHead: String,
): Boolean = tagsAtHead.lineSequence().any { it == "v$baseVersionName" }

fun buildVersionName(
    baseVersionName: String,
    shortCommit: String,
    isReleaseTag: Boolean,
): String {
    val suffix = if (isReleaseTag) "" else ".dev"
    return "$baseVersionName$suffix.$shortCommit"
}

val Project.isReleaseTag: Boolean
    get() = hasReleaseTag(
        baseVersionName = baseVersionName,
        tagsAtHead = exec("git tag --points-at HEAD v$baseVersionName"),
    )

val Project.verName: String
    get() = buildVersionName(
        baseVersionName = baseVersionName,
        shortCommit = exec("git rev-parse --short HEAD"),
        isReleaseTag = isReleaseTag,
    )

val Project.verCode: Int get() = exec("git rev-list --count HEAD").toInt()

fun Project.exec(command: String): String = providers
        .exec {
            commandLine(command.split(" "))
        }.standardOutput.asText
        .get()
        .trim()

fun env(key: String): String? = System.getenv(key).let { if (it.isNullOrEmpty()) null else it }

abstract class ValidateReleaseSigningTask : DefaultTask() {
    @get:Input
    abstract val missingVariables: ListProperty<String>

    @get:Input
    abstract val keystoreExists: Property<Boolean>

    @TaskAction
    fun validateSigningConfiguration() {
        val missing = missingVariables.get()
        check(missing.isEmpty()) {
            "Release packaging requires signing environment variables: ${missing.joinToString()}."
        }
        check(keystoreExists.get()) {
            "KEYSTORE_FILE must point to an existing, non-empty release keystore."
        }
    }
}

val releaseSigningEnvironment =
    mapOf(
        "KEYSTORE_FILE" to env("KEYSTORE_FILE"),
        "KEYSTORE_PASSWORD" to env("KEYSTORE_PASSWORD"),
        "KEY_ALIAS" to env("KEY_ALIAS"),
        "KEY_PASSWORD" to env("KEY_PASSWORD"),
    )

if (releaseSigningEnvironment.values.any { !it.isNullOrBlank() }) {
    rootProject.allprojects.forEach { configuredProject ->
        configuredProject.tasks.configureEach {
            notCompatibleWithConfigurationCache(
                "Release signing credentials must not be stored in Gradle's configuration cache."
            )
        }
    }
}

val validateReleaseSigning = tasks.register<ValidateReleaseSigningTask>("validateReleaseSigning") {
    group = "verification"
    description = "Ensures release artifacts are packaged with the configured release keystore."
    notCompatibleWithConfigurationCache(
        "Release signing credentials must not be stored in Gradle's configuration cache."
    )

    val missing = releaseSigningEnvironment.filterValues { it.isNullOrBlank() }.keys.toList()
    missingVariables.set(missing)
    keystoreExists.set(
        releaseSigningEnvironment["KEYSTORE_FILE"]?.let { keystorePath ->
            project.file(keystorePath).let { it.isFile && it.length() > 0L }
        } ?: false,
    )
}

tasks.configureEach {
    if ((name.startsWith("package") || name.startsWith("bundle")) &&
        name.contains("Release", ignoreCase = true)
    ) {
        dependsOn(validateReleaseSigning)
        notCompatibleWithConfigurationCache(
            "Release signing credentials must not be stored in Gradle's configuration cache."
        )
    }
}

val verifyVersionNamePolicy by tasks.registering {
    group = "verification"
    description = "Verifies development and release version-name behavior."

    val sampleCommit = "abcdef0"
    val checkoutWithoutReleaseTag = hasReleaseTag(baseVersionName, "")
    val checkoutAtReleaseTag = hasReleaseTag(baseVersionName, "v$baseVersionName")
    val developmentVersionName =
        buildVersionName(baseVersionName, sampleCommit, isReleaseTag = false)
    val releaseVersionName =
        buildVersionName(baseVersionName, sampleCommit, isReleaseTag = true)
    val expectedDevelopmentVersionName = "$baseVersionName.dev.$sampleCommit"
    val expectedReleaseVersionName = "$baseVersionName.$sampleCommit"

    doLast {
        check(!checkoutWithoutReleaseTag) {
            "A checkout without the base release tag must be treated as a development version."
        }
        check(checkoutAtReleaseTag) {
            "A checkout at the base release tag must be treated as a release version."
        }
        check(developmentVersionName == expectedDevelopmentVersionName) {
            "Development version names must include the .dev suffix."
        }
        check(releaseVersionName == expectedReleaseVersionName) {
            "Release version names must not include the .dev suffix."
        }
    }
}

tasks.matching { it.name == "check" }.configureEach {
    dependsOn(verifyVersionNamePolicy)
}

val fullAbiBuild =
    providers
        .gradleProperty("chimera.fullAbi")
        .map(String::toBoolean)
        .getOrElse(
            gradle.startParameter.taskNames.any { taskName ->
                taskName.contains("Release", ignoreCase = true)
            }
        )
val enabledAbis =
    if (fullAbiBuild) {
        listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
    } else {
        listOf("x86_64")
    }
val splitAbiBuild = env("ANDROID_SPLIT_ABI_ENABLE") == "true"

android {
    namespace = "rs.chimera.android"
    compileSdk = 36
    ndkVersion = rootProject.extra["ndkVersion"] as String
    val keystore = releaseSigningEnvironment["KEYSTORE_FILE"]

    defaultConfig {
        applicationId = "rs.chimera.android"
        minSdk = 23
        targetSdk = 36
        versionCode = verCode
        versionName = verName

        resValue("string", "app_name", if (keystore == null) "chimera dev" else "Chimera Lite")
        resValue("string", "app_ver", verName)
        resValue("string", "clash_core_version", clashCoreVersion)

        testInstrumentationRunner = "rs.chimera.android.ChimeraAndroidTestRunner"
        if (!splitAbiBuild) {
            ndk {
                abiFilters.addAll(enabledAbis)
            }
        }
    }

    signingConfigs {
        if (keystore == null) {
            return@signingConfigs
        }
        create("release") {
            storeFile = file(keystore)
            storePassword = env("KEYSTORE_PASSWORD")
            keyAlias = env("KEY_ALIAS")
            keyPassword = env("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (keystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            if (keystore == null) {
                applicationIdSuffix = ".dev"
            }
        }
    }

    splits {
        abi {
            isEnable = splitAbiBuild
            reset()
            include(*enabledAbis.toTypedArray())
            isUniversalApk = env("ANDROID_SPLIT_ABI_UNIVERSAL_APK") == "true"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }

    buildFeatures {
        compose = true
        dataBinding = true
        resValues = true
    }
}

kotlin {
    jvmToolchain(25)
}

ktlint {
    filter {
        exclude { element -> element.file.invariantSeparatorsPath.contains("/build/") }
    }
}

afterEvaluate {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        if (name.contains("Test", ignoreCase = true)) return@configureEach

        val variantSuffix =
            name
                .removePrefix("compile")
                .removeSuffix("Kotlin")
        val variantName = variantSuffix.replaceFirstChar { it.lowercase() }
        tasks.findByName("dataBindingGenBaseClasses$variantSuffix")?.let { dependsOn(it) }
        tasks.findByName("ksp${variantSuffix}Kotlin")?.let { dependsOn(it) }
        setSource(
            fileTree("src/main/java") { include("rs/chimera/android/**/*.kt") },
            fileTree("build/generated/ksp/$variantName/kotlin"),
            fileTree("build/generated/data_binding_base_class_source_out/$variantName/out"),
            fileTree("build/generated/ap_generated_sources/$variantName/out")
        )
    }

    tasks.named<org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask>(
        "runKtlintCheckOverMainSourceSet",
    ) {
        setSource(
            fileTree("src/main/java/rs/chimera/android") {
                include("**/*.kt")
            },
        )
    }
}
dependencies {
    implementation(project(":core"))
    implementation(files("../deps/rustls-platform-verifier-0.1.1.aar"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.compose.destinations.core)
    implementation(libs.androidx.runtime.livedata)
    implementation(libs.androidx.appcompat)
    implementation(libs.zxing.core)
    implementation(libs.quickie.bundled)
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.1")

    ksp(libs.compose.destinations.ksp)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.uiautomator)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
