plugins {
    id("com.android.application") version "9.0.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.2.10"
    id("com.google.devtools.ksp") version "2.3.6"
    id("androidx.room") version "2.8.5"
}

val proposalEndpoint = providers.gradleProperty("mnemeProposalEndpoint").orNull.orEmpty()
require(proposalEndpoint.isEmpty() || proposalEndpoint.matches(Regex("https://[a-zA-Z0-9.-]+/v1/proposals"))) {
    "mnemeProposalEndpoint must be the HTTPS /v1/proposals URL."
}

android {
    namespace = "com.mneme.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mneme.android"
        minSdk = 31
        targetSdk = 36
        versionCode = 6
        versionName = "0.6.0"
        buildConfigField("String", "PROPOSAL_ENDPOINT", "\"$proposalEndpoint\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    sourceSets["test"].resources.directories.add("schemas")
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.01.01"))
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.10.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.work:work-runtime:2.11.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    ksp("androidx.room:room-compiler:2.8.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
}
