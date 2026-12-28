package flowcortex.jacoco

import java.io.File
import java.nio.charset.StandardCharsets
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.Test
import org.gradle.testing.jacoco.tasks.JacocoReport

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

        val testTaskCollections = javaProjects.map { it.tasks.withType(Test::class.java) }
        val manifestTaskCollections = javaProjects.map { it.tasks.withType(WriteJacocoManifestTask::class.java) }

        var latestVerification: VerificationResult? = null

        verifyManifests.configure {
            dependsOn(javaProjects.map { it.tasks.named("classes") })
            mustRunAfter(testTaskCollections)
            mustRunAfter(manifestTaskCollections)
            doLast {
                for (sub in javaProjects) {
                    File(sub.layout.buildDirectory.asFile.get(), "reports/jacoco/aggregated-inputs").deleteRecursively()
                }
                val result = JacocoManifestVerifier.verifyAll(root, javaProjects, mergedMode)
                latestVerification = result
                if (result.verdict == CoverageVerdict.INVALID) {
                    val markdown = writeSummaryFiles(reportDir.get().asFile, result, emptyList())
                    logger.error(markdown)
                    throw GradleException(
                        "JaCoCo verification INVALID (${result.invalidReasons.size} issue(s)): " +
                            result.invalidReasons.joinToString("; "),
                    )
                }
            }
        }

        val standaloneXmlByProject = linkedMapOf<String, Provider<RegularFile>>()
        val gateXmlByProject = linkedMapOf<String, Provider<RegularFile>>()
        val snapshotTasks = mutableListOf<TaskProvider<JacocoReport>>()

        val verifiedExecsFor: (Project) -> List<File> = { sub ->
            latestVerification?.projectByPath(sub.path)?.standaloneExecFiles ?: emptyList()
        }
        val allVerifiedExecs: () -> List<File> = {
            latestVerification?.allValidExecFiles ?: emptyList()
        }

        for (sub in javaProjects) {
            val inputsDir = sub.layout.buildDirectory.dir("reports/jacoco/aggregated-inputs")
            val standaloneXml = inputsDir.map { it.file("standalone.xml") }
            standaloneXmlByProject[sub.path] = standaloneXml

            snapshotTasks.add(
                registerXmlSnapshotTask(
                    sub = sub,
                    name = "jacocoStandaloneSnapshotReport",
                    taskDescription = "Generates no-test standalone XML coverage snapshot for ${sub.path}.",
                    verifyManifests = verifyManifests,
                    xmlFile = standaloneXml,
                    execFiles = { verifiedExecsFor(sub) },
                ),
            )
            if (FlowCortexJacoco.gateSourceLabel(sub, mergedMode) == FlowCortexJacoco.GATE_SOURCE_COMBINED_APP) {
                val gateXml = inputsDir.map { it.file("gate.xml") }
                gateXmlByProject[sub.path] = gateXml
                snapshotTasks.add(
                    registerXmlSnapshotTask(
                        sub = sub,
                        name = "jacocoGateSourceSnapshotReport",
                        taskDescription = "Generates no-test gate-source (own + :boot:app) XML coverage snapshot for ${sub.path}.",
                        verifyManifests = verifyManifests,
                        xmlFile = gateXml,
                        execFiles = {
                            val verification = latestVerification
                            val pv = verification?.projectByPath(sub.path)
                            val appPv = verification?.projectByPath(":boot:app")
                            if (pv != null && appPv != null && (!pv.hasOwnTests || pv.hasStandaloneExec) && appPv.hasStandaloneExec) {
                                pv.standaloneExecFiles + appPv.standaloneExecFiles
                            } else {
                                emptyList()
                            }
                        },
                    ),
                )
            } else {
                gateXmlByProject[sub.path] = standaloneXml
            }
        }

        aggregatedReport.configure {
            dependsOn(javaProjects.map { it.tasks.named("classes") })
            dependsOn(snapshotTasks)
            mustRunAfter(testTaskCollections)
            mustRunAfter(manifestTaskCollections)

            sourceDirectories.setFrom(javaProjects.map { FlowCortexJacoco.mainSourceDirs(it) })
            classDirectories.setFrom(javaProjects.map { FlowCortexJacoco.filteredMainClassTrees(it) })
            executionData.setFrom(root.files(root.provider(allVerifiedExecs)))

            doLast {
                val verification = latestVerification ?: JacocoManifestVerifier.verifyAll(root, javaProjects, mergedMode)
                val rows = JacocoSummaryRenderer.buildRows(
                    verification = verification,
                    standaloneXmlByProject = standaloneXmlByProject.mapValues { it.value.get().asFile },
                    gateXmlByProject = gateXmlByProject.mapValues { it.value.get().asFile },
                )
                val markdown = writeSummaryFiles(reportDir.get().asFile, verification, rows)
                logger.lifecycle(markdown)

                if (requireFull && verification.verdict != CoverageVerdict.FULL) {
                    throw GradleException(
                        "JaCoCo coverage status is ${verification.verdict}; FULL coverage data is required. " +
                            "Gaps: ${verification.gaps.joinToString("; ")}",
                    )
                }
            }
        }

        aggregatedTestReport.configure {
            dependsOn(testTaskCollections)
            dependsOn(manifestTaskCollections)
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
