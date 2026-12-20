import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// Подпись release: keystore.properties (локально, вне git) либо переменные окружения CI.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}

fun signingValue(key: String, env: String): String? =
    keystoreProps.getProperty(key) ?: providers.environmentVariable(env).orNull

val releaseStoreFile = signingValue("storeFile", "FREETURN_KEYSTORE_FILE")

// Версия задаётся CI: -PversionName=1.2.3 [-PversionCode=N]; локально берутся значения по умолчанию.
val appVersionName: String = providers.gradleProperty("versionName").getOrElse("1.0.0")
val appVersionCode: Int = providers.gradleProperty("versionCode").map(String::toInt).orElse(
    appVersionName.split(".", "-").take(3).let { p ->
        val n = p.map { it.toIntOrNull() ?: 0 } + listOf(0, 0, 0)
        n[0] * 10000 + n[1] * 100 + n[2]
    }
).get()

android {
    namespace = "dev.freeturn.client"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.freeturn.client"
        // gomobile собирает ядро с -androidapi 24.
        minSdk = 24
        targetSdk = 36
        versionName = appVersionName
        versionCode = appVersionCode
        // Репозиторий релизов (owner/repo), откуда установщик скачивает серверный бинарник; CI передаёт свой.
        val releaseRepo = providers.gradleProperty("releaseRepo").getOrElse("")
        buildConfigField("String", "RELEASE_REPO", "\"$releaseRepo\"")
    }

    splits {
        abi {
            isEnable = true
            reset()
            // Ровно те ABI, под которые собирается ядро.
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    packaging {
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        jniLibs {
            // libgojni.so выровнена по 16 КБ: на части прошивок Android 12 линкер не применяет релокации
            // при mmap прямо из APK (SIGSEGV в Java_go_Seq_init). Распаковка на диск это обходит.
            useLegacyPackaging = true
        }
    }

    androidResources {
        localeFilters += listOf("ru", "en")
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        resValues = true
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = signingValue("storePassword", "FREETURN_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "FREETURN_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "FREETURN_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            resValue("string", "app_name", "FreeTurn Debug")
        }
        release {
            resValue("string", "app_name", "FreeTurn")
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // java.time в моделях и клиентах администрирования на minSdk 24.
        isCoreLibraryDesugaringEnabled = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Только для локальных сборок: -PfreeturnSkipAarCheck=true отключает проверку метаданных AAR.
if (providers.gradleProperty("freeturnSkipAarCheck").map(String::toBoolean).getOrElse(false)) {
    tasks.matching { it.name.startsWith("check") && it.name.endsWith("AarMetadata") }.configureEach {
        enabled = false
    }
}

// Единственный источник установщика сервера - ../core/scripts/install.sh; в приложение он попадает как asset.
// Если рядом нет каталога core (сборка только папки android), используется закоммиченная копия.
val installerScript = layout.projectDirectory.file("../../core/scripts/install.sh")
val syncInstallerScript = tasks.register<Copy>("syncInstallerScript") {
    from(installerScript)
    into(layout.projectDirectory.dir("src/main/assets"))
    rename { "freeturn-install.sh" }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(syncInstallerScript)
}

// REST-тесты поднимают com.sun.net.httpserver (модуль jdk.httpserver), которого нет в classpath
// Android-тестов (android.jar его скрывает). Они проверяются на чистой JVM, в Gradle-сборку не входят.
tasks.withType<JavaCompile>().configureEach {
    if (name.endsWith("UnitTestJavaWithJavac")) {
        exclude("**/RestAdminClientTest.java", "**/RestAdminClientTlsTest.java")
    }
}

// Ядро - предсобранный AAR (gomobile bind из ../core). Без него нет смысла начинать сборку.
val coreAar = layout.projectDirectory.file("libs/freeturn.aar")
tasks.matching { it.name == "preBuild" }.configureEach {
    doFirst {
        if (!coreAar.asFile.isFile) {
            throw GradleException(
                "Нет app/libs/freeturn.aar (ядро). Соберите его: `task build:android` в ../core " +
                    "(gomobile bind) либо скачайте артефакт android-aar из GitHub Actions / релиза и положите в app/libs."
            )
        }
    }
}

dependencies {
    implementation(":freeturn@aar")

    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.livedata)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.webkit)
    implementation(libs.material)
    implementation(libs.jsch)
    implementation(libs.bouncycastle)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
