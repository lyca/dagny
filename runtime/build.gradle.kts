// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

plugins {
    id("buildlogic.java-library-conventions")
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
