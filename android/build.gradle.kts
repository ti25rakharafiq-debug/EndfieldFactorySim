plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val gdxVersion = "1.12.1"

val natives by configurations.creating

android {
    namespace = "com.factorysim.endfield"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.factorysim.endfield"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        getByName("debug") {
        }
    }

    buildTypes {
        getByName("debug") {
            isDebuggable = true
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDirs("src/main/jniLibs")
            assets.srcDirs("assets", "src/main/assets")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf("**/libgdx.so")
        }
        resources {
            excludes += listOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES")
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("io.github.mgsx-dev.gdx-gltf:core:2.2.1")
    implementation("com.badlogicgames.gdx:gdx-freetype:$gdxVersion")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("com.badlogicgames.gdx:gdx:$gdxVersion")
    implementation("com.badlogicgames.gdx:gdx-backend-android:$gdxVersion")

    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-arm64-v8a")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-arm64-v8a")
    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-armeabi-v7a")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-armeabi-v7a")
}

val copyAndroidNatives by tasks.registering {
    group = "build"
    description = "Extracts LibGDX native .so libraries into src/main/jniLibs."
    val jniDir = layout.projectDirectory.dir("src/main/jniLibs")
    doFirst {
        jniDir.asFile.mkdirs()
        natives.files.forEach { jar ->
            val abi = when {
                jar.name.endsWith("natives-arm64-v8a.jar") -> "arm64-v8a"
                jar.name.endsWith("natives-armeabi-v7a.jar") -> "armeabi-v7a"
                else -> null
            }
            if (abi != null) {
                val outDir = jniDir.dir(abi).asFile
                outDir.mkdirs()
                copy {
                    from(zipTree(jar))
                    into(outDir)
                    include("*.so")
                }
            }
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(copyAndroidNatives)
}
