plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)

}

android {
    namespace = "com.smnexstudio.panelglass.core.data"
    compileSdk = 35
    defaultConfig {
        minSdk = 31
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The GitHub repository in-app updates come from (`owner/name`): `-PupdateRepo=…`, so a fork's own releases
        // update its builds. Release builds pass the repository they are built in.
        // Default: the repository these builds come from. It used to default to `smnexstudio/Panelglass`, the project
        // this app grew out of, so a build made without the property asked that repository for its updates.
        val updateRepo = providers.gradleProperty("updateRepo").getOrElse("MarwanTaha-0/Panelglass")
        require(Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+").matches(updateRepo)) { "updateRepo must be owner/name, got '$updateRepo'" }
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.useJUnitPlatform() }
    }

    // The exported schemas on the test classpath, so a migration test can hold a migrated file to the schema this
    // build really writes (its identity hash) rather than to a copy of the SQL that made it.
    sourceSets["test"].resources.srcDir("schemas")
}

// Where Room writes each version's schema (`exportSchema = true`): beside the module, committed, so a version's
// schema is in the repository rather than in a build directory that is thrown away.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    api(project(":core:model"))
    implementation(libs.androidx.core.ktx)
    api(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    api(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)

    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit.vintage)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
