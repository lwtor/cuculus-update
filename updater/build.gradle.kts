import org.gradle.plugins.signing.SigningExtension

plugins {
    id("com.android.library")
    id("com.vanniktech.maven.publish")
}

android {
    namespace = "dev.cuculus.update"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // okhttp and coroutines leak into the public API (OkHttpClient in `Updater.create`,
    // Flow/StateFlow on `UpdateGateway` and `Updater.status`), so consumers must see them.
    api(libs.okhttp)
    api(libs.kotlinx.coroutines.core)

    // FileProvider exposes the downloaded APK to the system installer.
    implementation(libs.androidx.core.ktx)
    // The download runs as a WorkManager worker so it survives the process and the device's own
    // constraints.
    implementation(libs.androidx.work.runtime.ktx)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // android.jar only carries org.json stubs.
    testImplementation(libs.json)
}

// Publishing is handled by com.vanniktech.maven.publish, which detects AGP automatically and
// wires the "release" component plus sources/javadoc jars. Central Portal credentials and the
// in-memory GPG key are supplied via ORG_GRADLE_PROJECT_* environment variables; never commit them.
mavenPublishing {
    coordinates(
        "io.github.lwtor",
        "cuculus-update",
        providers.gradleProperty("updaterSdkVersion").getOrElse("1.0.0"),
    )

    publishToMavenCentral()

    signAllPublications()

    pom {
        name.set("cuculus-update")
        description.set("App self-update through GitHub Releases - the update member of the Cuculus toolkit series")
        inceptionYear.set("2026")
        url.set("https://github.com/lwtor/cuculus-update")

        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
            }
        }

        developers {
            developer {
                id.set("lwtor")
                name.set("lwtor")
                url.set("https://github.com/lwtor")
            }
        }

        scm {
            url.set("https://github.com/lwtor/cuculus-update")
            connection.set("scm:git:git://github.com/lwtor/cuculus-update.git")
            developerConnection.set("scm:git:ssh://git@github.com/lwtor/cuculus-update.git")
        }
    }
}

// Keep the documented local publishing drill usable without a GPG key: signing becomes mandatory
// only once ORG_GRADLE_PROJECT_signingInMemoryKey (or a Gradle signing.keyId) is supplied.
// Maven Central rejects unsigned deployments at validation, so a real release cannot silently slip through.
configure<SigningExtension> {
    isRequired = providers.gradleProperty("signingInMemoryKey").isPresent ||
        providers.gradleProperty("signing.keyId").isPresent
}
