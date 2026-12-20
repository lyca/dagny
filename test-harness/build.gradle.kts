// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

import java.net.HttpURLConnection
import java.net.URI
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension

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

tasks.named<JacocoReport>("jacocoTestReport") {
    classDirectories.setFrom(
        fileTree(layout.buildDirectory.dir("classes/java/main")) {
            exclude("**/de/lyca/dagny/benchmark/**")
        }
    )
}

val jmhReportDir = layout.buildDirectory.dir("reports/jmh")
val jmhDefaultReportFile = jmhReportDir.map { it.file("results.json") }
val jmhCompareReportFile = jmhReportDir.map { it.file("compare.json") }
val jmhQuickCompareReportFile = jmhReportDir.map { it.file("quick-compare.json") }

fun JavaExec.configureJmh(
    taskDescription: String,
    defaultBenchmarkArgs: List<String>,
    enableGcProfiler: Boolean,
    enableJsonReport: Boolean,
    defaultReportFile: Provider<RegularFile> = jmhDefaultReportFile
) {
    group = "benchmark"
    description = taskDescription
    dependsOn(tasks.named("compileJava"), tasks.named("processResources"))
    mainClass.set("org.openjdk.jmh.Main")
    classpath = sourceSets["main"].runtimeClasspath

    val rawJmhArgs = providers.gradleProperty("jmhArgs").orNull
    val userArgs = rawJmhArgs
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.split(Regex("\\s+"))
        ?: defaultBenchmarkArgs

    val extraProf = providers.gradleProperty("jmhProf").orNull?.trim()?.takeIf { it.isNotEmpty() }
    val customResultFile = providers.gradleProperty("jmhResultFile").orNull?.trim()?.takeIf { it.isNotEmpty() }
    val reportFile = if (customResultFile != null) {
        layout.projectDirectory.file(customResultFile).asFile
    } else {
        defaultReportFile.get().asFile
    }

    val finalArgs = mutableListOf<String>()
    val hasGcProf = userArgs.windowed(2).any { (flag, value) -> flag == "-prof" && value.startsWith("gc") }
    if (enableGcProfiler && !hasGcProf) {
        finalArgs += listOf("-prof", "gc")
    }
    if (extraProf != null && !(enableGcProfiler && extraProf == "gc")) {
        finalArgs += listOf("-prof", extraProf)
    }

    val writeJson = enableJsonReport || customResultFile != null
    val hasFormatFlag = userArgs.any { it == "-rf" || it == "-rff" }
    if (writeJson && !hasFormatFlag) {
        finalArgs += listOf("-rf", "json", "-rff", reportFile.absolutePath)
    }
    finalArgs += userArgs
    args = finalArgs

    if (writeJson && !hasFormatFlag) {
        doFirst {
            reportFile.parentFile?.mkdirs()
        }
        doLast {
            println("JMH JSON report written to: ${reportFile.absolutePath}")
        }
    }
}

val defaultJmhRunArgs = listOf(
    "-f", "2",
    "-wi", "5",
    "-w", "1s",
    "-i", "5",
    "-r", "1s",
    ".*\\.TransformationBenchmark\\..*"
)

val fullSuiteJmhRunArgs = listOf(
    "-f", "2",
    "-wi", "5",
    "-w", "1s",
    "-i", "5",
    "-r", "1s",
    ".*Benchmark.*"
)

val compareBenchmarkPattern =
    ".*\\.(TransformationBenchmark|Xslt30FeatureBenchmark|PatternAndKeyDispatchBenchmark|StreamingThroughputBenchmark|LargeDocumentOffHeapBenchmark|ConcurrentTransformationBenchmark|VirtualThreadFanOutBenchmark|CompilerLoadingBenchmark|XmlIngestionBenchmark)\\..*"

val compareJmhRunArgs = listOf(
    "-e", ".*\\.legacy.*",
    compareBenchmarkPattern
)

val quickCompareJmhRunArgs = listOf(
    "-f", "1",
    "-wi", "4",
    "-w", "500ms",
    "-i", "5",
    "-r", "500ms",
    "-p", "bookCount=1000",
    "-p", "templateCount=100",
    "-p", "elementCount=100000",
    "-e", ".*\\.(?:legacy.*|modernSinglePassIngestion|modernXsltLoader|saxonCompileFreshProcessor|dagnyFullCompile|dagnyJaxpNewTemplates|dagnySharedTemplatesConcurrent|dagnyDirectChildPoolConcurrent|dagnyDynamicQNamesSharedPoolConcurrent|dagnyDynamicQNamesChildPoolConcurrent)$",
    compareBenchmarkPattern
)

