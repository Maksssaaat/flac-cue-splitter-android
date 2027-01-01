plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.flaccuesplitter.flac"
    compileSdk = 35
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// Build host native library so JVM unit tests run against the real libFLAC 1.5.0 JNI code
val hostNativeBuildDir = layout.buildDirectory.dir("host-native")

val configureHostFlac by tasks.registering(Exec::class) {
    val srcDir = file("src/main/cpp")
    val buildDir = hostNativeBuildDir.get().asFile
    inputs.dir(srcDir)
    outputs.dir(buildDir)
    doFirst {
        buildDir.mkdirs()
    }
    commandLine(
        "cmake",
        "-S", srcDir.absolutePath,
        "-B", buildDir.absolutePath,
        "-DCMAKE_BUILD_TYPE=Release",
        "-DJAVA_HOME=${System.getProperty("java.home")}"
    )
}

val buildHostFlac by tasks.registering(Exec::class) {
    dependsOn(configureHostFlac)
    val buildDir = hostNativeBuildDir.get().asFile
    inputs.dir(file("src/main/cpp"))
    outputs.dir(buildDir)
    commandLine(
        "cmake",
        "--build", buildDir.absolutePath,
        "--target", "flac_cue_jni",
        "-j"
    )
}

tasks.withType<Test>().configureEach {
    dependsOn(buildHostFlac)
    systemProperty("java.library.path", hostNativeBuildDir.get().asFile.absolutePath)
}

dependencies {
    api(project(":core-cue"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
