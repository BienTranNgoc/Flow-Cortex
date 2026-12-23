package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.connector.api.DocumentTexts;
import com.flowcortex.connector.api.DriveFileText;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.media.api.RunInput;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.application.document.TableData;
import com.flowcortex.workflow.application.document.XlsxReader;
import com.flowcortex.workflow.application.provider.DubProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * {@code document.read} — the text of the PDF, DOCX or XLSX file the run started with. An XLSX file also gives the
 * chosen sheet's {@code rows}, the first row naming the columns, in the shape table steps and exports read.
 */
@Component
class DocumentReadStepExecutor implements StepExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(DocumentReadStepExecutor.class);
    static final String TYPE = "document.read";
    static final String ENCRYPTED = "document_encrypted";
    static final String OLD_FORMAT = "document_old_format";
    static final String UNREADABLE = "document_unreadable";
    static final String NO_TEXT = "document_no_text";
    static final String SHEET_NOT_FOUND = "document_sheet_not_found";
    static final int MAX_BYTES = 20 * 1024 * 1024;
    static final int MAX_TEXT = 50_000;
    /** With the text it stays under what an export step takes as its input. */
    static final int MAX_ROWS_JSON = 1_500_000;

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    /** One download of at most 20 MB, one extraction of at most 20 s, and the margin. */
    private static final Duration MAX_RUNTIME = Duration.ofSeconds(120);
    private static final byte[] OLE2 = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0};

    private final ObjectMapper json = new ObjectMapper();
    private final MediaJobs mediaJobs;
    private final DocumentTexts documents;
    private final DubProperties dub;
    private final ObjectProvider<StepExecutor> executors;

    DocumentReadStepExecutor(MediaJobs mediaJobs, DocumentTexts documents, DubProperties dub,
            ObjectProvider<StepExecutor> executors) {
        this.mediaJobs = mediaJobs;
        this.documents = documents;
        this.dub = dub;
        this.executors = executors;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Mode mode() {
        return Mode.INLINE;
    }

    @Override
    public Pool pool() {
        return Pool.PROVIDER;
    }

    @Override
    public InputPolicy inputPolicy() {
        return InputPolicy.STORED;
    }

    @Override
    public Duration maxRuntime() {
        return MAX_RUNTIME;
    }

    @Override
    public Duration queueTimeout(Duration lease) {
        return lease.plus(dub.pool().queueWait(
                ConnectorCallStepExecutor.longestProviderRuntime(MAX_RUNTIME, executors.stream())));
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
    public String execute(StepContext context) {
        String sheet = WorkStepConfig.text(WorkStepConfig.require(TYPE, context.config()), "sheet");
        String mime = mediaJobs.runInputs(context.runId()).stream()
                .filter(input -> "document".equals(input.kind())).map(RunInput::mimeType).findFirst()
                .orElseThrow(DocumentReadStepExecutor::notADocument);
        byte[] bytes = download(source(context.storedInput()));
        if (startsWithOle2(bytes)) {
            throw holdsLockedPackage(bytes)
                    ? new StepFailedException(ENCRYPTED, "The document is protected by a password.")
                    : new StepFailedException(OLD_FORMAT, "The document is in an old Office format.");
        }
        ObjectNode output = XLSX.equals(mime) ? workbook(bytes, sheet) : document(bytes, mime);
        LOG.info("Document read as {}: {} bytes, {} characters of text", output.get("fileType").textValue(),
                bytes.length, output.get("text").textValue().length());
        return output.toString();
    }

    private static StepFailedException notADocument() {
        return new StepFailedException("input_rejected", "This step needs exactly one uploaded document");
    }

    private MediaJobInput source(String storedInput) {
        try {
            JsonNode tree = storedInput == null ? null : json.readTree(storedInput);
            if (tree != null && tree.isArray() && tree.size() == 1) {
                tree = tree.get(0);
            }
            if (tree == null || !tree.isObject()) {
                throw notADocument();
            }
            return json.treeToValue(tree, MediaJobInput.class);
        } catch (JsonProcessingException e) {
            throw new StepFailedException("contract_violation", "The step input is not an object reference", e);
        }
    }

    private byte[] download(MediaJobInput source) {
        try (InputStream in = mediaJobs.openDownloadable(source.bucket(), source.objectKey())) {
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new StepFailedException(UNREADABLE, "The document is too large.");
            }
            return bytes;
        } catch (IOException | MediaStoreUnavailableException e) {
            LOG.warn("Uploaded document not read from the store", e);
            throw new StepFailedException("store_unavailable", "Couldn't read the uploaded document", e);
        }
    }

    private static boolean startsWithOle2(byte[] bytes) {
        for (int i = 0; i < OLE2.length; i++) {
            if (bytes.length <= i || bytes[i] != OLE2[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Office wraps a locked DOCX or XLSX in an OLE2 file whose directory names a stream {@code EncryptedPackage}, in
     * UTF-16; a DOC or XLS has no such stream. A search of the bytes trusts none of the file's own sizes.
     */
    private static boolean holdsLockedPackage(byte[] bytes) {
        String name = new String("EncryptedPackage".getBytes(StandardCharsets.UTF_16LE), StandardCharsets.ISO_8859_1);
        return new String(bytes, StandardCharsets.ISO_8859_1).contains(name);
    }

    private ObjectNode document(byte[] bytes, String mime) {
        DriveFileText read = documents.fromBytes(bytes, mime);
        if ("encrypted".equals(read.warning())) {
            throw new StepFailedException(ENCRYPTED, "The document is protected by a password.");
        }
        if (read.warning() != null) {
            throw unreadable(null);
        }
        if (read.text().isBlank()) {
            throw noText();
        }
        return output(read.detectedType(), read.text(), read.truncated());
    }

    private ObjectNode workbook(byte[] bytes, String sheetName) {
        XlsxReader.Result read;
        try {
            read = XlsxReader.read(bytes);
        } catch (IOException e) {
            LOG.info("An XLSX could not be read: {}", e.getMessage());
            throw unreadable(e);
        }
        List<XlsxReader.Sheet> chosen = read.sheets().stream()
                .filter(sheet -> sheetName == null || sheet.name().equalsIgnoreCase(sheetName.strip())).toList();
        if (chosen.isEmpty()) {
            throw new StepFailedException(SHEET_NOT_FOUND, "The workbook has no sheet with the configured name.");
        }
        List<XlsxReader.Sheet> filled = chosen.stream().filter(sheet -> !sheet.rows().isEmpty()).toList();
        if (filled.isEmpty()) {
            throw noText();
        }
        String text = filled.stream().map(DocumentReadStepExecutor::sheetText).collect(Collectors.joining("\n\n"));
        boolean cut = text.length() > MAX_TEXT;
        if (cut) {
            int end = Character.isHighSurrogate(text.charAt(MAX_TEXT - 1)) ? MAX_TEXT - 1 : MAX_TEXT;
            text = text.substring(0, end);
        }
        List<List<String>> cells = filled.getFirst().rows();
        ArrayNode rows = TableData.fromCells(cells).toJson(MAX_ROWS_JSON);
        boolean cutRows = rows.size() < cells.size() - 1
                || cells.getFirst().stream().anyMatch(name -> name.strip().length() > TableData.MAX_COLUMN_NAME);
        ObjectNode output = output("xlsx", text, cut || cutRows || read.truncated());
        output.put("sheet", filled.getFirst().name());
        output.set("rows", rows);
        return output;
    }

    /** The sheet's name, then one line per row with tabs between the cells. */
    private static String sheetText(XlsxReader.Sheet sheet) {
        return "# " + sheet.name() + "\n" + sheet.rows().stream()
                .map(row -> row.stream().map(cell -> cell.replaceAll("[\\t\\r\\n]+", " "))
                        .collect(Collectors.joining("\t")))
                .collect(Collectors.joining("\n"));
    }

    private ObjectNode output(String fileType, String text, boolean truncated) {
        return json.createObjectNode().put("fileType", fileType).put("text", text).put("truncated", truncated);
    }

    private static StepFailedException unreadable(Exception cause) {
        return new StepFailedException(UNREADABLE, "The document is damaged or too complex to read.", cause);
    }

    private static StepFailedException noText() {
        return new StepFailedException(NO_TEXT, "The document has no text to read. It may be a scan.");
    }
}