tasks.register<JavaExec>("jmh") {
    configureJmh(
        taskDescription = "Runs JMH microbenchmarks (override with -PjmhArgs=..., optional -PjmhProf=gc and -PjmhResultFile=...).",
        defaultBenchmarkArgs = defaultJmhRunArgs,
        enableGcProfiler = false,
        enableJsonReport = false
    )
}

tasks.register<JavaExec>("jmhGc") {
    configureJmh(
        taskDescription = "Runs JMH microbenchmarks with -prof gc (gc.alloc.rate.norm in B/op, gc.count) and exports JSON to build/reports/jmh/results.json.",
        defaultBenchmarkArgs = defaultJmhRunArgs,
        enableGcProfiler = true,
        enableJsonReport = true
    )
}

tasks.register<JavaExec>("jmhCompare") {
    configureJmh(
        taskDescription = "Runs curated cross-processor comparison benchmarks (Dagný vs Saxon-HE vs JDK Xalan, excluding legacy*) with -prof gc and exports JSON to build/reports/jmh/compare.json.",
        defaultBenchmarkArgs = compareJmhRunArgs,
        enableGcProfiler = true,
        enableJsonReport = true,
        defaultReportFile = jmhCompareReportFile
    )
}

tasks.register<JavaExec>("jmhQuickCompare") {
    configureJmh(
        taskDescription = "Runs a fast (~3-5 min) curated cross-processor comparison subset (-f 1 -wi 4 -w 500ms -i 5 -r 500ms, representative params, excluding duplicate diagnostic variants) with -prof gc and exports JSON to build/reports/jmh/quick-compare.json.",
        defaultBenchmarkArgs = quickCompareJmhRunArgs,
        enableGcProfiler = true,
        enableJsonReport = true,
        defaultReportFile = jmhQuickCompareReportFile
    )
}

tasks.register<JavaExec>("jmhReport") {
    configureJmh(
        taskDescription = "Runs the full JMH benchmark suite with -prof gc and writes a JSON report to build/reports/jmh/results.json.",
        defaultBenchmarkArgs = fullSuiteJmhRunArgs,
        enableGcProfiler = true,
        enableJsonReport = true
    )
}

// --- W3C XSLT 3.0 & QT3 Test Suite Caching & Runner ---
// Pinned commit SHA of the official w3c/xslt30-test suite
val w3cVersion = "fddf1cf920087e791f13315d68dfbe874d97dc56"
val w3cZipUrl = "https://github.com/w3c/xslt30-test/archive/$w3cVersion.zip"
val globalW3cCacheDir = File(gradle.gradleUserHomeDir, "caches/dagny/w3c-ts")
val cachedW3cZipFile = File(globalW3cCacheDir, "xslt30-test-$w3cVersion.zip")
val legacyCachedW3cZipFile = File(globalW3cCacheDir, "xslt30-test-master.zip")
val extractedW3cDir = layout.buildDirectory.dir("w3c-test-suite")
val extractedQt3Dir = layout.buildDirectory.dir("qt3-test-suite")

abstract class DownloadW3cTestSuiteTask : DefaultTask() {
    @get:Input
    abstract val suiteVersion: Property<String>

    @get:Input
    abstract val suiteUrl: Property<String>

    @get:OutputFile
    abstract val targetFile: RegularFileProperty

    @get:Internal
    abstract val legacyFile: RegularFileProperty

    @TaskAction
    fun download() {
        val target = targetFile.get().asFile
        val legacy = legacyFile.get().asFile
        val version = suiteVersion.get()
        val urlStr = suiteUrl.get()
        if (!target.exists()) {
            target.parentFile?.mkdirs()
            if (legacy.exists()) {
                println("Linking existing cached W3C Test Suite from ${legacy.name} to ${target.name}...")
                legacy.copyTo(target, overwrite = true)
            } else {
                println("Downloading pinned W3C XSLT 3.0 Test Suite ($version) from $urlStr...")
                val tempFile = File(target.parentFile, "download-${System.currentTimeMillis()}.tmp")
                val conn = URI(urlStr).toURL().openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connect()
                conn.inputStream.use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (!tempFile.renameTo(target)) {
                    tempFile.copyTo(target, overwrite = true)
                    tempFile.delete()
                }
                println("Cached W3C Test Suite in ${target.absolutePath} (${target.length() / (1024 * 1024)} MB)")
            }
        } else {
            println("Using cached pinned W3C Test Suite ($version): ${target.absolutePath}")
        }
    }
}

