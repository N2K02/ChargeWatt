plugins { id("com.android.application") }
android {
    namespace = "dev.n2k02.chargewatt.nativeverify"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "dev.n2k02.chargewatt.nativeverify"
        minSdk = 35
        targetSdk = 35
        versionCode = 1
        versionName = "1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
