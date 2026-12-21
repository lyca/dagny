// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

import org.gradle.api.artifacts.type.ArtifactTypeDefinition

plugins {
    id("buildlogic.java-library-conventions")
    id("buildlogic.maven-publish-conventions")
    antlr
}

java {
    withSourcesJar()
    withJavadocJar()
}

val generatedAntlr = sourceSets.create("generatedAntlr") {
    java.srcDir(tasks.generateGrammarSource)
}

dependencies {
    antlr(libs.antlr.tool)
    api(project(":runtime"))
    implementation(libs.antlr.runtime)
    "generatedAntlrImplementation"(libs.antlr.runtime)
}

sourceSets {
    main {
        java.setSrcDirs(listOf("src/main/java"))
        compileClasspath += generatedAntlr.output
        runtimeClasspath += generatedAntlr.output
    }
    test {
        compileClasspath += generatedAntlr.output
        runtimeClasspath += generatedAntlr.output
    }
}

val compileGeneratedAntlrJava = tasks.named<JavaCompile>("compileGeneratedAntlrJava") {
    options.compilerArgs.removeAll { it.startsWith("-Xlint") || it == "-Werror" }
    options.compilerArgs.add("-Xlint:none")
}

tasks.named<Checkstyle>("checkstyleGeneratedAntlr") {
    enabled = false
}

tasks.jar {
    from(generatedAntlr.output)
    manifest {
        attributes("Automatic-Module-Name" to "de.lyca.dagny.compiler")
    }
}

configurations {
    api {
        setExtendsFrom(extendsFrom.filterNot { it.name == "antlr" })
    }
    implementation {
        setExtendsFrom(extendsFrom.filterNot { it.name == "antlr" })
    }
    apiElements {
        outgoing.variants.named("classes") {
            artifact(compileGeneratedAntlrJava.flatMap { it.destinationDirectory }) {
                type = ArtifactTypeDefinition.JVM_CLASS_DIRECTORY
                builtBy(compileGeneratedAntlrJava)
            }
        }
    }
    runtimeElements {
        outgoing.variants.named("classes") {
            artifact(compileGeneratedAntlrJava.flatMap { it.destinationDirectory }) {
                type = ArtifactTypeDefinition.JVM_CLASS_DIRECTORY
                builtBy(compileGeneratedAntlrJava)
            }
        }
    }
}

tasks.generateGrammarSource {
    maxHeapSize = "1g"
    arguments = listOf("-visitor", "-no-listener")
}

tasks.named<JacocoReport>("jacocoTestReport") {
    classDirectories.setFrom(
        fileTree(layout.buildDirectory.dir("classes/java/main")) {
            exclude("**/XPath31*.class")
        }
    )
}

tasks.named("check") {
    dependsOn(tasks.named("javadoc"))
}

publishing {
    publications.named<MavenPublication>("mavenJava") {
        pom {
            description.set(
                "Dagný XSLT 3.0 & XPath 3.1 compiler (JEP 484 bytecode synthesizer, ANTLR 4 XPath 3.1 parser, and JAXP TransformerFactory/XPathFactory SPI) for Java 25 LTS"
            )
        }
    }
}
