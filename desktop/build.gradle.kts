import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.jna)
    implementation(libs.jna.platform)
    implementation(libs.sqlite.jdbc)
    implementation(libs.org.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}

val resolvedDesktopVersion = providers.gradleProperty("appVersionName")
    .orElse(providers.gradleProperty("desktopVersionName"))
    .orElse("1.2.1")
    .get()

tasks.named<ProcessResources>("processResources") {
    val versionProp = resolvedDesktopVersion
    inputs.property("appVersionName", versionProp)
    doLast {
        val target = destinationDir.resolve("version.properties")
        target.writeText("appVersionName=$versionProp\n")
    }
}

compose.desktop {
    application {
        mainClass = "com.example.audiobookstreamer.desktop.MainKt"

        jvmArgs += listOf(
            "-Dfile.encoding=UTF-8",
            "-Dsun.java2d.dpiaware=true"
        )

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Audiobook Streamer"
            packageVersion = resolvedDesktopVersion
            description = "DRM-free WebDAV Audiobook Streaming Player"
            vendor = "Audiobook Streamer"

            modules(
                "java.sql",
                "java.xml",
                "java.naming",
                "java.desktop",
                "jdk.crypto.ec"
            )

            appResourcesRootDir.set(project.layout.projectDirectory.dir("native"))

            windows {
                menuGroup = "Audiobook Streamer"
                shortcut = true
                perUserInstall = false
                upgradeUuid = "9d4c2718-3b7f-4a4c-a64f-6b6f1745d89e"
            }
        }
    }
}
