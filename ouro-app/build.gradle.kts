// The Android host for an app's shared code. A preview: core's app-host decision says when it stops being one.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.compiler)
    `maven-publish`
}

android {
    namespace = "bot.ouro.ui.app"
    compileSdk = 37
    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    api(project(":ouro-hx"))
    api(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.core.ktx)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
}

tasks.withType<Test>().configureEach { inputs.files("../vendor/core/app-host.cases.json", "../README.md") }

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "bot.ouro.ui"
            artifactId = "ouro-app"
            version = providers.gradleProperty("ouro.version").get()
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("Ouro app host for Android (preview)")
                description.set("A preview: runs an app's shared code on Android. It gives the code its messages, does its jobs, keeps its store safe and draws its screens with Ouro HX.")
                url.set("https://github.com/ourostack/ouro-ui-android")
                licenses { license { name.set("MIT"); url.set("https://opensource.org/licenses/MIT") } }
                // Maven Central requires the developers and scm blocks (RELEASING.md).
                developers { developer { id.set("arimendelow"); name.set("Ari Mendelow"); url.set("https://github.com/arimendelow") } }
                scm {
                    url.set("https://github.com/ourostack/ouro-ui-android")
                    connection.set("scm:git:https://github.com/ourostack/ouro-ui-android.git")
                    developerConnection.set("scm:git:ssh://git@github.com/ourostack/ouro-ui-android.git")
                }
            }
        }
    }
    repositories { maven { name = "build"; url = uri(rootProject.layout.buildDirectory.dir("maven")) } }
}