val downloadW3cTestSuite = tasks.register<DownloadW3cTestSuiteTask>("downloadW3cTestSuite") {
    suiteVersion.set(w3cVersion)
    suiteUrl.set(w3cZipUrl)
    targetFile.set(cachedW3cZipFile)
    legacyFile.set(legacyCachedW3cZipFile)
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

val extractQt3TestSuite = tasks.register<Copy>("extractQt3TestSuite") {
    dependsOn(extractW3cTestSuite)
    from(zipTree(extractedW3cDir.map { it.file("admin/qt3-converted-tests/qt3-xslt.zip") })) {
        eachFile {
            if (path.startsWith("qt3-xslt/")) {
                path = path.substring("qt3-xslt/".length)
            }
        }
        includeEmptyDirs = false
    }
    into(extractedQt3Dir)
}

val updateExpectedPass = providers.gradleProperty("updateExpectedPass")
    .orElse(providers.gradleProperty("updateBaseline"))
    .map { it.toBoolean() }
    .getOrElse(false)

val strictFailures = providers.gradleProperty("strictFailures")
    .map { it.toBoolean() }
    .getOrElse(false)

val defaultIgnoreFailures = providers.gradleProperty("ignoreFailures")
    .map { it.toBoolean() }
    .getOrElse(false)

tasks.register<Test>("w3cTest") {
    group = "verification"
    description = "Runs the official W3C XSLT 3.0 Conformance Test Suite from local Gradle cache."
    dependsOn(extractW3cTestSuite)
    extensions.configure<JacocoTaskExtension> {
        isEnabled = false
    }
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform()
    ignoreFailures = defaultIgnoreFailures
    testLogging {
        events("failed")
        showStandardStreams = true
    }
    val suiteDir = providers.gradleProperty("testSuiteDir").getOrElse(extractedW3cDir.get().asFile.absolutePath)
    systemProperty("dagny.w3c.testSuiteDir", suiteDir)
    systemProperty("dagny.w3c.filter", providers.gradleProperty("testSet").getOrElse(""))
    systemProperty("dagny.w3c.caseFilter", providers.gradleProperty("testCase").getOrElse(""))
    systemProperty("dagny.w3c.suiteName", "W3C")
    systemProperty("dagny.w3c.expectedPassFile", providers.gradleProperty("expectedPassFile").getOrElse("expected-pass.txt"))
    systemProperty("dagny.w3c.recordPassed", updateExpectedPass)
    systemProperty("dagny.w3c.strict", strictFailures)
    filter {
        includeTestsMatching("de.lyca.dagny.harness.w3c.W3cConformanceTest")
    }
    maxHeapSize = "8g"
    jvmArgs("-XX:+UseParallelGC", "-Xss8m")
}

tasks.register<Test>("qt3Test") {
    group = "verification"
    description = "Runs the official W3C QT3 Test Suite (XPath 3.1 / F&O converted for XSLT 3.0)."
    dependsOn(extractQt3TestSuite)
    extensions.configure<JacocoTaskExtension> {
        isEnabled = false
    }
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform()
    ignoreFailures = defaultIgnoreFailures
    testLogging {
        events("failed")
        showStandardStreams = true
    }
    val suiteDir = providers.gradleProperty("testSuiteDir").getOrElse(extractedQt3Dir.get().asFile.absolutePath)
    systemProperty("dagny.w3c.testSuiteDir", suiteDir)
    systemProperty("dagny.w3c.filter", providers.gradleProperty("testSet").getOrElse(""))
    systemProperty("dagny.w3c.caseFilter", providers.gradleProperty("testCase").getOrElse(""))
    systemProperty("dagny.w3c.suiteName", "QT3")
    systemProperty("dagny.w3c.expectedPassFile", providers.gradleProperty("expectedPassFile").getOrElse("expected-pass-qt3.txt"))
    systemProperty("dagny.w3c.recordPassed", updateExpectedPass)
    systemProperty("dagny.w3c.strict", strictFailures)
    filter {
        includeTestsMatching("de.lyca.dagny.harness.w3c.W3cConformanceTest")
    }
    environment("QTTEST", "42")
    environment("QTTEST2", "other")
    environment("QTTESTEMPTY", "")
    maxHeapSize = "8g"
    jvmArgs("-XX:+UseParallelGC", "-Xss8m")
}

val skipW3cInCheck = providers.gradleProperty("skipW3c").map { it.toBoolean() }.getOrElse(false)
if (!skipW3cInCheck) {
    tasks.check {
        dependsOn(tasks.named("w3cTest"))
    }
}
