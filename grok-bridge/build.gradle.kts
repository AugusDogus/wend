plugins { id("com.android.application") }
android {
    namespace = "dev.augie.wend.grokbridge"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.augie.wend.grokbridge"
        minSdk = 29
        targetSdk = 29
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    lint { disable += "ExpiredTargetSdkVersion" }
    // libfacerun.so is an executable (FaceMaker): installed as a file, so Grok Bot's process can run it.
    // It is built outside this repo, from Hermes; put it in facerun/<abi>/ (git-ignored) before building.
    sourceSets["main"].jniLibs.srcDir("facerun")
    packaging { jniLibs { useLegacyPackaging = true } }
}
dependencies {
    compileOnly("de.robv.android.xposed:api:82")
    testImplementation("junit:junit:4.13.2")
}
