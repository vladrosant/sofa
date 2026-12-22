plugins {
    id("com.android.application")
}

android {
    namespace = "com.sofa.remote"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.sofa.remote"
        minSdk = 26
        targetSdk = 37
        versionCode = 4
        versionName = "1.4"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
