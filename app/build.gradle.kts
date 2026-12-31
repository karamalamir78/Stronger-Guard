plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.strongerguard.app"
    compileSdk = 35
    defaultConfig { applicationId = "com.strongerguard.app"; minSdk = 28; targetSdk = 35; versionCode = 1; versionName = "0.1" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += "META-INF/versions/**" }
}
dependencies {
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    testImplementation("junit:junit:4.13.2")
}
