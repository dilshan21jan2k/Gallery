import com.android.tools.profgen.ArtProfile
import com.android.tools.profgen.ArtProfileSerializer
import com.android.tools.profgen.MetadataVersion
import com.android.tools.profgen.save
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}
// What is never in the repository: the key that signs Gallery, and its password. Without them everything can still be built and tested,
// but not installed over the Gallery that is on the phone.
val own = Properties().also { p -> rootProject.file("keystore/own.properties").takeIf { it.exists() }?.inputStream()?.use { p.load(it) } }
android {
    namespace = "com.surge.gallery"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.surge.gallery"
        minSdk = 31
        targetSdk = 36
        versionCode = 25
        versionName = "1.0.22"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // another server for trying things out: -Ptiles=http://10.0.2.2:8000
        buildConfigField("String", "TILES", "\"${providers.gradleProperty("tiles").getOrElse("https://tiles.openfreemap.org")}\"")
        // a test phone without its own processor is many times slower, and must not run into the time limits at the start
        buildConfigField("int", "SLOW", if (providers.gradleProperty("emulator").isPresent) "20" else "1")
        // the phones of the last years are all arm64; the emulator needs the other one
        ndk { abiFilters += listOf("arm64-v8a") + if (providers.gradleProperty("emulator").isPresent) listOf("x86_64") else emptyList() }
    }
    signingConfigs {
        if (own.containsKey("storePassword")) create("own") {
            storeFile = rootProject.file("keystore/gallery.keystore")
            storePassword = own.getProperty("storePassword")
            keyAlias = "gallery"
            keyPassword = own.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("own")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug { signingConfigs.findByName("own")?.let { signingConfig = it } }
    }
    buildFeatures { buildConfig = true }
    androidResources { localeFilters += "en" }
    packaging {
        // packed inside the APK, so it stays small to send
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf("META-INF/*.version", "META-INF/**/LICENSE*", "DebugProbesKt.bin", "kotlin/**")
    }
    testOptions { unitTests.isIncludeAndroidResources = true; unitTests.all { it.maxParallelForks = 3 } }
}
/**
 * Puts the list of what to compile where Android 15 and later look for it while they install an app from a file. Without it such an app starts out
 * uncompiled and stutters until the phone gets around to it, some night on the charger.
 */
abstract class InstallProfile : DefaultTask() {
    @get:InputFile abstract val list: RegularFileProperty
    @get:InputFile abstract val more: RegularFileProperty
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun run() {
        val whole = ArtProfile(list.get().asFile)!!.addMetadata(ArtProfile(more.get().asFile)!!, MetadataVersion.V_002)
        whole.save(out.get().file("art-profile/baseline.prof").asFile.apply { parentFile.mkdirs() }, ArtProfileSerializer.V0_1_5_S)
    }
}
androidComponents {
    onVariants(selector().withBuildType("release")) { v ->
        val made = layout.buildDirectory.dir("intermediates")
        val profile = tasks.register<InstallProfile>("installProfile") {
            dependsOn("compileReleaseArtProfile")
            list.set(made.map { it.file("binary_art_profile/release/compileReleaseArtProfile/baseline.prof") })
            more.set(made.map { it.file("binary_art_profile_metadata/release/compileReleaseArtProfile/baseline.profm") })
        }
        v.sources.assets?.addGeneratedSourceDirectory(profile, InstallProfile::out)
    }
}
kotlin { compilerOptions { optIn.addAll("androidx.compose.material3.ExperimentalMaterial3Api", "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi", "androidx.compose.foundation.ExperimentalFoundationApi") } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("org.maplibre.gl:android-sdk-opengl:13.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.crypto.tink:tink-android:1.24.0")
    implementation("com.caverock:androidsvg-aar:1.4")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("com.google.ai.edge.litert:litert:1.4.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
