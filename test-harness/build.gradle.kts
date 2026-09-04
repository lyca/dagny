plugins {
    id("buildlogic.java-library-conventions")
}

dependencies {
    implementation(project(":runtime"))
    implementation(project(":compiler"))

    implementation("org.openjdk.jmh:jmh-core:1.37")
    annotationProcessor("org.openjdk.jmh:jmh-generator-annprocess:1.37")

    implementation("net.sf.saxon:Saxon-HE:12.5")

    testImplementation("org.junit.jupiter:junit-jupiter:5.12.0")
    testImplementation("org.assertj:assertj-core:3.27.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.register<JavaExec>("jmh") {
    dependsOn(tasks.compileJava, tasks.processResources)
    mainClass.set("org.openjdk.jmh.Main")
    classpath = sourceSets["main"].runtimeClasspath
    // Stable benchmark settings with 5 warmup iterations of 1s and 5 measurement iterations of 1s
    args = (project.findProperty("jmhArgs") as String?)?.split(" ") ?: listOf(
        "-f", "1",
        "-wi", "5",
        "-w", "1s",
        "-i", "5",
        "-r", "1s",
        ".*TransformationBenchmark.*"
    )
}
