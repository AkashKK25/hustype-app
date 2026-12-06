import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// --- Signing -------------------------------------------------------------------------------
// If the CI (or you) provide a real keystore through these environment variables it is used.
// Otherwise the shared TEST key committed in /signing is used, so that every build is signed with
// the SAME key (this is what lets new builds update the installed app in place and keep the
// downloaded models). Do NOT publish to Google Play with the test key - see README.md.
val envKeystore: String? = System.getenv("HUSHTYPE_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
val useRealKeystore = envKeystore != null && File(envKeystore).exists()

val runNumber: Int = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "app.hushtype.keyboard"
    compileSdk = 36

    defaultConfig {
        applicationId = providers.gradleProperty("hushtype.applicationId")
            .getOrElse("app.hushtype.keyboard")
        minSdk = 26
        targetSdk = 36
        versionCode = runNumber
        versionName = "1.0.$runNumber"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("hushtype") {
            if (useRealKeystore) {
                storeFile = File(envKeystore!!)
                storePassword = System.getenv("HUSHTYPE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("HUSHTYPE_KEY_ALIAS")
                keyPassword = System.getenv("HUSHTYPE_KEY_PASSWORD")
            } else {
                storeFile = rootProject.file("signing/hushtype-debug.keystore")
                storePassword = "hushtype-debug"
                keyAlias = "hushtype"
                keyPassword = "hushtype-debug"
            }
        }
    }

    // "full"    = can download models inside the app (declares the INTERNET permission).
    // "offline" = no INTERNET permission at all; models are imported from a file.
    // Both flavors share the same application id: they are the same app, not two apps.
    flavorDimensions += "distribution"
    productFlavors {
        create("full") {
            dimension = "distribution"
            buildConfigField("boolean", "DOWNLOADS_ENABLED", "true")
        }
        create("offline") {
            dimension = "distribution"
            buildConfigField("boolean", "DOWNLOADS_ENABLED", "false")
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("hushtype")
        }
        release {
            signingConfig = signingConfigs.getByName("hushtype")
            // R8 is off by default because it cannot be tested from CI alone; enable with
            // -Phushtype.minify=true once you have tested a minified build on your phone.
            isMinifyEnabled = providers.gradleProperty("hushtype.minify").orNull == "true"
            isShrinkResources = isMinifyEnabled
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // One APK per CPU architecture (small downloads) plus a universal APK that runs everywhere.
    // App Bundles (.aab) ignore this block and are split by Google Play automatically.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES", "/META-INF/LICENSE*", "/META-INF/NOTICE*")
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Native speech engine (sherpa-onnx). The AAR is downloaded by CI into app/libs/.
    implementation(fileTree("libs") { include("*.aar") })

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.preference.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.material)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.commons.compress)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.junit)
}
