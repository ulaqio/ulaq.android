plugins {
  id("com.android.library") version "8.7.3"
  id("org.jetbrains.kotlin.android") version "2.1.0"
  id("maven-publish")
  id("signing")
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

  publishing {
    singleVariant("release") {
      withSourcesJar()
      withJavadocJar()
    }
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
}

afterEvaluate {
  publishing {
    publications {
      create<MavenPublication>("release") {
        from(components["release"])
        groupId = "io.ulaq"
        artifactId = "ulaq-android"
        version = project.version.toString()

        pom {
          name.set("Ulaq Android SDK")
          description.set("Official Ulaq Android SDK — device registration, userId fan-out, and HMAC-signed delivery/open receipts for Firebase push notifications.")
          url.set("https://ulaq.io")

          licenses {
            license {
              name.set("MIT License")
              url.set("https://opensource.org/licenses/MIT")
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
    }
  }

  signing {
    val signingKey = findProperty("signingInMemoryKey") as String? ?: System.getenv("ORG_GRADLE_PROJECT_signingInMemoryKey")
    val signingPassword = findProperty("signingInMemoryKeyPassword") as String? ?: System.getenv("ORG_GRADLE_PROJECT_signingInMemoryKeyPassword")
    if (!signingKey.isNullOrBlank()) {
      useInMemoryPgpKeys(signingKey, signingPassword.orEmpty())
      sign(publishing.publications["release"])
    }
  }
}
