import java.net.HttpURLConnection
import java.net.URI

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

tasks.test {
    // Keep standard unit test task fast by excluding long-running W3C suite
    filter {
        excludeTestsMatching("de.lyca.dagny.harness.w3c.W3cConformanceTest")
    }
}

tasks.register<JavaExec>("jmh") {
    dependsOn(tasks.compileJava, tasks.processResources)
    mainClass.set("org.openjdk.jmh.Main")
    classpath = sourceSets["main"].runtimeClasspath
    args = (project.findProperty("jmhArgs") as String?)?.split(" ") ?: listOf(
        "-f", "1",
        "-wi", "5",
        "-w", "1s",
        "-i", "5",
        "-r", "1s",
        ".*TransformationBenchmark.*"
    )
}

// --- W3C XSLT 3.0 Test Suite Caching & Runner ---
val w3cVersion = "master"
val w3cZipUrl = "https://github.com/w3c/xslt30-test/archive/refs/heads/master.zip"
val globalW3cCacheDir = File(gradle.gradleUserHomeDir, "caches/dagny/w3c-ts")
val cachedW3cZipFile = File(globalW3cCacheDir, "xslt30-test-$w3cVersion.zip")
val extractedW3cDir = layout.buildDirectory.dir("w3c-test-suite")

val downloadW3cTestSuite = tasks.register("downloadW3cTestSuite") {
    inputs.property("url", w3cZipUrl)
    outputs.file(cachedW3cZipFile)
    val targetFile = cachedW3cZipFile
    val cacheDir = globalW3cCacheDir
    val urlStr = w3cZipUrl
    doLast {
        if (!targetFile.exists()) {
            cacheDir.mkdirs()
            println("Downloading W3C XSLT 3.0 Test Suite from $urlStr...")
            val tempFile = File(cacheDir, "download-${System.currentTimeMillis()}.tmp")
            val conn = URI(urlStr).toURL().openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connect()
            conn.inputStream.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            println("Cached W3C Test Suite in ${targetFile.absolutePath} (${targetFile.length() / (1024 * 1024)} MB)")
        } else {
            println("Using cached W3C Test Suite: ${targetFile.absolutePath}")
        }
    }
}

val extractW3cTestSuite = tasks.register<Copy>("extractW3cTestSuite") {
    dependsOn(downloadW3cTestSuite)
    from(zipTree(cachedW3cZipFile)) {
        eachFile {
            path = path.substringAfter("/")
        }
    }
    into(extractedW3cDir)
}

tasks.register<Test>("w3cTest") {
    group = "verification"
    description = "Runs the official W3C XSLT 3.0 Conformance Test Suite from local Gradle cache."
    dependsOn(extractW3cTestSuite)
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform()
    ignoreFailures = providers.gradleProperty("ignoreFailures").map { it.toBoolean() }.getOrElse(true)
    testLogging {
        events("failed")
        showStandardStreams = true
    }
    systemProperty("dagny.w3c.testSuiteDir", extractedW3cDir.get().asFile.absolutePath)
    systemProperty("dagny.w3c.filter", providers.gradleProperty("testSet").getOrElse("apply-templates"))
    systemProperty("dagny.w3c.caseFilter", providers.gradleProperty("testCase").getOrElse(""))
    filter {
        includeTestsMatching("de.lyca.dagny.harness.w3c.W3cConformanceTest")
    }
    maxHeapSize = "8g"
    jvmArgs("-XX:+UseG1GC", "-Xss8m")
}
