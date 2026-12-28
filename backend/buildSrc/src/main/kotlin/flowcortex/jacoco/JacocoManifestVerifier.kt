package flowcortex.jacoco

import java.io.File
import java.util.Properties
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

private class ProjectCheckContext(
    val projectPath: String,
    val expectedSha: String,
    val expectedClassHash: String,
    val entries: MutableList<VerifiedExecEntry> = mutableListOf(),
    val validExecs: MutableList<File> = mutableListOf(),
    val gaps: MutableList<String> = mutableListOf(),
    val invalids: MutableList<String> = mutableListOf(),
)

private data class TestCounts(
    val total: Long,
    val passed: Long,
    val failed: Long,
    val skipped: Long,
)

object JacocoManifestVerifier {

    private val VALID_SLICE_KINDS = setOf(
        FlowCortexJacoco.SLICE_FULL,
        FlowCortexJacoco.SLICE_SHARD,
        FlowCortexJacoco.SLICE_FILTERED,
        FlowCortexJacoco.SLICE_OPENAPI_ONLY,
    )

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
            val pv = if (project.path == FlowCortexJacoco.BOOT_APP_PATH) {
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
        val manifestFile = File(jacocoDir, "test${FlowCortexJacoco.MANIFEST_SUFFIX}")
        val gateSource = FlowCortexJacoco.gateSourceLabel(project, mergedMode)
        val gateMin = FlowCortexJacoco.configuredLineMinimum(project, mergedMode)
        val hasOwnTests = FlowCortexJacoco.hasTestSources(project)
        val ctx = ProjectCheckContext(
            projectPath = project.path,
            expectedSha = expectedSha,
            expectedClassHash = FlowCortexJacoco.computeClassIdentitySha256(project),
        )

        if (!execFile.exists() && !manifestFile.exists()) {
            if (hasOwnTests || gateSource != FlowCortexJacoco.GATE_SOURCE_COMBINED_APP) {
                val rel = execFile.relativeToOrSelf(project.rootProject.projectDir).invariantSeparatorsPath
                ctx.gaps.add("${project.path}: missing execution data ($rel)")
            }
        } else if (!execFile.exists()) {
            ctx.invalids.add("${project.path}: manifest exists without paired test.exec")
        } else {
            val verified = recordVerifiedPair(ctx, execFile, manifestFile)
            if (verified != null && isFilteredOrPartial(verified)) {
                val detail = verified.filterPatterns.ifBlank { verified.sliceKind }
                ctx.gaps.add("${project.path}: filtered or partial test run ($detail)")
            }
        }

        return toProjectVerification(project, gateSource, gateMin, hasOwnTests, ctx)
    }

    private fun verifyBootApp(
        project: Project,
        expectedSha: String,
        mergedMode: Boolean,
    ): ProjectVerification {
        val gateSource = FlowCortexJacoco.gateSourceLabel(project, mergedMode)
        val gateMin = FlowCortexJacoco.configuredLineMinimum(project, mergedMode)
        val ctx = ProjectCheckContext(
            projectPath = project.path,
            expectedSha = expectedSha,
            expectedClassHash = FlowCortexJacoco.computeClassIdentitySha256(project),
        )

        if (mergedMode) {
            verifyMergedBootAppFiles(project, ctx)
        } else {
            verifyLocalBootAppFiles(project, ctx)
        }

        return toProjectVerification(project, gateSource, gateMin, FlowCortexJacoco.hasTestSources(project), ctx)
    }

    private fun toProjectVerification(
        project: Project,
        gateSource: String,
        gateMin: java.math.BigDecimal,
        hasOwnTests: Boolean,
        ctx: ProjectCheckContext,
    ): ProjectVerification = ProjectVerification(
        projectPath = project.path,
        gateSource = gateSource,
        gateMinimum = gateMin,
        hasOwnTests = hasOwnTests,
        standaloneExecFiles = ctx.validExecs,
        entries = ctx.entries,
        gaps = ctx.gaps,
        invalidReasons = ctx.invalids,
    )

