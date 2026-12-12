import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.io.StringReader
import java.time.Duration
import java.util.Properties
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
  alias(libs.plugins.detekt)
  jacoco
}

val versionPropsText = providers.fileContents(
  rootProject.layout.projectDirectory.file("version.properties")
).asText.orNull.orEmpty()
val versionProps = Properties().apply {
  if (versionPropsText.isNotEmpty()) {
    load(StringReader(versionPropsText))
  }
}
val appVersionName = providers.gradleProperty("versionName").orNull
  ?.trim()?.takeIf { it.isNotEmpty() }
  ?: versionProps.getProperty("VERSION_NAME")?.trim()
  ?: "1.0.0"
val appVersionCode = providers.gradleProperty("versionCode").orNull
  ?.trim()?.toIntOrNull()
  ?: versionProps.getProperty("VERSION_CODE")?.trim()?.toIntOrNull()
  ?: 1

val keystorePropsText = providers.fileContents(
  rootProject.layout.projectDirectory.file("keystore.properties")
).asText.orNull.orEmpty()
val keystoreProps = Properties().apply {
  if (keystorePropsText.isNotEmpty()) {
    load(StringReader(keystorePropsText))
  }
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.traisms.app"
    minSdk = 24
    targetSdk = 36
    versionCode = appVersionCode
    versionName = appVersionName

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  androidResources {
    noCompress += listOf("tflite", "lite")
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = providers.gradleProperty("releaseKeystorePath").orNull
        ?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv("KEYSTORE_PATH")?.trim()?.takeIf { it.isNotEmpty() }
        ?: keystoreProps.getProperty("storeFile")?.trim()?.takeIf { it.isNotEmpty() }
        ?: "${rootDir}/my-upload-key.jks"
      storeFile = rootProject.file(keystorePath)
      storePassword = providers.gradleProperty("releaseStorePassword").orNull
        ?.takeIf { it.isNotEmpty() }
        ?: System.getenv("STORE_PASSWORD")?.takeIf { it.isNotEmpty() }
        ?: System.getenv("RELEASE_KEYSTORE_PASSWORD")?.takeIf { it.isNotEmpty() }
        ?: keystoreProps.getProperty("storePassword")?.takeIf { it.isNotEmpty() }
      keyAlias = providers.gradleProperty("releaseKeyAlias").orNull
        ?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv("KEY_ALIAS")?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv("RELEASE_KEY_ALIAS")?.trim()?.takeIf { it.isNotEmpty() }
        ?: keystoreProps.getProperty("keyAlias")?.trim()?.takeIf { it.isNotEmpty() }
        ?: "upload"
      keyPassword = providers.gradleProperty("releaseKeyPassword").orNull
        ?.takeIf { it.isNotEmpty() }
        ?: System.getenv("KEY_PASSWORD")?.takeIf { it.isNotEmpty() }
        ?: System.getenv("RELEASE_KEY_PASSWORD")?.takeIf { it.isNotEmpty() }
        ?: keystoreProps.getProperty("keyPassword")?.takeIf { it.isNotEmpty() }
      enableV1Signing = true
      enableV2Signing = true
      enableV3Signing = true
      enableV4Signing = false // V4 writes standalone .apk.idsig for ADB incremental only; sideloading uses v1/v2/v3.
    }
    create("debugConfig") {
      storeFile = rootProject.file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
      enableV1Signing = true
      enableV2Signing = true
      enableV3Signing = true
      enableV4Signing = false
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      // R8 is off again: the first R8-optimized build (v1.0.98) wouldn't install on the owner's phone. The
      // conservative R8 rules stay in proguard-rules.pro for when it's re-enabled after finding out why.
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        it.maxHeapSize = "3g"
        it.systemProperty("roborazzi.test.record", (project.findProperty("roborazzi.test.record") ?: "false").toString())
        it.systemProperty("roborazzi.test.verify", (project.findProperty("roborazzi.test.verify") ?: "true").toString())
        it.extensions.configure(JacocoTaskExtension::class.java) {
          isIncludeNoLocationClasses = true
          excludes = listOf("jdk.internal.*")
        }
        // A hung test should fail the build, not stall CI for hours.
        it.timeout.set(Duration.ofMinutes(25))
        it.testLogging {
          // On CI, log each test as it starts so a stall names the test that hung.
          if (System.getenv("CI") != null) events("started", "failed") else events("failed")
          exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
          showCauses = true
          showStackTraces = true
        }
      }
    }
  }
  sourceSets {
    getByName("test").assets.directories.add("$projectDir/schemas")
    getByName("androidTest").assets.directories.add("$projectDir/schemas")
  }
  lint {
    abortOnError = true
    warningsAsErrors = false
    checkReleaseBuilds = true
    disable += listOf(
      "GradleDependency",
      "NewerVersionAvailable",
      "AndroidGradlePluginVersion",
      "ObsoleteLintCustomCheck"
    )
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

detekt {
  buildUponDefaultConfig = true
  parallel = true
  config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
  baseline.set(file("$rootDir/config/detekt/baseline.xml"))
}

jacoco {
  toolVersion = "0.8.12"
}

tasks.register<JacocoReport>("jacocoTestDebugUnitTestReport") {
  dependsOn("testDebugUnitTest")
  group = "verification"
  description = "Generates HTML and XML JaCoCo code coverage reports for local debug unit & Robolectric tests."

  val classExcludes = listOf(
    "**/R.class",
    "**/R$*.class",
    "**/BuildConfig.*",
    "**/Manifest*.*",
    "**/*Test*.*",
    "android/**/*.*",
    "**/*_Impl*.*",
    "**/*\$\$serializer.class",
    "**/ComposableSingletons*.*"
  )

  val kotlinDebugClasses = fileTree(layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes")) {
    exclude(classExcludes)
  }
  val javaDebugClasses = fileTree(layout.buildDirectory.dir("intermediates/javac/debug/compileDebugJavaWithJavac/classes")) {
    exclude(classExcludes)
  }

  classDirectories.setFrom(files(kotlinDebugClasses, javaDebugClasses))
  sourceDirectories.setFrom(files("src/main/java", "src/main/kotlin"))
  executionData.setFrom(
    fileTree(layout.buildDirectory) {
      include(
        "jacoco/testDebugUnitTest.exec",
        "outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec"
      )
    }
  )

  reports {
    xml.required.set(true)
    html.required.set(true)
    csv.required.set(false)
  }
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // Offline QR code generation ("Show as QR"); Apache-2.0, notice in assets/licenses.
  implementation(libs.zxing.core)
  implementation(libs.androidx.datastore)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.sqlite.ktx)
  implementation(libs.sqlcipher.android)
  implementation(libs.tink.android)
  implementation(libs.androidx.work.runtime.ktx)
  // implementation(libs.androidx.biometric)
  implementation(libs.litert)
  implementation(libs.kotlinx.serialization.json)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // implementation(libs.firebase.firestore)
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  // implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.turbine)
  testImplementation(libs.androidx.work.testing)
  testImplementation(libs.androidx.room.testing)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  androidTestImplementation(libs.androidx.room.testing)
  androidTestImplementation(libs.androidx.uiautomator)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  debugImplementation(libs.leakcanary.android)
  detektPlugins(libs.compose.rules.detekt)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
