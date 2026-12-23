// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

import org.gradle.external.javadoc.StandardJavadocDocletOptions

plugins {
    java
    checkstyle
    jacoco
}

group = "de.lyca.dagny"
version = providers.gradleProperty("version").getOrElse("0.1.0-SNAPSHOT")

repositories {
    mavenCentral()
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
val junitVersion = libs.findVersion("junit").get().requiredVersion
val assertjCore = libs.findLibrary("assertj-core").get()

testing {
    suites {
        named<JvmTestSuite>("test") {
            useJUnitJupiter(junitVersion)
            dependencies {
                implementation(assertjCore)
            }
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(
        listOf(
            "-parameters",
            "-Xlint:all,-serial,-processing,-classfile",
            "-Werror"
        )
    )
}

tasks.withType<Javadoc>().configureEach {
    options.encoding = "UTF-8"
    (options as StandardJavadocDocletOptions).apply {
        addStringOption("Xdoclint:all,-missing", "-quiet")
        addBooleanOption("Werror", true)
    }
}

checkstyle {
    toolVersion = "14.5.0"
    configFile = rootProject.file("config/checkstyle/checkstyle.xml")
    isIgnoreFailures = false
    maxWarnings = 0
}

tasks.withType<Checkstyle>().configureEach {
    maxHeapSize = "2g"
    exclude("**/XPath31BaseVisitor.java", "**/XPath31Lexer.java", "**/XPath31Parser.java", "**/XPath31Visitor.java")
}

jacoco {
    toolVersion = "0.8.16"
}

tasks.named<JacocoReport>("jacocoTestReport") {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

val verifyFileSizeLimits = tasks.register<VerifyFileSizeLimitsTask>("verifyFileSizeLimits") {
    group = "verification"
    description = "Verifies that Java source files respect the 850 LOC architecture limit (with grandfathered baseline ratchet)."
    sourceFiles.from(
        fileTree("src/main/java") { include("**/*.java") },
        fileTree("src/test/java") { include("**/*.java") }
    )
    baselineFile.set(rootProject.layout.projectDirectory.file("config/file-size-baseline.txt"))
    defaultMaxLines.set(850)
    rootDir.set(rootProject.layout.projectDirectory)
    reportFile.set(layout.buildDirectory.file("reports/verifyFileSizeLimits.txt"))
}

tasks.named("check") {
    dependsOn(verifyFileSizeLimits)
}

tasks.withType<Jar>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    manifest {
        attributes(
            "Implementation-Title" to "Dagný ${project.name}",
            "Implementation-Version" to project.version.toString(),
            "Implementation-Vendor" to "de.lyca.dagny"
        )
    }
    from(rootProject.layout.projectDirectory.file("LICENSE")) {
        into("META-INF")
    }
    from(rootProject.layout.projectDirectory.file("NOTICE")) {
        into("META-INF")
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
