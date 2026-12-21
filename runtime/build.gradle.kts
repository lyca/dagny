// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

plugins {
    id("buildlogic.java-library-conventions")
}

dependencies {
    api(libs.woodstox.core)
    api(libs.stax2.api)
}

tasks.named("check") {
    dependsOn(tasks.named("javadoc"))
}
