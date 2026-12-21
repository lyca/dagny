// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    base
    jacoco
}

group = "de.lyca.dagny"
version = providers.gradleProperty("version").getOrElse("0.1.0-SNAPSHOT")

repositories {
    mavenCentral()
}

jacoco {
    toolVersion = "0.8.16"
}

val aggregatedModules = listOf(":runtime", ":compiler", ":test-harness")
val aggregatedTestTasks = aggregatedModules.map { "$it:test" }
val aggregatedCompileJavaTasks = aggregatedModules.map { "$it:compileJava" }

val aggregatedExecutionData = files(
    aggregatedModules.map { path ->
        project(path).layout.buildDirectory.file("jacoco/test.exec")
    }
)

val aggregatedClassDirectories = files(
    aggregatedModules.map { path ->
        fileTree(project(path).layout.buildDirectory.dir("classes/java/main")) {
            exclude(
                "**/XPath31*.class",
                "**/de/lyca/dagny/benchmark/**"
            )
        }
    }
)

val aggregatedSourceDirectories = files(
    aggregatedModules.map { path ->
        project(path).layout.projectDirectory.dir("src/main/java")
    }
)

tasks.register<JacocoReport>("jacocoAggregatedReport") {
    group = "verification"
    description = "Generates an aggregated multi-module JaCoCo coverage report (HTML + XML) across :runtime, :compiler, and :test-harness."
    dependsOn(aggregatedTestTasks, aggregatedCompileJavaTasks)

    executionData.setFrom(aggregatedExecutionData)
    classDirectories.setFrom(aggregatedClassDirectories)
    sourceDirectories.setFrom(aggregatedSourceDirectories)

    reports {
        xml.required.set(true)
        xml.outputLocation.set(layout.buildDirectory.file("reports/jacoco/aggregated/jacocoAggregatedReport.xml"))
        html.required.set(true)
        html.outputLocation.set(layout.buildDirectory.dir("reports/jacoco/aggregated/html"))
    }
}

val jacocoAggregatedVerification = tasks.register<JacocoCoverageVerification>("jacocoAggregatedVerification") {
    group = "verification"
    description = "Verifies aggregated multi-module JaCoCo line and branch coverage floors across :runtime, :compiler, and :test-harness."
    dependsOn(aggregatedTestTasks, aggregatedCompileJavaTasks)

    executionData.setFrom(aggregatedExecutionData)
    classDirectories.setFrom(aggregatedClassDirectories)
    sourceDirectories.setFrom(aggregatedSourceDirectories)

    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.80".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "0.60".toBigDecimal()
            }
        }
    }
}

tasks.named("check") {
    dependsOn(jacocoAggregatedVerification)
}
