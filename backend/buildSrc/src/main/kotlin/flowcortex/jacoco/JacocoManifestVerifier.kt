package flowcortex.jacoco

import java.io.File
import org.gradle.api.Project

enum class CoverageVerdict {
    FULL,
    PARTIAL,
    INVALID,
}

data class VerifiedExecEntry(
    val execFile: File,
    val manifestFile: File,
    val projectPath: String,
    val taskName: String,
    val sliceKind: String,
    val filtered: Boolean,
    val filterPatterns: String,
    val shardIndex: Int?,
    val shardTotal: Int?,
    val openapiExcluded: Boolean,
    val testsTotal: Long,
    val testsPassed: Long,
    val testsFailed: Long,
    val testsSkipped: Long,
)

data class ProjectVerification(
    val projectPath: String,
    val gateSource: String,
    val gateMinimum: java.math.BigDecimal,
    val hasOwnTests: Boolean,
    val standaloneExecFiles: List<File>,
    val entries: List<VerifiedExecEntry>,
    val gaps: List<String>,
    val invalidReasons: List<String>,
) {
    val hasStandaloneExec: Boolean get() = standaloneExecFiles.isNotEmpty()
    val hasFilteredEntry: Boolean get() = entries.any {
        it.sliceKind == FlowCortexJacoco.SLICE_FILTERED ||
            (it.filtered && it.sliceKind != FlowCortexJacoco.SLICE_OPENAPI_ONLY)
    }
}

data class VerificationResult(
    val verdict: CoverageVerdict,
    val gitHeadSha: String,
    val gitShaSource: String,
    val mergedMode: Boolean,
    val projects: List<ProjectVerification>,
    val allValidExecFiles: List<File>,
    val gaps: List<String>,
    val invalidReasons: List<String>,
) {
    fun projectByPath(path: String): ProjectVerification? = projects.firstOrNull { it.projectPath == path }
}

object JacocoManifestVerifier {

    fun verifyAll(rootProject: Project, javaProjects: List<Project>, mergedMode: Boolean): VerificationResult {
        val (expectedSha, shaSource) = FlowCortexJacoco.resolveGitHeadSha(rootProject.projectDir)
        val projectResults = mutableListOf<ProjectVerification>()
        val allExecFiles = mutableListOf<File>()
        val allGaps = mutableListOf<String>()
        val allInvalids = mutableListOf<String>()

        if (expectedSha == "unknown") {
            allInvalids.add("Unable to resolve current Git HEAD SHA for manifest verification.")
        }

        for (project in javaProjects) {
            val pv = if (project.path == ":boot:app") {
                verifyBootApp(project, expectedSha, mergedMode)
            } else {
                verifyStandardModule(project, expectedSha, mergedMode)
            }
            projectResults.add(pv)
            allExecFiles.addAll(pv.standaloneExecFiles)
            allGaps.addAll(pv.gaps)
            allInvalids.addAll(pv.invalidReasons)
        }

        if (allExecFiles.isEmpty() && allInvalids.isEmpty()) {
            allInvalids.add("No usable verified JaCoCo .exec files found across any discovered Java project.")
        }

        val verdict = when {
            allInvalids.isNotEmpty() -> CoverageVerdict.INVALID
            allGaps.isNotEmpty() -> CoverageVerdict.PARTIAL
            else -> CoverageVerdict.FULL
        }

        return VerificationResult(
            verdict = verdict,
            gitHeadSha = expectedSha,
            gitShaSource = shaSource,
            mergedMode = mergedMode,
            projects = projectResults,
            allValidExecFiles = allExecFiles.distinctBy { it.canonicalPath },
            gaps = allGaps,
            invalidReasons = allInvalids,
        )
    }

