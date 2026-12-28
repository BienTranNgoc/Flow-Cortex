package flowcortex.jacoco

import java.io.File
import java.io.StringReader
import java.math.BigDecimal
import java.math.RoundingMode
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource

data class CounterMetrics(
    val covered: Long,
    val missed: Long,
) {
    val total: Long get() = covered + missed

    fun unroundedMeetsGate(minimumRatio: BigDecimal): Boolean {
        if (total <= 0L) return true
        return BigDecimal.valueOf(covered) >= minimumRatio.multiply(BigDecimal.valueOf(total))
    }

    fun formatPercentTruncated(): String {
        if (total <= 0L) return "N/A (0/0)"
        val pct = BigDecimal.valueOf(covered)
            .multiply(BigDecimal.valueOf(100))
            .divide(BigDecimal.valueOf(total), 2, RoundingMode.DOWN)
        return "${pct.toPlainString()}% ($covered/$total)"
    }
}

data class ReportCounters(
    val line: CounterMetrics,
    val branch: CounterMetrics,
)

data class ProjectCoverageRow(
    val projectPath: String,
    val gateSource: String,
    val gateMinimum: BigDecimal,
    val standalone: ReportCounters?,
    val actualGate: ReportCounters?,
    val status: String,
)

object JacocoSummaryRenderer {

    fun parseJacocoXmlCounters(xmlFile: File): ReportCounters? {
        if (!xmlFile.isFile || xmlFile.length() == 0L) return null
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver(EntityResolver { _, _ -> InputSource(StringReader("")) })
        val doc = builder.parse(xmlFile)
        val root = doc.documentElement
        var line = CounterMetrics(0, 0)
        var branch = CounterMetrics(0, 0)
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            if (node.tagName != "counter") continue
            val type = node.getAttribute("type")
            val covered = node.getAttribute("covered").toLongOrNull() ?: 0L
            val missed = node.getAttribute("missed").toLongOrNull() ?: 0L
            when (type) {
                "LINE" -> line = CounterMetrics(covered, missed)
                "BRANCH" -> branch = CounterMetrics(covered, missed)
            }
        }
        return ReportCounters(line = line, branch = branch)
    }

    fun buildRows(
        verification: VerificationResult,
        standaloneXmlByProject: Map<String, File>,
        gateXmlByProject: Map<String, File>,
    ): List<ProjectCoverageRow> =
        verification.projects.map { pv ->
            val standalone = if (pv.hasStandaloneExec) {
                standaloneXmlByProject[pv.projectPath]?.let { parseJacocoXmlCounters(it) }
            } else {
                null
            }
            val gateFile = gateXmlByProject[pv.projectPath]
            val actualGate = when {
                gateFile == null || !hasGateEvidence(pv, verification) -> null
                gateFile == standaloneXmlByProject[pv.projectPath] -> standalone
                else -> parseJacocoXmlCounters(gateFile)
            }

            val appIncomplete = pv.gateSource == FlowCortexJacoco.GATE_SOURCE_COMBINED_APP &&
                verification.projectByPath(":boot:app")?.let { it.gaps.isNotEmpty() || it.hasFilteredEntry } == true

            val status = when {
                pv.invalidReasons.isNotEmpty() -> "INVALID"
                actualGate == null -> "MISSING"
                pv.gaps.isNotEmpty() || pv.hasFilteredEntry || appIncomplete -> "PARTIAL"
                actualGate.line.unroundedMeetsGate(pv.gateMinimum) -> "PASS"
                else -> "FAIL"
            }

            ProjectCoverageRow(
                projectPath = pv.projectPath,
                gateSource = pv.gateSource,
                gateMinimum = pv.gateMinimum,
                standalone = standalone,
                actualGate = actualGate,
                status = status,
            )
        }

    fun renderMarkdown(verification: VerificationResult, rows: List<ProjectCoverageRow>): String {
        val sb = StringBuilder()
        sb.appendLine("## Backend JaCoCo Coverage Summary")
        sb.appendLine()
        sb.appendLine("- **Verdict:** `${verification.verdict}`")
        sb.appendLine("- **Git HEAD SHA:** `${verification.gitHeadSha}` (${verification.gitShaSource})")
        sb.appendLine("- **Mode:** ${if (verification.mergedMode) "CI merged (`-PjacocoMerged=true`)" else "Local"}")
        sb.appendLine("- **Discovered Java projects with production code:** ${verification.projects.size}")
        sb.appendLine("- **Verified `.exec` files:** ${verification.allValidExecFiles.size}")
        sb.appendLine()

        if (verification.invalidReasons.isNotEmpty()) {
            sb.appendLine("### Invalidity Reasons (INVALID)")
            sb.appendLine()
            for (reason in verification.invalidReasons) {
                sb.appendLine("- $reason")
            }
            sb.appendLine()
        }

        if (verification.gaps.isNotEmpty()) {
            sb.appendLine("### Coverage Gaps (PARTIAL)")
            sb.appendLine()
            for (gap in verification.gaps) {
                sb.appendLine("- $gap")
            }
            sb.appendLine()
        }

        if (rows.isNotEmpty()) {
            sb.appendLine("| Project | Gate Source | Gate | Standalone LINE | Standalone BRANCH | Actual Gate LINE | Status |")
            sb.appendLine("| --- | --- | ---: | ---: | ---: | ---: | --- |")
            for (row in rows) {
                val gatePct = row.gateMinimum.multiply(BigDecimal.valueOf(100))
                    .setScale(2, RoundingMode.DOWN)
                    .toPlainString() + "%"
                sb.appendLine(
                    "| `${row.projectPath}` | ${row.gateSource} | $gatePct | " +
                        "${formatCounter(row.standalone?.line)} | ${formatCounter(row.standalone?.branch)} | " +
                        "${formatCounter(row.actualGate?.line)} | `${row.status}` |",
                )
            }

            val standaloneLineTotal = sumCounters(rows.mapNotNull { it.standalone?.line })
            val standaloneBranchTotal = sumCounters(rows.mapNotNull { it.standalone?.branch })
            val gateLineTotal = sumCounters(rows.mapNotNull { it.actualGate?.line })

            sb.appendLine(
                "| **Backend Sum (informational)** | summed counters | — | " +
                    "${formatCounter(standaloneLineTotal)} | ${formatCounter(standaloneBranchTotal)} | " +
                    "${formatCounter(gateLineTotal)} | `${verification.verdict}` |",
            )
            sb.appendLine()
            sb.appendLine(
                "> Percentages are truncated (unrounded floor). Gate pass/fail compares unrounded `covered / total >= gate`. " +
                    "Backend sum is informational only and does not prove each project met its gate. `MISSING` denotes missing evidence, separate from `0.00%`.",
            )
        }
        return sb.toString()
    }

    private fun hasGateEvidence(pv: ProjectVerification, verification: VerificationResult): Boolean {
        if (pv.gateSource == FlowCortexJacoco.GATE_SOURCE_COMBINED_APP) {
            val appVerification = verification.projects.firstOrNull { it.projectPath == ":boot:app" }
            val ownSatisfied = !pv.hasOwnTests || pv.hasStandaloneExec
            return ownSatisfied && (appVerification?.hasStandaloneExec == true)
        }
        return pv.hasStandaloneExec
    }

    private fun formatCounter(counter: CounterMetrics?): String =
        counter?.formatPercentTruncated() ?: "MISSING"

    private fun sumCounters(counters: List<CounterMetrics>): CounterMetrics? {
        if (counters.isEmpty()) return null
        return CounterMetrics(
            covered = counters.sumOf { it.covered },
            missed = counters.sumOf { it.missed },
        )
    }
}
