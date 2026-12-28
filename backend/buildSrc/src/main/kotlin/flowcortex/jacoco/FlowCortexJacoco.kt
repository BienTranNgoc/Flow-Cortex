package flowcortex.jacoco

import java.io.File
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.FileCollection
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

object FlowCortexJacoco {

    const val MANIFEST_SCHEMA_VERSION = "1"
    const val BOOT_APP_PATH = ":boot:app"
    const val MANIFEST_SUFFIX = ".manifest.properties"
    const val OPENAPI_SNAPSHOT_TEST_CLASS = "com.flowcortex.app.openapi.OpenApiSnapshotTest"
    const val EXTRA_GATE_SOURCE = "flowcortexJacocoGateSource"
    const val EXTRA_SHARD_INDEX = "flowcortexShardIndex"
    const val EXTRA_SHARD_TOTAL = "flowcortexShardTotal"
    const val EXTRA_OPENAPI_EXCLUDED = "flowcortexOpenApiExcluded"
    const val GATE_SOURCE_STANDALONE = "standalone"
    const val GATE_SOURCE_COMBINED_APP = "combined (own + :boot:app)"
    const val SLICE_FULL = "FULL"
    const val SLICE_SHARD = "SHARD"
    const val SLICE_OPENAPI_ONLY = "OPENAPI_ONLY"
    const val SLICE_FILTERED = "FILTERED"

    // Shared exclusions: generated/boilerplate classes not meaningfully unit-tested.
    val EXCLUSIONS: List<String> = listOf(
        "**/*Application*",
        "**/config/**",
        "**/*Config*",
        "**/package-info*",
    )

    val DEFAULT_LINE_MINIMUM: BigDecimal = "0.90".toBigDecimal()

    fun useMergedAppJacoco(project: Project): Boolean =
        project.providers.gradleProperty("jacocoMerged").map { it.toBoolean() }.orElse(false).get()

    fun requireFullCoverage(project: Project): Boolean =
        project.providers.gradleProperty("jacocoRequireFull").map { it.toBoolean() }.orElse(false).get()

    fun moduleJacocoDir(project: Project, mergedMode: Boolean): File {
        if (!mergedMode) {
            return File(project.layout.buildDirectory.asFile.get(), "jacoco")
        }
        val relativeProjectDir = project.projectDir.relativeTo(project.rootProject.projectDir)
        return File(
            project.rootProject.layout.buildDirectory.asFile.get(),
            "jacoco-merged-all/${relativeProjectDir.invariantSeparatorsPath}/build/jacoco",
        )
    }

    fun productionJavaSubprojects(rootProject: Project): List<Project> =
        rootProject.subprojects
            .filter { sub ->
                if (!sub.plugins.hasPlugin(JavaPlugin::class.java)) {
                    return@filter false
                }
                val main = sub.extensions.findByType(SourceSetContainer::class.java)
                    ?.findByName(SourceSet.MAIN_SOURCE_SET_NAME)
                main != null && !main.allJava.isEmpty
            }
            .sortedBy { it.path }

    fun filteredMainClassTrees(project: Project): FileCollection {
        val sourceSets = project.extensions.getByType(SourceSetContainer::class.java)
        return project.files(
            project.provider {
                sourceSets.named(SourceSet.MAIN_SOURCE_SET_NAME).get().output.classesDirs.files.map { dir ->
                    project.fileTree(dir) { exclude(EXCLUSIONS) }
                }
            },
        ).builtBy(project.tasks.named("classes"))
    }

    fun mainSourceDirs(project: Project): FileCollection {
        val sourceSets = project.extensions.getByType(SourceSetContainer::class.java)
        return project.files(
            project.provider {
                sourceSets.named(SourceSet.MAIN_SOURCE_SET_NAME).get().allSource.srcDirs
            },
        )
    }

    fun hasTestSources(project: Project): Boolean {
        val testSet = project.extensions.findByType(SourceSetContainer::class.java)
            ?.findByName(SourceSet.TEST_SOURCE_SET_NAME)
        return testSet != null && !testSet.allJava.isEmpty
    }

    fun isExcludedClassRelativePath(relPath: String): Boolean {
        val normalized = relPath.replace('\\', '/')
        val segments = normalized.split('/')
        val fileName = segments.lastOrNull() ?: return false
        val dirSegments = if (segments.size > 1) segments.dropLast(1) else emptyList()
        return fileName.contains("Application") ||
            fileName.contains("Config") ||
            fileName.startsWith("package-info") ||
            dirSegments.any { it == "config" }
    }