    private fun verifyStandardModule(
        project: Project,
        expectedSha: String,
        mergedMode: Boolean,
    ): ProjectVerification {
        val jacocoDir = FlowCortexJacoco.moduleJacocoDir(project, mergedMode)
        val execFile = File(jacocoDir, "test.exec")
        val manifestFile = File(jacocoDir, "test.manifest.properties")
        val expectedClassHash = FlowCortexJacoco.computeClassIdentitySha256(project)
        val gateSource = FlowCortexJacoco.gateSourceLabel(project, mergedMode)
        val gateMin = FlowCortexJacoco.configuredLineMinimum(project, mergedMode)
        val hasOwnTests = FlowCortexJacoco.hasTestSources(project)

        val gaps = mutableListOf<String>()
        val invalids = mutableListOf<String>()
        val entries = mutableListOf<VerifiedExecEntry>()
        val validExecs = mutableListOf<File>()

        if (!execFile.exists() && !manifestFile.exists()) {
            if (hasOwnTests || gateSource != FlowCortexJacoco.GATE_SOURCE_COMBINED_APP) {
                gaps.add("${project.path}: missing execution data (${execFile.relativeToOrSelf(project.rootProject.projectDir).invariantSeparatorsPath})")
            }
        } else if (!execFile.exists() && manifestFile.exists()) {
            invalids.add("${project.path}: manifest exists without paired test.exec")
        } else {
            val verified = verifyPair(
                projectPath = project.path,
                execFile = execFile,
                manifestFile = manifestFile,
                expectedSha = expectedSha,
                expectedClassHash = expectedClassHash,
                gaps = gaps,
                invalids = invalids,
            )
            if (verified != null) {
                entries.add(verified)
                validExecs.add(execFile)
                if (verified.sliceKind != FlowCortexJacoco.SLICE_FULL || verified.filtered) {
                    val detail = verified.filterPatterns.ifBlank { verified.sliceKind }
                    gaps.add("${project.path}: filtered or partial test run ($detail)")
                }
            }
        }

        return ProjectVerification(
            projectPath = project.path,
            gateSource = gateSource,
            gateMinimum = gateMin,
            hasOwnTests = hasOwnTests,
            standaloneExecFiles = validExecs,
            entries = entries,
            gaps = gaps,
            invalidReasons = invalids,
        )
    }

    private fun verifyBootApp(
        project: Project,
        expectedSha: String,
        mergedMode: Boolean,
    ): ProjectVerification {
        val expectedClassHash = FlowCortexJacoco.computeClassIdentitySha256(project)
        val gateSource = FlowCortexJacoco.gateSourceLabel(project, mergedMode)
        val gateMin = FlowCortexJacoco.configuredLineMinimum(project, mergedMode)
        val gaps = mutableListOf<String>()
        val invalids = mutableListOf<String>()
        val entries = mutableListOf<VerifiedExecEntry>()
        val validExecs = mutableListOf<File>()

        if (mergedMode) {
            verifyMergedBootAppFiles(project, expectedSha, expectedClassHash, entries, validExecs, gaps, invalids)
        } else {
            verifyLocalBootAppFiles(project, expectedSha, expectedClassHash, entries, validExecs, gaps, invalids)
        }

        return ProjectVerification(
            projectPath = project.path,
            gateSource = gateSource,
            gateMinimum = gateMin,
            hasOwnTests = FlowCortexJacoco.hasTestSources(project),
            standaloneExecFiles = validExecs,
            entries = entries,
            gaps = gaps,
            invalidReasons = invalids,
        )
    }

