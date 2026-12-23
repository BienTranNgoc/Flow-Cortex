package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.application.document.DocxFile;
import com.flowcortex.workflow.application.document.ExportContent;
import com.flowcortex.workflow.application.document.PdfFile;
import com.flowcortex.workflow.application.document.TableData;
import com.flowcortex.workflow.application.document.TableFiles;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.text.Normalizer;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

/**
 * An export step: writes its input as one file the run's owner can download. CSV and XLSX need a table; DOCX and PDF
 * take a table or a text. The step's output describes the file; the file itself is its stored output.
 */
class ExportStepExecutor implements StepExecutor {

    /** The formats, each with its step type and file. */
    enum Format {
        XLSX("xlsx.export", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        DOCX("docx.export", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        PDF("pdf.export", "pdf", "application/pdf"),
        CSV("csv.export", "csv", "text/csv; charset=utf-8");

        private final String type;
        private final String extension;
        private final String mime;

        Format(String type, String extension, String mime) {
            this.type = type;
            this.extension = extension;
            this.mime = mime;
        }

        String type() {
            return type;
        }
    }

    static final String NEEDS_TABLE = "export_needs_table";
    static final String EMPTY = "export_empty";
    static final String TOO_LARGE = "export_too_large";
    static final int MAX_FILE_NAME = 100;
    static final int MAX_TITLE = 200;
    static final int MAX_SHEET_NAME = 31;
    /** Two million characters fill far more than the pages a document may have. */
    static final int MAX_INPUT = 2_000_000;

    private static final Logger LOG = LoggerFactory.getLogger(ExportStepExecutor.class);
    private static final Duration MAX_RUNTIME = Duration.ofSeconds(90);

    private final ObjectMapper json = new ObjectMapper();
    private final Format format;
    private final MediaJobs mediaJobs;

    ExportStepExecutor(Format format, MediaJobs mediaJobs) {
        this.format = format;
        this.mediaJobs = mediaJobs;
    }

    @Override
    public String type() {
        return format.type;
    }

    @Override
    public Mode mode() {
        return Mode.INLINE;
    }

    @Override
    public Duration maxRuntime() {
        return MAX_RUNTIME;
    }

    @Override
    public boolean available() {
        return mediaJobs.isEnabled();
    }

    @Override
    public LocalizedStatusException unavailableRefusal() {
        return new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
    }

    @Override
    public boolean registersStoredOutputs() {
        return true;
    }

    @Override
    public String execute(StepContext context) {
        JsonNode config = WorkStepConfig.require(format.type, context.config());
        String input = context.input();
        if (input == null || input.isBlank() || "null".equals(input.strip())) {
            throw new StepFailedException(EMPTY, "The step has no input to export.");
        }
        if (input.length() > MAX_INPUT) {
            throw new StepFailedException(TOO_LARGE, "The input is too large to export.");
        }
        byte[] bytes;
        try {
            bytes = render(input, config);
        } catch (ExportContent.TooLargeException e) {
            throw new StepFailedException(TOO_LARGE, e.getMessage(), e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String name = fileName(WorkStepConfig.text(config, "fileName")) + "." + format.extension;
        MediaOutput stored;
        try {
            stored = context.storeAttemptOutput(mediaJobs, name, format.mime, bytes);
        } catch (MediaStoreUnavailableException e) {
            LOG.warn("Export of step {} not stored", context.stepOrder(), e);
            throw new StepFailedException("store_unavailable", "Couldn't save the step's files", e);
        }
        return json.createObjectNode().put("file", stored.name()).put("mime", stored.mime())
                .put("bytes", stored.bytes()).toString();
    }

    private byte[] render(String input, JsonNode config) throws IOException {
        Optional<TableData> table = TableData.parse(input);
        String title = WorkStepConfig.text(config, "title");
        return switch (format) {
            case CSV -> TableFiles.csv(table.orElseThrow(ExportStepExecutor::needsTable));
            case XLSX -> TableFiles.xlsx(table.orElseThrow(ExportStepExecutor::needsTable),
                    WorkStepConfig.text(config, "sheetName"));
            case DOCX -> DocxFile.write(content(table, title, input));
            case PDF -> PdfFile.write(content(table, title, input));
        };
    }

    private static ExportContent content(Optional<TableData> table, String title, String input) {
        return table.map(data -> ExportContent.ofTable(title, data))
                .orElseGet(() -> ExportContent.ofText(title, StepText.of(input)));
    }

    private static StepFailedException needsTable() {
        return new StepFailedException(NEEDS_TABLE,
                "This export needs a table: a list of rows with the same named values.");
    }

    /** The name in plain ASCII, as the store accepts it: {@code Báo cáo tháng 5} becomes {@code Bao-cao-thang-5}. */
    static String fileName(String wanted) {
        String ascii = wanted == null ? "" : Normalizer.normalize(wanted, Normalizer.Form.NFD)
                .replace('đ', 'd').replace('Đ', 'D')
                .replaceAll("\\p{M}+", "")
                .replaceAll("[^A-Za-z0-9_-]+", "-")
                .replaceAll("^[_-]+|[_-]+$", "");
        return ascii.isEmpty() ? "export" : ascii;
    }
}