    private fun verifyLocalBootAppFiles(project: Project, ctx: ProjectCheckContext) {
        val jacocoDir = File(project.layout.buildDirectory.asFile.get(), "jacoco")
        for (taskName in listOf("test", "multiInstanceTest")) {
            val execFile = File(jacocoDir, "$taskName.exec")
            val manifestFile = File(jacocoDir, "$taskName${FlowCortexJacoco.MANIFEST_SUFFIX}")
            if (!execFile.exists() && !manifestFile.exists()) {
                ctx.gaps.add("${FlowCortexJacoco.BOOT_APP_PATH}:$taskName: missing execution data (build/jacoco/$taskName.exec)")
                continue
            }
            if (!execFile.exists()) {
                ctx.invalids.add("${FlowCortexJacoco.BOOT_APP_PATH}:$taskName: manifest exists without paired $taskName.exec")
                continue
            }
            val verified = recordVerifiedPair(ctx, execFile, manifestFile) ?: continue
            if (isFilteredOrPartial(verified)) {
                val detail = verified.filterPatterns.ifBlank {
                    if (verified.shardTotal != null) "shard ${verified.shardIndex}/${verified.shardTotal}" else verified.sliceKind
                }
                ctx.gaps.add("${FlowCortexJacoco.BOOT_APP_PATH}:$taskName: filtered or sharded local run ($detail)")
            }
        }
    }

    private fun verifyMergedBootAppFiles(project: Project, ctx: ProjectCheckContext) {
        val mergedDir = File(project.layout.buildDirectory.asFile.get(), "jacoco-merged")
        if (!mergedDir.isDirectory) {
            ctx.invalids.add("${FlowCortexJacoco.BOOT_APP_PATH}: merged JaCoCo directory does not exist (${mergedDir.absolutePath})")
            return
        }

        val execFiles = mergedDir.walkTopDown().filter { it.isFile && it.name.endsWith(".exec") }.sortedBy { it.path }.toList()
        val manifestFiles = mergedDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(FlowCortexJacoco.MANIFEST_SUFFIX) }
            .sortedBy { it.path }
            .toList()

        if (execFiles.isEmpty()) {
            ctx.invalids.add("${FlowCortexJacoco.BOOT_APP_PATH}: no .exec files found under ${mergedDir.absolutePath}")
            return
        }

        val execPaths = execFiles.map { it.canonicalPath }.toSet()
        for (manifestFile in manifestFiles) {
            val pairedExec = File(manifestFile.parentFile, manifestFile.name.removeSuffix(FlowCortexJacoco.MANIFEST_SUFFIX) + ".exec")
            if (pairedExec.canonicalPath !in execPaths) {
                val rel = manifestFile.relativeTo(mergedDir).invariantSeparatorsPath
                ctx.invalids.add("${FlowCortexJacoco.BOOT_APP_PATH}: orphan manifest without .exec ($rel)")
            }
        }

        for (execFile in execFiles) {
            val manifestFile = File(execFile.parentFile, execFile.name.removeSuffix(".exec") + FlowCortexJacoco.MANIFEST_SUFFIX)
            val label = execFile.relativeTo(mergedDir).invariantSeparatorsPath
            recordVerifiedPair(ctx, execFile, manifestFile, label)
        }

