// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

import java.util.Base64

plugins {
    `maven-publish`
    signing
}

publishing {
    publications {
        register<MavenPublication>("mavenJava") {
            from(components["java"])
            pom {
                name.set("Dagný ${project.name}")
                description.convention("Dagný XSLT 3.0 & XPath 3.1 compiler and runtime engine for Java 25 LTS")
                url.set("https://github.com/lyca/dagny")
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                developers {
                    developer {
                        id.set("lyca")
                        name.set("Michele")
                        url.set("https://github.com/lyca")
                    }
                }
                scm {
                    connection.set("scm:git:https://github.com/lyca/dagny.git")
                    developerConnection.set("scm:git:ssh://git@github.com/lyca/dagny.git")
                    url.set("https://github.com/lyca/dagny")
                }
            }
        }
    }

    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/lyca/dagny")
            credentials {
                username = providers.environmentVariable("GITHUB_ACTOR").orNull
                password = providers.environmentVariable("GITHUB_TOKEN").orNull
            }
        }
        maven {
            name = "LocalStaging"
            url = rootProject.layout.buildDirectory.dir("staging-deploy").get().asFile.toURI()
        }
    }
}

val rawSigningKey = providers.gradleProperty("signingKey")
    .orElse(providers.environmentVariable("SIGNING_KEY"))
    .orNull
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
val signingPassword = providers.gradleProperty("signingPassword")
    .orElse(providers.environmentVariable("SIGNING_PASSWORD"))
    .orNull
    ?: ""

val normalizedSigningKey = rawSigningKey?.let { key ->
    val unescaped = key.replace("\\n", "\n")
    if (unescaped.contains("-----BEGIN PGP")) {
        unescaped
    } else {
        String(Base64.getMimeDecoder().decode(unescaped), Charsets.UTF_8)
    }
}

signing {
    isRequired = normalizedSigningKey != null
    if (normalizedSigningKey != null) {
        useInMemoryPgpKeys(normalizedSigningKey, signingPassword)
    }
    sign(publishing.publications["mavenJava"])
}
