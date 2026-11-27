plugins {
    java
}

group = "br.com.m4trixdev"
version = "1.0.0"
description = "Profile, economy, rank and session infrastructure for Paper servers."

val sqliteJdbcVersion = "3.54.1.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // Version pattern documented by PaperMC for the 26.3 line: always resolves the latest 26.3 build.
    compileOnly("io.papermc.paper:paper-api:26.3.build.+")

    // Downloaded by the server at startup through the `libraries` entry in plugin.yml, so it is not shaded.
    compileOnly("org.xerial:sqlite-jdbc:$sqliteJdbcVersion")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.xerial:sqlite-jdbc:$sqliteJdbcVersion")
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
    // "classfile" is excluded because it reports annotations missing from third-party jars, which this project
    // cannot fix; every other warning fails the build.
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial,-classfile", "-Werror"))
}

tasks.processResources {
    val properties = mapOf("version" to project.version, "sqliteJdbcVersion" to sqliteJdbcVersion)
    inputs.properties(properties)
    filesMatching("plugin.yml") {
        expand(properties)
    }
}

tasks.test {
    useJUnitPlatform()
    // sqlite-jdbc loads its native library through JNI; Java 24+ warns unless native access is granted.
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
