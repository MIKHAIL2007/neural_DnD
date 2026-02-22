plugins {
    kotlin("jvm") version "2.3.0"
    kotlin("plugin.serialization") version "2.3.0"
    application
}

repositories {
    mavenCentral()
}

dependencies {
    // Ktor
    implementation("io.ktor:ktor-server-core-jvm:3.4.0")
    implementation("io.ktor:ktor-server-netty-jvm:3.4.0")
    implementation("io.ktor:ktor-server-content-negotiation-jvm:3.4.0")
    implementation("io.ktor:ktor-serialization-kotlinx-json-jvm:3.4.0")

    // DB + migrations (MVP0.1)
    implementation("org.jetbrains.exposed:exposed-core:1.0.0")
    implementation("org.jetbrains.exposed:exposed-jdbc:1.0.0")
    implementation("org.flywaydb:flyway-core:12.0.2")
    implementation("org.xerial:sqlite-jdbc:3.51.2.0")

    // Ktor client (to call Python agent engine)
    implementation("io.ktor:ktor-client-core-jvm:3.4.0")
    implementation("io.ktor:ktor-client-cio-jvm:3.4.0")
    implementation("io.ktor:ktor-client-content-negotiation-jvm:3.4.0")
    implementation("io.ktor:ktor-serialization-kotlinx-json-jvm:3.4.0")

    // Tests
    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-server-test-host-jvm:3.4.0")
}

application {
    mainClass.set("app.MainKt")
}

kotlin {
    jvmToolchain(21)
}