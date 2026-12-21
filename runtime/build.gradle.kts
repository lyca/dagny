// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

plugins {
    id("buildlogic.java-library-conventions")
    id("buildlogic.maven-publish-conventions")
}

java {
    withSourcesJar()
    withJavadocJar()
}

dependencies {
    api(libs.woodstox.core)
    api(libs.stax2.api)
}

tasks.jar {
    manifest {
        attributes("Automatic-Module-Name" to "de.lyca.dagny.runtime")
    }
}

tasks.named("check") {
    dependsOn(tasks.named("javadoc"))
}

publishing {
    publications.named<MavenPublication>("mavenJava") {
        pom {
            description.set(
                "Dagný XSLT 3.0 & XPath 3.1 runtime engine (SoA FlatNodeStore, FFM off-heap store, StAX streaming, and standard function library) for Java 25 LTS"
            )
        }
    }
}
