plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The store key and its passwords live outside the repository, in ~/.gradle/gradle.properties (CRUX_*).
fun secret(name: String) = project.findProperty("CRUX_$name")?.toString()
val canSign = secret("STORE_FILE")?.let { file(it).exists() } == true

android {
    namespace = "com.agmonp.crux"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.agmonp.crux"
        minSdk = 28 // MediaPipe 1.3.0 and later need Android 9
        targetSdk = 36
        versionCode = 5
        versionName = "0.2.0"
        ndk { abiFilters += "arm64-v8a" } // the pose library has no other; Google's emulator images translate it
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The desktop version's own pose models (see setup_model.py).
    sourceSets["main"].assets.srcDirs("../../models")
    sourceSets["androidTest"].assets.srcDirs(layout.buildDirectory.dir("clips"), "../core/src/test/resources")
    androidResources {
        noCompress += "task"
        // Only the speed test uses the light model.
        if (project.hasProperty("phoneOnly") || gradle.startParameter.taskNames.any { "Release" in it }) ignoreAssetsPattern = "*lite.task"
    }

    signingConfigs {
        if (canSign) create("store") {
            storeFile = file(secret("STORE_FILE")!!)
            storePassword = secret("STORE_PASSWORD")
            keyAlias = secret("KEY_ALIAS")
            keyPassword = secret("KEY_PASSWORD")
        }
    }

    buildTypes {
        all { buildConfigField("boolean", "TEST_BUILD", "true") } // shows how long the phone took
        release {
            buildConfigField("boolean", "TEST_BUILD", "false")
            if (canSign) signingConfig = signingConfigs.getByName("store")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Shrunk like the store build, signed for handing out by hand.
        create("preview") {
            initWith(getByName("release"))
            buildConfigField("boolean", "TEST_BUILD", "true")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    // A package handed over by hand is compressed; Play does that by itself.
    if (project.hasProperty("phoneOnly")) packaging { jniLibs.useLegacyPackaging = true; dex.useLegacyPackaging = true }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":core"))
    // Not newer: from 0.10.29 the library holds SME2 instructions, and phones whose chip has SME without
    // SME2 (Snapdragon 8 Elite Gen 5) are reported to die on them. tools/check_sme.py checks a package.
    implementation("com.google.mediapipe:tasks-vision:0.10.26")

    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-transformer:1.8.0")
    implementation("androidx.media3:media3-effect:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}

// setup_samples.py downloads these MIT-licensed clips. Only the tests use them.
val testClips by tasks.registering(Copy::class) {
    from("../../samples") { rename("(.*)-input.mp4", "$1.mp4") }
    into(layout.buildDirectory.dir("clips"))
}
tasks.named("preBuild") { dependsOn(testClips) }
