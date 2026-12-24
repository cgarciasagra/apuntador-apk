plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "ar.apuntador.oido"
    compileSdk = 35
    defaultConfig {
        minSdk = 26; targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt(); versionName = "2.2.$versionCode"
    }
    // La clave de firma no está en el repositorio: GitHub la entrega como secreto al compilar
    val clave = System.getenv("FIRMA_CLAVE") ?: ""
    signingConfigs { create("fija") { storeFile = file(System.getenv("FIRMA_ARCHIVO") ?: "firma.keystore"); storePassword = clave; keyAlias = "punterox"; keyPassword = clave; enableV1Signing = true; enableV2Signing = true; enableV3Signing = true } }
    buildTypes {
        debug { signingConfig = signingConfigs["fija"]; ndk { abiFilters += "x86_64" } }
        release { signingConfig = signingConfigs["fija"]; isMinifyEnabled = false; ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") } }
    }
    buildFeatures { buildConfig = true }
    flavorDimensions += "modo"
    productFlavors {
        // Con servicio de accesibilidad: oye mientras la cámara graba
        create("completo") { applicationId = "ar.punterox.voz"; resValue("string", "nombre", "Punterox"); buildConfigField("boolean", "COMPLETO", "true") }
        // Sin él: se instala con menos trabas, pero la cámara puede quitarle el micrófono
        create("simple") { applicationId = "ar.punterox.simple"; resValue("string", "nombre", "Punterox simple"); buildConfigField("boolean", "COMPLETO", "false") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true; excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so") } }
    lint { checkReleaseBuilds = false }
}
dependencies {
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    testImplementation("junit:junit:4.13.2")
    implementation(files("libs/sherpa-onnx.aar"))
}
