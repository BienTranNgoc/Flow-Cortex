package flowcortex.jacoco

import java.io.File
import java.nio.charset.StandardCharsets
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.Test
import org.gradle.testing.jacoco.tasks.JacocoReport

private class AggregationState(var latestVerification: VerificationResult? = null)

private class SnapshotRegistry(
    val standaloneXmlByProject: MutableMap<String, Provider<RegularFile>> = linkedMapOf(),
    val gateXmlByProject: MutableMap<String, Provider<RegularFile>> = linkedMapOf(),
    val snapshotTasks: MutableList<TaskProvider<JacocoReport>> = mutableListOf(),
)

private class AggregationContext(
    val root: Project,
    val javaProjects: List<Project>,
    val mergedMode: Boolean,
    val requireFull: Boolean,
    val reportDir: Provider<Directory>,
    val state: AggregationState,
)

fun Project.configureJacocoAggregation() {
    val root = this
    val mergedMode = FlowCortexJacoco.useMergedAppJacoco(root)
    val requireFull = FlowCortexJacoco.requireFullCoverage(root)
    val reportDir = root.layout.buildDirectory.dir("reports/jacoco/aggregated")

    val verifyManifests = root.tasks.register("jacocoVerifyManifests") {
        description = "Verifies JaCoCo execution manifests (SHA, class identity, suites, shards, filters) without running tests."
        group = "verification"
        outputs.upToDateWhen { false }
    }

    val aggregatedReport = root.tasks.register("jacocoAggregatedReport", JacocoReport::class.java) {
        description = "Generates aggregated backend JaCoCo HTML/XML report and per-project summary without running tests."
        group = "verification"
        dependsOn(verifyManifests)
        outputs.upToDateWhen { false }
        reports {
            xml.required.set(true)
            xml.outputLocation.set(reportDir.map { it.file("jacocoAggregatedReport.xml") })
            html.required.set(true)
            html.outputLocation.set(reportDir.map { it.dir("html") })
        }
    }

    val aggregatedTestReport = root.tasks.register("jacocoAggregatedTestReport") {
        description = "Runs all backend test suites and generates the aggregated JaCoCo report and summary."
        group = "verification"
        dependsOn(aggregatedReport)
    }

    root.gradle.projectsEvaluated {
        val javaProjects = FlowCortexJacoco.productionJavaSubprojects(root)
        if (javaProjects.isEmpty()) {
            throw GradleException("No Java subprojects with production sources found for JaCoCo aggregation.")
        }

        val ctx = AggregationContext(root, javaProjects, mergedMode, requireFull, reportDir, AggregationState())
        val testTaskCollections = javaProjects.map { it.tasks.withType(Test::class.java) }
        val manifestTaskCollections = javaProjects.map { it.tasks.withType(WriteJacocoManifestTask::class.java) }
        val mustRunAfterTasks = testTaskCollections + manifestTaskCollections

        configureVerifyManifestsTask(ctx, verifyManifests, mustRunAfterTasks)

        val snapshots = SnapshotRegistry()
        for (sub in javaProjects) {
            registerProjectSnapshots(sub, verifyManifests, ctx, snapshots)
        }

        configureAggregatedReportTask(ctx, aggregatedReport, snapshots, mustRunAfterTasks)

        aggregatedTestReport.configure {
            dependsOn(testTaskCollections)
            dependsOn(manifestTaskCollections)
        }
    }
}

private fun configureVerifyManifestsTask(
    ctx: AggregationContext,
    verifyManifests: TaskProvider<*>,
    mustRunAfterTasks: List<Any>,
) {
    verifyManifests.configure {
        dependsOn(ctx.javaProjects.map { it.tasks.named("classes") })
        mustRunAfter(mustRunAfterTasks)
        doLast {
            ctx.javaProjects.forEach { sub ->
                File(sub.layout.buildDirectory.asFile.get(), "reports/jacoco/aggregated-inputs").deleteRecursively()
            }
            val result = JacocoManifestVerifier.verifyAll(ctx.root, ctx.javaProjects, ctx.mergedMode)
            ctx.state.latestVerification = result
            if (result.verdict == CoverageVerdict.INVALID) {
                val markdown = writeSummaryFiles(ctx.reportDir.get().asFile, result, emptyList())
                logger.error(markdown)
                throw GradleException(
                    "JaCoCo verification INVALID (${result.invalidReasons.size} issue(s)): " +
                        result.invalidReasons.joinToString("; "),
                )
            }
        }
    }
}

