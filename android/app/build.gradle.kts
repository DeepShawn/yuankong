import java.util.Properties
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

abstract class BuildLiquidUiAssets : Exec() {
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
}

val liquidUi = rootProject.layout.projectDirectory.dir("liquid-ui")
val npm = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
    listOf("cmd", "/d", "/c", "npm.cmd")
} else {
    listOf("npm")
}
val installLiquidUi = tasks.register<Exec>("installLiquidUi") {
    workingDir(liquidUi)
    inputs.files(liquidUi.file("package.json"), liquidUi.file("package-lock.json"))
    outputs.dir(liquidUi.dir("node_modules"))
    commandLine(npm + listOf("ci", "--ignore-scripts", "--no-audit", "--no-fund"))
}
val buildLiquidUi = tasks.register<BuildLiquidUiAssets>("buildLiquidUi") {
    dependsOn(installLiquidUi)
    workingDir(liquidUi)
    inputs.files(liquidUi.file("package-lock.json"), liquidUi.file("build.mjs"))
    inputs.dir(liquidUi.dir("src"))
    commandLine(npm + listOf("run", "build", "--"))
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(outputDirectory.dir("liquid-ui").get().asFile.absolutePath)
    })
}

android {
    namespace = "com.aicode.lancmd"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "com.aicode.lancmd"
        minSdk = 24
        targetSdk = 36
        versionCode = 95
        versionName = "4.6.2"

        ndk {
            // 目标机型为 arm64-v8a；当前无 JNI 代码，APK 在任意 ABI 上都能装
            abiFilters += listOf("arm64-v8a")
        }
    }

    flavorDimensions += "ui"
    productFlavors {
        create("tessera") {
            dimension = "ui"
        }
        create("miuix") {
            dimension = "ui"
            applicationIdSuffix = ".miuix"
        }
        create("liquid") {
            dimension = "ui"
            applicationIdSuffix = ".liquid"
        }
    }

    // LiquidUI reuses the Tessera workspace. Miuix owns its entire UI and resources.
    for (flavor in listOf("tessera", "liquid")) {
        sourceSets.getByName(flavor).apply {
            kotlin.directories.add("src/classic/java")
            res.directories.add("src/classic/res")
        }
        sourceSets.getByName("test" + flavor.replaceFirstChar { it.uppercase() })
            .kotlin.directories.add("src/testClassic/java")
    }

    signingConfigs {
        create("release") {
            if (keystorePropsFile.exists()) {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (keystorePropsFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // 逐个打印测试的开始与结果：界面迁移期间，一旦某个页面的布局测量
            // 不收敛，测试进程会挂住而不是失败，日志里最后一个 STARTED 就是它。
            all {
                it.testLogging {
                    events("started", "passed", "failed", "skipped")
                    showStandardStreams = false
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }
}

androidComponents {
    onVariants(selector().withFlavor("ui" to "liquid")) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(buildLiquidUi, BuildLiquidUiAssets::outputDirectory)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    for (flavor in listOf("tessera", "liquid")) {
        add("${flavor}Implementation", project(":tessera"))
        add("${flavor}Implementation", "com.google.android.material:material:1.12.0")
        add("${flavor}Implementation", "androidx.recyclerview:recyclerview:1.3.2")
        add("${flavor}Implementation", "androidx.constraintlayout:constraintlayout:2.1.4")
    }
    implementation("androidx.core:core-ktx:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    val miuixVersion = "0.9.5-rc08"
    add("miuixImplementation", "androidx.activity:activity-compose:1.13.1")
    for (module in listOf("ui", "glass", "preference", "icons-symbol")) {
        add("miuixImplementation", "top.yukonga.miuix.kmp:miuix-$module-android:$miuixVersion")
    }
    implementation("androidx.compose.foundation:foundation:1.10.3")
    implementation("androidx.compose.ui:ui:1.10.3")
    implementation("androidx.compose.ui:ui-text:1.10.3")
    implementation("androidx.compose.animation:animation:1.10.3")
    implementation("androidx.compose.runtime:runtime:1.10.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.10.3")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.10.3")
    // Robolectric 自带 conscrypt，而它只打包 linux-x86_64 的 .so，
    // 在 aarch64 上会 UnsatisfiedLinkError。排除后用 JDK 自带 SSL 实现。
    testImplementation("org.robolectric:robolectric:4.13") {
        exclude(group = "org.conscrypt", module = "conscrypt-openjdk-uber")
    }
    testImplementation("androidx.test:core:1.5.0")
    testImplementation("androidx.test.ext:junit:1.1.5")

    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
}