    private fun verifyLocalBootAppFiles(
        project: Project,
        expectedSha: String,
        expectedClassHash: String,
        entries: MutableList<VerifiedExecEntry>,
        validExecs: MutableList<File>,
        gaps: MutableList<String>,
        invalids: MutableList<String>,
    ) {
        val jacocoDir = File(project.layout.buildDirectory.asFile.get(), "jacoco")
        val requiredTasks = listOf("test", "multiInstanceTest")
        for (taskName in requiredTasks) {
            val execFile = File(jacocoDir, "$taskName.exec")
            val manifestFile = File(jacocoDir, "$taskName.manifest.properties")
            if (!execFile.exists() && !manifestFile.exists()) {
                gaps.add(":boot:app:$taskName: missing execution data (build/jacoco/$taskName.exec)")
                continue
            }
            if (!execFile.exists()) {
                invalids.add(":boot:app:$taskName: manifest exists without paired $taskName.exec")
                continue
            }
            val verified = verifyPair(
                projectPath = project.path,
                execFile = execFile,
                manifestFile = manifestFile,
                expectedSha = expectedSha,
                expectedClassHash = expectedClassHash,
                gaps = gaps,
                invalids = invalids,
            ) ?: continue
            entries.add(verified)
            validExecs.add(execFile)
            if (verified.sliceKind != FlowCortexJacoco.SLICE_FULL || verified.filtered) {
                val detail = verified.filterPatterns.ifBlank {
                    if (verified.shardTotal != null) "shard ${verified.shardIndex}/${verified.shardTotal}" else verified.sliceKind
                }
                gaps.add(":boot:app:$taskName: filtered or sharded local run ($detail)")
            }
        }
    }