private fun registerProjectSnapshots(
    sub: Project,
    verifyManifests: TaskProvider<*>,
    ctx: AggregationContext,
    snapshots: SnapshotRegistry,
) {
    val inputsDir = sub.layout.buildDirectory.dir("reports/jacoco/aggregated-inputs")
    val standaloneXml = inputsDir.map { it.file("standalone.xml") }
    snapshots.standaloneXmlByProject[sub.path] = standaloneXml
    snapshots.snapshotTasks.add(
        registerXmlSnapshotTask(
            sub = sub,
            name = "jacocoStandaloneSnapshotReport",
            taskDescription = "Generates no-test standalone XML coverage snapshot for ${sub.path}.",
            verifyManifests = verifyManifests,
            xmlFile = standaloneXml,
            execFiles = { ctx.state.latestVerification?.projectByPath(sub.path)?.standaloneExecFiles ?: emptyList() },
        ),
    )

    if (FlowCortexJacoco.gateSourceLabel(sub, ctx.mergedMode) != FlowCortexJacoco.GATE_SOURCE_COMBINED_APP) {
        snapshots.gateXmlByProject[sub.path] = standaloneXml
        return
    }

    val gateXml = inputsDir.map { it.file("gate.xml") }
    snapshots.gateXmlByProject[sub.path] = gateXml
    snapshots.snapshotTasks.add(
        registerXmlSnapshotTask(
            sub = sub,
            name = "jacocoGateSourceSnapshotReport",
            taskDescription = "Generates no-test gate-source (own + :boot:app) XML coverage snapshot for ${sub.path}.",
            verifyManifests = verifyManifests,
            xmlFile = gateXml,
            execFiles = { combinedAppExecFiles(sub, ctx.state) },
        ),
    )
}

private fun combinedAppExecFiles(sub: Project, state: AggregationState): List<File> {
    val verification = state.latestVerification ?: return emptyList()
    val pv = verification.projectByPath(sub.path) ?: return emptyList()
    val appPv = verification.projectByPath(FlowCortexJacoco.BOOT_APP_PATH) ?: return emptyList()
    val ownReady = !pv.hasOwnTests || pv.hasStandaloneExec
    return if (ownReady && appPv.hasStandaloneExec) {
        pv.standaloneExecFiles + appPv.standaloneExecFiles
    } else {
        emptyList()
    }
}

private fun configureAggregatedReportTask(
    ctx: AggregationContext,
    aggregatedReport: TaskProvider<JacocoReport>,
    snapshots: SnapshotRegistry,
    mustRunAfterTasks: List<Any>,
) {
    aggregatedReport.configure {
        dependsOn(ctx.javaProjects.map { it.tasks.named("classes") })
        dependsOn(snapshots.snapshotTasks)
        mustRunAfter(mustRunAfterTasks)

        sourceDirectories.setFrom(ctx.javaProjects.map { FlowCortexJacoco.mainSourceDirs(it) })
        classDirectories.setFrom(ctx.javaProjects.map { FlowCortexJacoco.filteredMainClassTrees(it) })
        executionData.setFrom(ctx.root.files(ctx.root.provider { ctx.state.latestVerification?.allValidExecFiles ?: emptyList() }))

        doLast {
            val verification = ctx.state.latestVerification
                ?: JacocoManifestVerifier.verifyAll(ctx.root, ctx.javaProjects, ctx.mergedMode)
            val rows = JacocoSummaryRenderer.buildRows(
                verification = verification,
                standaloneXmlByProject = snapshots.standaloneXmlByProject.mapValues { it.value.get().asFile },
                gateXmlByProject = snapshots.gateXmlByProject.mapValues { it.value.get().asFile },
            )
            val markdown = writeSummaryFiles(ctx.reportDir.get().asFile, verification, rows)
            logger.lifecycle(markdown)

            if (ctx.requireFull && verification.verdict != CoverageVerdict.FULL) {
                throw GradleException(
                    "JaCoCo coverage status is ${verification.verdict}; FULL coverage data is required. " +
                        "Gaps: ${verification.gaps.joinToString("; ")}",
                )
            }
        }
    }
}

private fun registerXmlSnapshotTask(
    sub: Project,
    name: String,
    taskDescription: String,
    verifyManifests: TaskProvider<*>,
    xmlFile: Provider<RegularFile>,
    execFiles: () -> List<File>,
): TaskProvider<JacocoReport> =
    sub.tasks.register(name, JacocoReport::class.java) {
        description = taskDescription
        group = "verification"
        dependsOn(verifyManifests, sub.tasks.named("classes"))
        onlyIf { execFiles().isNotEmpty() }
        outputs.upToDateWhen { false }
        sourceDirectories.setFrom(FlowCortexJacoco.mainSourceDirs(sub))
        classDirectories.setFrom(FlowCortexJacoco.filteredMainClassTrees(sub))
        executionData.setFrom(sub.files(sub.provider(execFiles)))
        reports {
            xml.required.set(true)
            xml.outputLocation.set(xmlFile)
            html.required.set(false)
        }
    }

private fun writeSummaryFiles(
    outDir: File,
    verification: VerificationResult,
    rows: List<ProjectCoverageRow>,
): String {
    val markdown = JacocoSummaryRenderer.renderMarkdown(verification, rows)
    outDir.mkdirs()
    File(outDir, "summary.md").writeText(markdown, StandardCharsets.UTF_8)
    return markdown
}