    fun computeClassIdentitySha256(project: Project): String {
        val sourceSets = project.extensions.getByType(SourceSetContainer::class.java)
        val classDirs = sourceSets.named(SourceSet.MAIN_SOURCE_SET_NAME).get().output.classesDirs.files
        return computeClassIdentitySha256(classDirs)
    }

    fun computeClassIdentitySha256(classDirs: Collection<File>): String {
        val entries = mutableListOf<Pair<String, File>>()
        for (dir in classDirs) {
            if (!dir.isDirectory) continue
            dir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".class") }
                .forEach { file ->
                    val rel = file.relativeTo(dir).invariantSeparatorsPath
                    if (!isExcludedClassRelativePath(rel)) {
                        entries.add(rel to file)
                    }
                }
        }
        entries.sortBy { it.first }
        val digest = MessageDigest.getInstance("SHA-256")
        for ((relPath, file) in entries) {
            digest.update(relPath.toByteArray(StandardCharsets.UTF_8))
            digest.update(0)
            digest.update(file.readBytes())
            digest.update(0)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Checks JaCoCo binary execution data header: block type 0x01 followed by magic 0xC0C0
     * and 2-byte format version (at least 5 bytes).
     */
    fun isValidJacocoExecHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 5L) return false
        val header = ByteArray(5)
        file.inputStream().use { input ->
            if (input.read(header) < 5) return false
        }
        return header[0] == 0x01.toByte() &&
            header[1] == 0xC0.toByte() &&
            header[2] == 0xC0.toByte()
    }

    fun resolveGitHeadSha(startDir: File): Pair<String, String> {
        val envSha = System.getenv("GITHUB_SHA")?.trim()
        if (!envSha.isNullOrEmpty()) {
            return envSha to "env:GITHUB_SHA"
        }
        val sha = try {
            val git = ProcessBuilder("git", "rev-parse", "--verify", "HEAD")
                .directory(startDir)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = git.inputStream.bufferedReader().use { it.readText().trim() }
            if (git.waitFor() == 0) output else null
        } catch (_: java.io.IOException) {
            null
        }
        return if (sha.isNullOrBlank()) "unknown" to "unavailable" else sha to "git-head"
    }

    fun configuredLineMinimum(project: Project, mergedMode: Boolean): BigDecimal {
        val taskName = if (project.path == BOOT_APP_PATH && mergedMode) {
            "jacocoMergedCoverageVerification"
        } else {
            "jacocoTestCoverageVerification"
        }
        val verification = project.tasks.findByName(taskName) as? JacocoCoverageVerification
            ?: return DEFAULT_LINE_MINIMUM
        var highest: BigDecimal? = null
        for (rule in verification.violationRules.rules) {
            for (limit in rule.limits) {
                if (limit.counter == "LINE" && limit.value == "COVEREDRATIO" && limit.minimum != null) {
                    val min = limit.minimum!!
                    if (highest == null || min > highest) {
                        highest = min
                    }
                }
            }
        }
        return highest ?: DEFAULT_LINE_MINIMUM
    }

    fun gateSourceLabel(project: Project, mergedMode: Boolean): String {
        val explicit = if (project.extensions.extraProperties.has(EXTRA_GATE_SOURCE)) {
            project.extensions.extraProperties.get(EXTRA_GATE_SOURCE)?.toString()
        } else {
            null
        }
        if (!explicit.isNullOrBlank()) return explicit
        if (project.path == BOOT_APP_PATH) {
            return if (mergedMode) "standalone (app merged)" else "standalone (app local)"
        }
        return GATE_SOURCE_STANDALONE
    }

    fun manifestTaskNameFor(testTaskName: String): String {
        val capitalized = testTaskName.replaceFirstChar { it.uppercaseChar() }
        return "jacoco${capitalized}Manifest"
    }

    fun loadProperties(file: File): Properties {
        val props = Properties()
        file.bufferedReader(StandardCharsets.UTF_8).use { props.load(it) }
        return props
    }

    fun storeProperties(file: File, values: Map<String, String>, comment: String) {
        file.parentFile?.mkdirs()
        val ordered = values.toSortedMap()
        file.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
            writer.write("# $comment\n")
            for ((k, v) in ordered) {
                writer.write("${escapePropertyKey(k)}=${escapePropertyValue(v)}\n")
            }
        }
    }

    fun registerJacocoManifestTask(
        project: Project,
        testTaskProvider: TaskProvider<Test>,
    ): TaskProvider<WriteJacocoManifestTask> {
        val taskName = testTaskProvider.name
        val manifestTaskName = manifestTaskNameFor(taskName)
        val runMetaFileProvider = project.layout.buildDirectory.file("jacoco/$taskName.run.properties")
        val manifestFileProvider = project.layout.buildDirectory.file("jacoco/$taskName$MANIFEST_SUFFIX")
        val execFileProvider = project.layout.buildDirectory.file("jacoco/$taskName.exec")

        val manifestTask = project.tasks.register(manifestTaskName, WriteJacocoManifestTask::class.java) {
            description = "Writes verified JaCoCo execution manifest for $taskName."
            group = "verification"
            outputs.upToDateWhen { false }
            doLast {
                val execFile = execFileProvider.get().asFile
                val runMetaFile = runMetaFileProvider.get().asFile
                val manifestFile = manifestFileProvider.get().asFile
                if (!execFile.isFile || !runMetaFile.isFile) {
                    if (manifestFile.exists()) {
                        manifestFile.delete()
                    }
                    return@doLast
                }
                val runProps = loadProperties(runMetaFile)
                val (gitHeadSha, gitShaSource) = resolveGitHeadSha(project.rootProject.projectDir)
                val currentClassHash = computeClassIdentitySha256(project)
                val runClassHash = runProps.getProperty("runClassIdentitySha256", "")
                val headerValid = isValidJacocoExecHeader(execFile)
                val execSha = sha256Hex(execFile)

                val manifest = linkedMapOf(
                    "schemaVersion" to MANIFEST_SCHEMA_VERSION,
                    "projectPath" to project.path,
                    "taskName" to taskName,
                    "gitHeadSha" to gitHeadSha,
                    "gitShaSource" to gitShaSource,
                    "classIdentitySha256" to if (runClassHash.isNotEmpty()) runClassHash else currentClassHash,
                    "currentClassIdentitySha256" to currentClassHash,
                    "execFile" to execFile.name,
                    "execSizeBytes" to execFile.length().toString(),
                    "execSha256" to execSha,
                    "execHeaderValid" to headerValid.toString(),
                    "sliceKind" to runProps.getProperty("sliceKind", ""),
                    "filtered" to runProps.getProperty("filtered", ""),
                    "filterPatterns" to runProps.getProperty("filterPatterns", ""),
                    "shardIndex" to runProps.getProperty("shardIndex", ""),
                    "shardTotal" to runProps.getProperty("shardTotal", ""),
                    "openapiExcluded" to runProps.getProperty("openapiExcluded", "false"),
                    "testsTotal" to runProps.getProperty("testsTotal", "0"),
                    "testsPassed" to runProps.getProperty("testsPassed", "0"),
                    "testsFailed" to runProps.getProperty("testsFailed", ""),
                    "testsSkipped" to runProps.getProperty("testsSkipped", "0"),
                    "recordedAtEpochMs" to System.currentTimeMillis().toString(),
                )
                storeProperties(manifestFile, manifest, "Flow-Cortex JaCoCo execution manifest")
            }
        }

        val mainClassDirsProvider = project.provider {
            project.extensions.getByType(SourceSetContainer::class.java)
                .named(SourceSet.MAIN_SOURCE_SET_NAME).get().output.classesDirs.files.toList()
        }

        testTaskProvider.configure {
            val testTask = this
            outputs.file(runMetaFileProvider)
            finalizedBy(manifestTask)
            var capturedClassDirs: List<File> = emptyList()
            doFirst {
                runMetaFileProvider.get().asFile.delete()
                manifestFileProvider.get().asFile.delete()
                capturedClassDirs = mainClassDirsProvider.get()
            }
            addTestListener(object : TestListener {
                override fun beforeSuite(suite: TestDescriptor) {
                    // Metadata is recorded once for the root suite in afterSuite.
                }

                override fun beforeTest(testDescriptor: TestDescriptor) {
                    // Metadata is recorded once for the root suite in afterSuite.
                }

                override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {
                    // Metadata is recorded once for the root suite in afterSuite.
                }

                override fun afterSuite(suite: TestDescriptor, result: TestResult) {
                    if (suite.parent != null) return
                    val classification = classifyTestExecution(project, testTask)
                    val classDirs = capturedClassDirs.ifEmpty { mainClassDirsProvider.get() }
                    val runMeta = linkedMapOf(
                        "projectPath" to project.path,
                        "taskName" to testTask.name,
                        "runClassIdentitySha256" to computeClassIdentitySha256(classDirs),
                        "sliceKind" to classification.sliceKind,
                        "filtered" to classification.filtered.toString(),
                        "filterPatterns" to classification.filterPatterns.joinToString(","),
                        "shardIndex" to (classification.shardIndex?.toString() ?: ""),
                        "shardTotal" to (classification.shardTotal?.toString() ?: ""),
                        "openapiExcluded" to classification.openapiExcluded.toString(),
                        "testsTotal" to result.testCount.toString(),
                        "testsPassed" to result.successfulTestCount.toString(),
                        "testsFailed" to result.failedTestCount.toString(),
                        "testsSkipped" to result.skippedTestCount.toString(),
                    )
                    storeProperties(
                        runMetaFileProvider.get().asFile,
                        runMeta,
                        "Flow-Cortex JaCoCo test run metadata",
                    )
                }
            })
        }

        return manifestTask
    }

    /**
     * Synchronizes both jacocoTestReport and jacocoTestCoverageVerification for modules
     * whose integration tests live in :boot:app (:modules:content, :modules:trash).
     */
    fun configureCombinedAppJacocoException(project: Project) {
        project.extensions.extraProperties.set(EXTRA_GATE_SOURCE, GATE_SOURCE_COMBINED_APP)
        val mergedMode = useMergedAppJacoco(project)
        val ownExecFile = project.provider { File(moduleJacocoDir(project, mergedMode), "test.exec") }
        val appProject = project.project(BOOT_APP_PATH)
        val manifestTask = project.tasks.named(manifestTaskNameFor("test"))

        // Running `:modules:<m>:test` alone stays fast and does not boot `:boot:app:test`.
        project.tasks.named("test", Test::class.java).configure {
            setFinalizedBy(listOf(manifestTask))
        }

        val verifyOwnExecPresent = project.tasks.register("verifyModuleJacocoExecPresent") {
            description = "Fails if ${project.path} has own test sources but no test.exec before merged JaCoCo verification."
            group = "verification"
            doLast {
                if (!hasTestSources(project)) return@doLast
                val execFile = ownExecFile.get()
                if (!execFile.isFile || execFile.length() == 0L) {
                    throw GradleException("Missing or empty JaCoCo execution data file: ${execFile.absolutePath}")
                }
            }
        }

        val combinedExecFiles: FileCollection = if (mergedMode) {
            val mergedAppExecs = appProject.fileTree(appProject.layout.buildDirectory.dir("jacoco-merged")) {
                include("**/*.exec")
            }
            project.files(
                project.provider { listOf(ownExecFile.get()).filter { it.isFile } },
                mergedAppExecs,
            )
        } else {
            val appTestExec = appProject.layout.buildDirectory.asFile.map { File(it, "jacoco/test.exec") }
            val appMultiExec = appProject.layout.buildDirectory.asFile.map { File(it, "jacoco/multiInstanceTest.exec") }
            project.files(
                project.provider {
                    listOf(ownExecFile.get(), appTestExec.get(), appMultiExec.get()).filter { it.isFile }
                },
            )
        }

        val targetDeps: List<Any> = if (mergedMode) {
            listOf(
                project.tasks.named("classes"),
                verifyOwnExecPresent,
                ":boot:app:verifyMergedJacocoInputs",
            )
        } else {
            listOf(
                project.tasks.named("test"),
                ":boot:app:test",
                ":boot:app:multiInstanceTest",
            )
        }

        project.tasks.named("jacocoTestReport", JacocoReport::class.java).configure {
            setDependsOn(targetDeps)
            executionData.setFrom(combinedExecFiles)
            classDirectories.setFrom(filteredMainClassTrees(project))
            reports {
                xml.required.set(true)
                html.required.set(true)
            }
        }

        project.tasks.named("jacocoTestCoverageVerification", JacocoCoverageVerification::class.java).configure {
            setDependsOn(targetDeps)
            executionData.setFrom(combinedExecFiles)
            classDirectories.setFrom(filteredMainClassTrees(project))
        }
    }

    private data class ExecutionClassification(
        val sliceKind: String,
        val filtered: Boolean,
        val filterPatterns: List<String>,
        val shardIndex: Int?,
        val shardTotal: Int?,
        val openapiExcluded: Boolean,
    )

    private data class ShardMetadata(
        val index: Int?,
        val total: Int?,
        val openapiExcluded: Boolean,
    )

    private fun readShardMetadata(testTask: Test): ShardMetadata {
        val extraProps = testTask.extensions.extraProperties
        val shardIndex = if (extraProps.has(EXTRA_SHARD_INDEX)) extraProps.get(EXTRA_SHARD_INDEX) as? Int else null
        val shardTotal = if (extraProps.has(EXTRA_SHARD_TOTAL)) extraProps.get(EXTRA_SHARD_TOTAL) as? Int else null
        val openapiExcluded = extraProps.has(EXTRA_OPENAPI_EXCLUDED) &&
            (extraProps.get(EXTRA_OPENAPI_EXCLUDED) as? Boolean) == true
        return ShardMetadata(shardIndex, shardTotal, openapiExcluded)
    }

    private fun collectFilterPatterns(
        allFilterIncludes: List<String>,
        filterExcludes: Set<String>,
        testTask: Test,
        hasExtraIncludes: Boolean,
        hasExtraExcludes: Boolean,
    ): List<String> = buildList {
        addAll(allFilterIncludes)
        filterExcludes.sorted().forEach { add("exclude:$it") }
        if (hasExtraIncludes) testTask.includes.sorted().forEach { add("include:$it") }
        if (hasExtraExcludes) testTask.excludes.sorted().forEach { add("excludeFile:$it") }
    }

    private fun isOpenApiOnlyRun(
        project: Project,
        testTask: Test,
        allFilterIncludes: List<String>,
        noOtherFilters: Boolean,
    ): Boolean =
        project.path == BOOT_APP_PATH &&
            testTask.name == "test" &&
            allFilterIncludes == listOf(OPENAPI_SNAPSHOT_TEST_CLASS) &&
            noOtherFilters

    private fun classifyTestExecution(project: Project, testTask: Test): ExecutionClassification {
        val shard = readShardMetadata(testTask)
        val cliIncludes = commandLineIncludePatterns(testTask)
            ?: return ExecutionClassification(SLICE_FILTERED, true, listOf("unknown CLI filters"), shard.index, shard.total, shard.openapiExcluded)

        val filterExcludes = testTask.filter.excludePatterns
        val allFilterIncludes = (cliIncludes + testTask.filter.includePatterns).sorted()
        val hasExtraIncludes = shard.total == null && testTask.includes.isNotEmpty()
        val hasExtraExcludes = testTask.excludes.isNotEmpty()
        val hasFilterPatterns = allFilterIncludes.isNotEmpty() || filterExcludes.isNotEmpty()
        val allPatterns = collectFilterPatterns(allFilterIncludes, filterExcludes, testTask, hasExtraIncludes, hasExtraExcludes)

        if (shard.index != null && shard.total != null) {
            val filtered = hasFilterPatterns || hasExtraExcludes
            val kind = if (filtered) SLICE_FILTERED else SLICE_SHARD
            val patterns = if (filtered) allPatterns else emptyList()
            return ExecutionClassification(kind, filtered, patterns, shard.index, shard.total, shard.openapiExcluded)
        }

        val noOtherFilters = filterExcludes.isEmpty() && !hasExtraIncludes && !hasExtraExcludes
        if (isOpenApiOnlyRun(project, testTask, allFilterIncludes, noOtherFilters)) {
            return ExecutionClassification(SLICE_OPENAPI_ONLY, true, allPatterns, null, null, false)
        }

        val isFiltered = hasFilterPatterns || hasExtraIncludes || hasExtraExcludes
        val kind = if (isFiltered) SLICE_FILTERED else SLICE_FULL
        val patterns = if (isFiltered) allPatterns else emptyList()
        return ExecutionClassification(kind, isFiltered, patterns, null, null, false)
    }

    private fun commandLineIncludePatterns(testTask: Test): Set<String>? =
        try {
            val filter = testTask.filter
            val patterns = filter.javaClass.getMethod("getCommandLineIncludePatterns").invoke(filter)
            (patterns as? Collection<*>)?.map { it.toString() }?.toSet()
        } catch (_: ReflectiveOperationException) {
            null
        }

    private fun escapePropertyKey(key: String): String =
        key.replace("\\", "\\\\").replace("=", "\\=").replace(":", "\\:").replace(" ", "\\ ")

    private fun escapePropertyValue(value: String): String =
        value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")
}

abstract class WriteJacocoManifestTask : DefaultTask()
