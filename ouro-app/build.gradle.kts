plugins {
    kotlin("jvm") version "2.4.21"
    `java-library`
}

dependencies {
    api("com.google.code.gson:gson:2.13.2")
    testImplementation("junit:junit:4.13.2")
}

kotlin { jvmToolchain(17) }

tasks.test {
    inputs.file("../vendor/core/app-host.cases.json")
    testLogging.showStandardStreams = true
}
