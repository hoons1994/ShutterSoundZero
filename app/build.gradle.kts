import com.android.build.api.variant.HostTestBuilder
import java.io.FileInputStream
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

val localProperties = Properties().apply {
    val localFile = rootProject.file("local.properties")
    if (localFile.exists()) {
        FileInputStream(localFile).use { load(it) }
    }
}

android {
    namespace = "io.github.hoons1994.shuttersoundzero"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    ndkVersion = "27.1.12297006"
    // Keep the in-app language choices available offline in bundle installations too.
    bundle.language.enableSplit = false
    defaultConfig {
        applicationId = "io.github.hoons1994.shuttersoundzero"
        minSdk = 30
        targetSdk = 37
        versionCode = 185
        versionName = "1.6.14"
        testInstrumentationRunner = "io.github.hoons1994.shuttersoundzero.testing.DisposableAndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val storeFilePath = System.getenv("RELEASE_STORE_FILE")
                ?: localProperties.getProperty("RELEASE_STORE_FILE")
                ?: "../release.jks"
            val storeFileObj = file(storeFilePath)
            if (storeFileObj.exists()) {
                storeFile = storeFileObj
                storePassword = System.getenv("RELEASE_STORE_PASSWORD")
                    ?: localProperties.getProperty("RELEASE_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                    ?: localProperties.getProperty("RELEASE_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
                    ?: localProperties.getProperty("RELEASE_KEY_PASSWORD") ?: ""
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            versionNameSuffix = "-debug"
        }
        create("debugSideBySide") {
            // Keep the normal debug ID unchanged for existing tests. Only this build can coexist with release.
            initWith(getByName("debug"))
            applicationIdSuffix = ".debug"
            matchingFallbacks += "debug"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      buildConfig = false
      shaders = false
    }

    sourceSets {
        getByName("test").java.srcDir("src/testSafety/java")
        getByName("androidTest").java.srcDir("src/testSafety/java")
    }

    packaging {
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1,LICENSE.md}"
      }
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("debugSideBySide")) { variant ->
        variant.hostTests.getValue(HostTestBuilder.UNIT_TEST_TYPE).enable = true
    }

    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set(
                output.versionName.map { versionName ->
                    "ShutterSoundZero_v${versionName}_${variant.name}.apk"
                }
            )
        }
    }
}

kotlin {
    jvmToolchain(17)
}

// Release validation reruns test actions; dependency/compiler caches remain usable.
tasks.withType<Test>().configureEach {
    if (providers.gradleProperty("releaseValidation").orNull == "true") {
        outputs.upToDateWhen { false }
    }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.work.runtime)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Standalone ADB & Wireless Pairing (100% On-Device)
  implementation(libs.libadb.android) {
    exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
    // Build the pinned, ownership-corrected SPAKE2 JNI implementation from source.
    exclude(group = "com.github.MuntashirAkon.spake2-java", module = "spake2-android")
  }
  implementation(libs.bouncycastle.bcpkix)
  implementation(libs.conscrypt.android)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.core)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  // Android provides org.json at runtime; local parser tests need its JVM implementation.
  testImplementation(libs.json.test)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}
