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
        versionCode = 3
        versionName = "1.3"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
