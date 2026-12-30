plugins {
    `java-library`
}

group = "io.github.darlene"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

dependencies {
    api(project(":gateway-core"))
    implementation("tools.jackson.core:jackson-databind:3.3.1")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

testing {
    suites {
        named<JvmTestSuite>("test") {
            useJUnitJupiter()
        }
    }
}