        verifyMergedBootAppCompleteness(ctx.entries, ctx.gaps, ctx.invalids)
    }

    private fun recordVerifiedPair(
        ctx: ProjectCheckContext,
        execFile: File,
        manifestFile: File,
        execLabel: String = execFile.name,
    ): VerifiedExecEntry? {
        val verified = verifyPair(ctx, execFile, manifestFile, execLabel) ?: return null
        ctx.entries.add(verified)
        ctx.validExecs.add(execFile)
        return verified
    }

    private fun isFilteredOrPartial(entry: VerifiedExecEntry): Boolean =
        entry.sliceKind != FlowCortexJacoco.SLICE_FULL || entry.filtered

    private fun verifyMergedBootAppCompleteness(
        entries: List<VerifiedExecEntry>,
        gaps: MutableList<String>,
        invalids: MutableList<String>,
    ) {
        verifyMultiInstanceEntries(entries.filter { it.taskName == "multiInstanceTest" }, gaps)

        val testEntries = entries.filter { it.taskName == "test" }
        if (testEntries.isEmpty()) {
            gaps.add("${FlowCortexJacoco.BOOT_APP_PATH}: missing :boot:app:test execution data in jacoco-merged")
            return
        }

        testEntries
            .filter { it.sliceKind == FlowCortexJacoco.SLICE_FILTERED }
            .forEach { bad ->
                val detail = bad.filterPatterns.ifBlank { bad.execFile.name }
                gaps.add("${FlowCortexJacoco.BOOT_APP_PATH}:test: unexpected filtered slice ($detail)")
            }

        if (testEntries.any { it.sliceKind == FlowCortexJacoco.SLICE_FULL && !it.filtered }) {
            return
        }

        val shardEntries = testEntries.filter { it.sliceKind == FlowCortexJacoco.SLICE_SHARD }
        if (shardEntries.isEmpty()) {
            val kinds = testEntries.map { it.sliceKind }.distinct().joinToString()
            gaps.add("${FlowCortexJacoco.BOOT_APP_PATH}:test: no full run or shard set present (only $kinds)")
            return
        }

        verifyShardSet(testEntries, shardEntries, gaps, invalids)
    }

    private fun verifyMultiInstanceEntries(
        multiEntries: List<VerifiedExecEntry>,
        gaps: MutableList<String>,
    ) {
        if (multiEntries.isEmpty()) {
            gaps.add("${FlowCortexJacoco.BOOT_APP_PATH}: missing multiInstanceTest execution data in jacoco-merged")
            return
        }
        multiEntries.filter(::isFilteredOrPartial).forEach { bad ->
            val detail = bad.filterPatterns.ifBlank { bad.sliceKind }
            gaps.add("${FlowCortexJacoco.BOOT_APP_PATH}:multiInstanceTest: filtered run ($detail)")
        }
    }

    private fun verifyShardSet(
        testEntries: List<VerifiedExecEntry>,
        shardEntries: List<VerifiedExecEntry>,
        gaps: MutableList<String>,
        invalids: MutableList<String>,
    ) {
        val totals = shardEntries.mapNotNull { it.shardTotal }.distinct()
        if (totals.size != 1 || totals.first() <= 0) {
            invalids.add("${FlowCortexJacoco.BOOT_APP_PATH}:test: inconsistent or invalid shardTotal across shards ($totals)")
            return
        }
        val expectedTotal = totals.first()
        val seenIndices = collectValidShardIndices(shardEntries, expectedTotal, invalids)
        val missingShards = (0 until expectedTotal).filter { it !in seenIndices }
        if (missingShards.isNotEmpty()) {
            gaps.add("${FlowCortexJacoco.BOOT_APP_PATH}:test: missing shard(s) ${missingShards.joinToString(",")} of $expectedTotal")
        }

        if (shardEntries.any { it.openapiExcluded } && !hasDedicatedOpenApiSlice(testEntries)) {
            gaps.add("${FlowCortexJacoco.BOOT_APP_PATH}:test: shards excluded OpenApiSnapshotTest and dedicated OpenApiSnapshotTest slice is missing")
        }
    }

    private fun collectValidShardIndices(
        shardEntries: List<VerifiedExecEntry>,
        expectedTotal: Int,
        invalids: MutableList<String>,
    ): Set<Int> {
        val seenIndices = mutableSetOf<Int>()
        for (shard in shardEntries) {
            val idx = shard.shardIndex
            if (idx == null || idx !in 0 until expectedTotal) {
                invalids.add("${FlowCortexJacoco.BOOT_APP_PATH}:test: shard index $idx out of range 0..${expectedTotal - 1}")
            } else if (!seenIndices.add(idx)) {
                invalids.add("${FlowCortexJacoco.BOOT_APP_PATH}:test: duplicate shard index $idx/$expectedTotal")
            }
        }
        return seenIndices
    }

    private fun hasDedicatedOpenApiSlice(testEntries: List<VerifiedExecEntry>): Boolean =
        testEntries.any {
            it.sliceKind == FlowCortexJacoco.SLICE_OPENAPI_ONLY &&
                it.filterPatterns == FlowCortexJacoco.OPENAPI_SNAPSHOT_TEST_CLASS
        }

    private fun verifyPair(
        ctx: ProjectCheckContext,
        execFile: File,
        manifestFile: File,
        execLabel: String,
    ): VerifiedExecEntry? {
        val label = "${ctx.projectPath} ($execLabel)"
        if (!checkExecAndManifestFiles(label, execFile, manifestFile, ctx)) {
            return null
        }

        val props = loadManifestProperties(label, manifestFile, ctx.invalids) ?: return null
        val startInvalids = ctx.invalids.size

        validateManifestIdentity(label, props, ctx, execFile)
        val sliceMeta = parseSliceMetadata(label, props, ctx.invalids) ?: return null
        val counts = parseAndValidateTestCounts(label, props, ctx.invalids)

        if (ctx.invalids.size > startInvalids) {
            return null
        }

        return VerifiedExecEntry(
            execFile = execFile,
            manifestFile = manifestFile,
            projectPath = props.getProperty("projectPath", ""),
            taskName = props.getProperty("taskName", ""),
            sliceKind = sliceMeta.first,
            filtered = sliceMeta.second,
            filterPatterns = props.getProperty("filterPatterns", ""),
            shardIndex = props.getProperty("shardIndex", "").toIntOrNull(),
            shardTotal = props.getProperty("shardTotal", "").toIntOrNull(),
            openapiExcluded = props.getProperty("openapiExcluded", "false").toBoolean(),
            testsTotal = counts.total,
            testsPassed = counts.passed,
            testsFailed = counts.failed,
            testsSkipped = counts.skipped,
        )
    }

    private fun checkExecAndManifestFiles(
        label: String,
        execFile: File,
        manifestFile: File,
        ctx: ProjectCheckContext,
    ): Boolean {
        if (!execFile.isFile || execFile.length() == 0L) {
            ctx.invalids.add("$label: missing or empty .exec file")
            return false
        }
        if (!FlowCortexJacoco.isValidJacocoExecHeader(execFile)) {
            ctx.invalids.add("$label: corrupt or invalid JaCoCo binary header")
            return false
        }
        if (!manifestFile.isFile) {
            ctx.gaps.add("$label: missing manifest file (${manifestFile.name}); unverified .exec skipped")
            return false
        }
        return true
    }

    private fun loadManifestProperties(
        label: String,
        manifestFile: File,
        invalids: MutableList<String>,
    ): Properties? = try {
        FlowCortexJacoco.loadProperties(manifestFile)
    } catch (ex: Exception) {
        invalids.add("$label: unreadable manifest (${ex.message})")
        null
    }

    private fun validateManifestIdentity(
        label: String,
        props: Properties,
        ctx: ProjectCheckContext,
        execFile: File,
    ) {
        val invalids = ctx.invalids
        val schema = props.getProperty("schemaVersion", "")
        if (schema != FlowCortexJacoco.MANIFEST_SCHEMA_VERSION) {
            invalids.add("$label: unsupported manifest schemaVersion '$schema'")
        }
        val manifestProject = props.getProperty("projectPath", "")
        if (manifestProject != ctx.projectPath) {
            invalids.add("$label: manifest projectPath '$manifestProject' != '${ctx.projectPath}'")
        }
        val manifestSha = props.getProperty("gitHeadSha", "")
        if (ctx.expectedSha != "unknown" && manifestSha != ctx.expectedSha) {
            invalids.add("$label: gitHeadSha mismatch (manifest='$manifestSha', current='${ctx.expectedSha}')")
        }
        val manifestClassHash = props.getProperty("classIdentitySha256", "")
        if (manifestClassHash != ctx.expectedClassHash) {
            invalids.add("$label: class identity mismatch (manifest='$manifestClassHash', current='${ctx.expectedClassHash}')")
        }
        validateExecDigestAndSuite(label, props, execFile, invalids)
    }

    private fun validateExecDigestAndSuite(
        label: String,
        props: Properties,
        execFile: File,
        invalids: MutableList<String>,
    ) {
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
    }

    private fun parseSliceMetadata(
        label: String,
        props: Properties,
        invalids: MutableList<String>,
    ): Pair<String, Boolean>? {
        val kind = props.getProperty("sliceKind")
        val filtered = props.getProperty("filtered")?.toBooleanStrictOrNull()
        if (kind == null || filtered == null || kind !in VALID_SLICE_KINDS) {
            invalids.add("$label: missing or invalid test selection metadata")
            return null
        }
        return kind to filtered
    }

    private fun parseAndValidateTestCounts(
        label: String,
        props: Properties,
        invalids: MutableList<String>,
    ): TestCounts {
        val failed = props.getProperty("testsFailed")?.toLongOrNull() ?: -1L
        val total = props.getProperty("testsTotal")?.toLongOrNull() ?: -1L
        val passed = props.getProperty("testsPassed")?.toLongOrNull() ?: -1L
        val skipped = props.getProperty("testsSkipped")?.toLongOrNull() ?: -1L
        if (passed <= 0 || skipped < 0 || total != passed + failed + skipped) {
            invalids.add("$label: no passing tests or inconsistent test counts")
        }
        if (failed != 0L) {
            invalids.add("$label: test suite had $failed failed test(s)")
        }
        return TestCounts(total = total, passed = passed, failed = failed, skipped = skipped)
    }
}
