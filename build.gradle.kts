import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import com.vanniktech.maven.publish.SonatypeHost

plugins {
  id("com.android.library") version "8.7.3"
  id("org.jetbrains.kotlin.android") version "2.1.0"
  id("com.vanniktech.maven.publish") version "0.31.0"
}

group = "io.ulaq"
version = file("VERSION").takeIf { it.exists() }?.readText()?.trim() ?: "1.0.0"

android {
  namespace = "io.ulaq.sdk"
  compileSdk = 35

  defaultConfig {
    minSdk = 24
    consumerProguardFiles("consumer-rules.pro")
    buildConfigField("String", "SDK_VERSION", "\"$version\"")
  }

  buildFeatures {
    buildConfig = true
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin {
  compilerOptions {
    jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
  }
}

dependencies {
  implementation("com.google.firebase:firebase-messaging:24.1.0")
  testImplementation("junit:junit:4.13.2")
  testImplementation("org.json:json:20240303")
}

mavenPublishing {
  configure(
    AndroidSingleVariantLibrary(
      variant = "release",
      sourcesJar = true,
      publishJavadocJar = true,
    ),
  )

  publishToMavenCentral(SonatypeHost.CENTRAL_PORTAL, automaticRelease = true)

  val hasSigningKey =
    (findProperty("signingInMemoryKey") as String?)?.isNotBlank() == true ||
      !System.getenv("ORG_GRADLE_PROJECT_signingInMemoryKey").isNullOrBlank()
  if (hasSigningKey) {
    signAllPublications()
  }

  coordinates("io.ulaq", "ulaq-android", project.version.toString())

  pom {
    name.set("Ulaq Android SDK")
    description.set(
      "Official Ulaq Android SDK — device registration, userId fan-out, and HMAC-signed delivery/open receipts for Firebase push notifications.",
    )
    inceptionYear.set("2026")
    url.set("https://ulaq.io")

    licenses {
      license {
        name.set("MIT License")
        url.set("https://opensource.org/licenses/MIT")
        distribution.set("https://opensource.org/licenses/MIT")
      }
    }

    developers {
      developer {
        id.set("ulaq")
        name.set("Ulaq")
        email.set("dev@ulaq.io")
        organization.set("Ulaq")
        organizationUrl.set("https://ulaq.io")
      }
    }

    scm {
      connection.set("scm:git:git://github.com/ulaqio/ulaq.android.git")
      developerConnection.set("scm:git:ssh://github.com/ulaqio/ulaq.android.git")
      url.set("https://github.com/ulaqio/ulaq.android")
    }
  }
}
