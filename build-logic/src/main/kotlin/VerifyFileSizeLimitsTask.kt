// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

@CacheableTask
abstract class VerifyFileSizeLimitsTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFiles: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val baselineFile: RegularFileProperty

    @get:Input
    abstract val defaultMaxLines: Property<Int>

    @get:Internal
    abstract val rootDir: DirectoryProperty

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun verify() {
        val defaultLimit = defaultMaxLines.get()
        val baseline = mutableMapOf<String, Int>()
        val baselineInput = baselineFile.get().asFile
        if (baselineInput.exists()) {
            baselineInput.forEachLine { raw ->
                val line = raw.trim()
                if (line.isNotEmpty() && !line.startsWith("#")) {
                    val eqIdx = line.indexOf('=')
                    if (eqIdx > 0) {
                        val path = line.substring(0, eqIdx).trim()
                        val max = line.substring(eqIdx + 1).trim().toInt()
                        baseline[path] = max
                    }
                }
            }
        }

        val rootPath = rootDir.get().asFile.toPath().toAbsolutePath().normalize()
        val violations = mutableListOf<String>()
        val checked = mutableListOf<String>()

        sourceFiles.files.sortedBy { it.path }.forEach { file ->
            if (!file.isFile || !file.name.endsWith(".java")) {
                return@forEach
            }
            val relPath = rootPath.relativize(file.toPath().toAbsolutePath().normalize())
                .toString()
                .replace('\\', '/')
            val lineCount = file.useLines { seq -> seq.count() }
            val limit = baseline[relPath] ?: defaultLimit
            checked.add("$relPath: $lineCount / $limit")
            if (lineCount > limit) {
                violations.add("$relPath has $lineCount LOC (limit: $limit)")
            }
        }

        val report = reportFile.get().asFile
        report.parentFile.mkdirs()
        report.writeText(
            buildString {
                appendLine("Checked ${checked.size} Java files (default limit: $defaultLimit LOC)")
                if (violations.isEmpty()) {
                    appendLine("Status: PASS")
                } else {
                    appendLine("Status: FAIL")
                    violations.forEach { appendLine("VIOLATION: $it") }
                }
            }
        )

        if (violations.isNotEmpty()) {
            throw GradleException(
                "Architecture file size limit violation(s):\n" +
                    violations.joinToString("\n") { "  - $it" }
            )
        }
    }
}
