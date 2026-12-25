plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.xiaoan.v2"
    compileSdk = 35
    sourceSets["main"].assets.srcDir(rootProject.file("speech/assets"))

    defaultConfig {
        applicationId = "com.xiaoan.v2"
        minSdk = 24
        targetSdk = 35
        versionCode = 33
        versionName = "A-r24"
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    val demoFields = listOf("DEMO_SERVER", "DEMO_ELDER", "DEMO_FAMILY")
    buildTypes {
        debug {
            val demo = demoFields.associateWith {
                providers.environmentVariable("XIAOAN_$it").orNull.orEmpty()
            }
            require(demo.values.all { it.isBlank() } || (
                demo.getValue("DEMO_SERVER").matches(Regex("""https?://[a-zA-Z0-9.-]+:[0-9]+""")) &&
                demoFields.drop(1).all { demo.getValue(it).matches(Regex("[a-zA-Z0-9_-]{20,}")) } &&
                demo.getValue("DEMO_ELDER") != demo.getValue("DEMO_FAMILY")))
            demo.forEach { (name, value) -> buildConfigField("String", name, "\"$value\"") }
            val key = providers.environmentVariable("XIAOAN_PRIVATE_DEMO_KEY").orNull.orEmpty()
            require(key.isEmpty() || key.matches(Regex("sk-[A-Za-z0-9_-]+")))
            buildConfigField("String", "CUSTOM_KEY", "\"$key\"")
        }
        release {
            demoFields.forEach { buildConfigField("String", it, "\"\"") }
            buildConfigField("String", "CUSTOM_KEY", "\"\"")
            isMinifyEnabled = false
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(files(rootProject.file("speech/vosk.aar"), rootProject.file("speech/jna.aar")))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}