    private fun verifyMergedBootAppFiles(
        project: Project,
        expectedSha: String,
        expectedClassHash: String,
        entries: MutableList<VerifiedExecEntry>,
        validExecs: MutableList<File>,
        gaps: MutableList<String>,
        invalids: MutableList<String>,
    ) {
        val mergedDir = File(project.layout.buildDirectory.asFile.get(), "jacoco-merged")
        if (!mergedDir.isDirectory) {
            invalids.add(":boot:app: merged JaCoCo directory does not exist (${mergedDir.absolutePath})")
            return
        }

        val execFiles = mergedDir.walkTopDown().filter { it.isFile && it.name.endsWith(".exec") }.sortedBy { it.path }.toList()
        val manifestFiles = mergedDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".manifest.properties") }
            .sortedBy { it.path }
            .toList()

        if (execFiles.isEmpty()) {
            invalids.add(":boot:app: no .exec files found under ${mergedDir.absolutePath}")
            return
        }

        val execPaths = execFiles.map { it.canonicalPath }.toSet()
        for (manifestFile in manifestFiles) {
            val pairedExec = File(manifestFile.parentFile, manifestFile.name.removeSuffix(".manifest.properties") + ".exec")
            if (pairedExec.canonicalPath !in execPaths) {
                invalids.add(":boot:app: orphan manifest without .exec (${manifestFile.relativeTo(mergedDir).invariantSeparatorsPath})")
            }
        }

        for (execFile in execFiles) {
            val manifestFile = File(execFile.parentFile, execFile.name.removeSuffix(".exec") + ".manifest.properties")
            val verified = verifyPair(
                projectPath = project.path,
                execFile = execFile,
                manifestFile = manifestFile,
                expectedSha = expectedSha,
                expectedClassHash = expectedClassHash,
                gaps = gaps,
                invalids = invalids,
                execLabel = execFile.relativeTo(mergedDir).invariantSeparatorsPath,
            )
            if (verified != null) {
                entries.add(verified)
                validExecs.add(execFile)
            }
        }

        verifyMergedBootAppCompleteness(entries, gaps, invalids)
    }

    private fun verifyMergedBootAppCompleteness(
        entries: List<VerifiedExecEntry>,
        gaps: MutableList<String>,
        invalids: MutableList<String>,
    ) {
        val multiEntries = entries.filter { it.taskName == "multiInstanceTest" }
        if (multiEntries.isEmpty()) {
            gaps.add(":boot:app: missing multiInstanceTest execution data in jacoco-merged")
        } else {
            val filteredMulti = multiEntries.filter { it.sliceKind != FlowCortexJacoco.SLICE_FULL || it.filtered }
            for (bad in filteredMulti) {
                gaps.add(":boot:app:multiInstanceTest: filtered run (${bad.filterPatterns.ifBlank { bad.sliceKind }})")
            }
        }

        val testEntries = entries.filter { it.taskName == "test" }
        if (testEntries.isEmpty()) {
            gaps.add(":boot:app: missing :boot:app:test execution data in jacoco-merged")
            return
        }

        val filteredUnexpected = testEntries.filter { it.sliceKind == FlowCortexJacoco.SLICE_FILTERED }
        for (bad in filteredUnexpected) {
            gaps.add(":boot:app:test: unexpected filtered slice (${bad.filterPatterns.ifBlank { bad.execFile.name }})")
        }

        val fullEntries = testEntries.filter { it.sliceKind == FlowCortexJacoco.SLICE_FULL && !it.filtered }
        if (fullEntries.isNotEmpty()) {
            return
        }

        val shardEntries = testEntries.filter { it.sliceKind == FlowCortexJacoco.SLICE_SHARD }
        if (shardEntries.isEmpty()) {
            gaps.add(":boot:app:test: no full run or shard set present (only ${testEntries.map { it.sliceKind }.distinct().joinToString()})")
            return
        }

        val totals = shardEntries.mapNotNull { it.shardTotal }.distinct()
        if (totals.size != 1 || totals.first() <= 0) {
            invalids.add(":boot:app:test: inconsistent or invalid shardTotal across shards ($totals)")
            return
        }
        val expectedTotal = totals.first()
        val seenIndices = mutableSetOf<Int>()
        for (shard in shardEntries) {
            val idx = shard.shardIndex
            if (idx == null || idx !in 0 until expectedTotal) {
                invalids.add(":boot:app:test: shard index $idx out of range 0..${expectedTotal - 1}")
                continue
            }
            if (!seenIndices.add(idx)) {
                invalids.add(":boot:app:test: duplicate shard index $idx/$expectedTotal")
            }
        }
        val missingShards = (0 until expectedTotal).filter { it !in seenIndices }
        if (missingShards.isNotEmpty()) {
            gaps.add(":boot:app:test: missing shard(s) ${missingShards.joinToString(",")} of $expectedTotal")
        }

        val requiresOpenApi = shardEntries.any { it.openapiExcluded }
        if (requiresOpenApi) {
            val hasOpenApi = testEntries.any {
                it.sliceKind == FlowCortexJacoco.SLICE_OPENAPI_ONLY &&
                    it.filterPatterns == FlowCortexJacoco.OPENAPI_SNAPSHOT_TEST_CLASS
            }
            if (!hasOpenApi) {
                gaps.add(":boot:app:test: shards excluded OpenApiSnapshotTest and dedicated OpenApiSnapshotTest slice is missing")
            }
        }
    }

    private fun verifyPair(
        projectPath: String,
        execFile: File,
        manifestFile: File,
        expectedSha: String,
        expectedClassHash: String,
        gaps: MutableList<String>,
        invalids: MutableList<String>,
        execLabel: String = execFile.name,
    ): VerifiedExecEntry? {
        val label = "$projectPath ($execLabel)"
        if (!execFile.isFile || execFile.length() == 0L) {
            invalids.add("$label: missing or empty .exec file")
            return null
        }
        if (!FlowCortexJacoco.isValidJacocoExecHeader(execFile)) {
            invalids.add("$label: corrupt or invalid JaCoCo binary header")
            return null
        }
        if (!manifestFile.isFile) {
            gaps.add("$label: missing manifest file (${manifestFile.name}); unverified .exec skipped")
            return null
        }

        val props = try {
            FlowCortexJacoco.loadProperties(manifestFile)
        } catch (ex: Exception) {
            invalids.add("$label: unreadable manifest (${ex.message})")
            return null
        }

        val startInvalids = invalids.size
        val schema = props.getProperty("schemaVersion", "")
        if (schema != FlowCortexJacoco.MANIFEST_SCHEMA_VERSION) {
            invalids.add("$label: unsupported manifest schemaVersion '$schema'")
        }
        val manifestProject = props.getProperty("projectPath", "")
        if (manifestProject != projectPath) {
            invalids.add("$label: manifest projectPath '$manifestProject' != '$projectPath'")
        }
        val manifestSha = props.getProperty("gitHeadSha", "")
        if (expectedSha != "unknown" && manifestSha != expectedSha) {
            invalids.add("$label: gitHeadSha mismatch (manifest='$manifestSha', current='$expectedSha')")
        }
        val manifestClassHash = props.getProperty("classIdentitySha256", "")
        if (manifestClassHash != expectedClassHash) {
            invalids.add("$label: class identity mismatch (manifest='$manifestClassHash', current='$expectedClassHash')")
        }
        val expectedSize = props.getProperty("execSizeBytes", "").toLongOrNull()
        if (expectedSize == null || expectedSize != execFile.length()) {
            invalids.add("$label: exec size mismatch (manifest='$expectedSize', actual='${execFile.length()}')")
        }
        val manifestExecSha = props.getProperty("execSha256", "")
        val actualExecSha = FlowCortexJacoco.sha256Hex(execFile)
        if (manifestExecSha != actualExecSha) {
            invalids.add("$label: exec SHA-256 mismatch (manifest='$manifestExecSha', actual='$actualExecSha')")
        }
        if (props.getProperty("execHeaderValid", "false") != "true") {
            invalids.add("$label: manifest recorded invalid JaCoCo exec header")
        }
        if (props.getProperty("taskName") != execFile.nameWithoutExtension ||
            props.getProperty("execFile") != execFile.name
        ) {
            invalids.add("$label: manifest does not match the test suite")
        }
        val kind = props.getProperty("sliceKind")
        val filtered = props.getProperty("filtered")?.toBooleanStrictOrNull()
        if (kind == null || filtered == null || kind !in setOf(
                FlowCortexJacoco.SLICE_FULL, FlowCortexJacoco.SLICE_SHARD,
                FlowCortexJacoco.SLICE_FILTERED, FlowCortexJacoco.SLICE_OPENAPI_ONLY,
            )
        ) {
            invalids.add("$label: missing or invalid test selection metadata")
            return null
        }
        val testsFailed = props.getProperty("testsFailed")?.toLongOrNull() ?: -1L
        val testsTotal = props.getProperty("testsTotal")?.toLongOrNull() ?: -1L
        val testsPassed = props.getProperty("testsPassed")?.toLongOrNull() ?: -1L
        val testsSkipped = props.getProperty("testsSkipped")?.toLongOrNull() ?: -1L
        if (testsPassed <= 0 || testsSkipped < 0 || testsTotal != testsPassed + testsFailed + testsSkipped) {
            invalids.add("$label: no passing tests or inconsistent test counts")
        }
        if (testsFailed != 0L) {
            invalids.add("$label: test suite had $testsFailed failed test(s)")
        }

        if (invalids.size > startInvalids) {
            return null
        }

        return VerifiedExecEntry(
            execFile = execFile,
            manifestFile = manifestFile,
            projectPath = manifestProject,
            taskName = props.getProperty("taskName", ""),
            sliceKind = kind,
            filtered = filtered,
            filterPatterns = props.getProperty("filterPatterns", ""),
            shardIndex = props.getProperty("shardIndex", "").toIntOrNull(),
            shardTotal = props.getProperty("shardTotal", "").toIntOrNull(),
            openapiExcluded = props.getProperty("openapiExcluded", "false").toBoolean(),
            testsTotal = props.getProperty("testsTotal", "0").toLongOrNull() ?: 0L,
            testsPassed = props.getProperty("testsPassed", "0").toLongOrNull() ?: 0L,
            testsFailed = testsFailed,
            testsSkipped = props.getProperty("testsSkipped", "0").toLongOrNull() ?: 0L,
        )
    }
}
