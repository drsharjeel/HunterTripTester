plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.huntertrip.tester"
    compileSdk = 35
    defaultConfig { applicationId = "com.huntertrip.tester"; minSdk = 23; targetSdk = 35; versionCode = 5; versionName = "0.4.0" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
