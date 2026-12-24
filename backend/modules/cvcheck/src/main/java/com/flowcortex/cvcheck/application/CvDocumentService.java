package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.application.CvDocumentContent.CvSection;
import com.flowcortex.cvcheck.application.CvDocumentContent.CvSuggestionState;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvDocumentSummary;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvDocumentView;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvSuggestion;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvVersionSummary;
import com.flowcortex.cvcheck.application.CvDocumentViews.CvVersionView;
import com.flowcortex.cvcheck.application.CvSuggestionLocator.StoredSuggestion;
import com.flowcortex.cvcheck.infrastructure.CvDocumentRepository;
import com.flowcortex.cvcheck.infrastructure.CvDocumentRepository.DocumentRow;
import com.flowcortex.cvcheck.infrastructure.CvDocumentRepository.VersionRow;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The stored, editable CV of a check run. A change locks the document row, so the revision check, the kept version
 * and the new content are one transaction.
 */
@Service
public class CvDocumentService {

    public static final int MAX_CV_CHARS = 40_000;
    static final int NEWER_VERSIONS = 19;
    static final Duration VERSION_INTERVAL = Duration.ofMinutes(5);
    private static final int MAX_TITLE_CHARS = 200;
    private static final String DEFAULT_TITLE = "CV Checker";
    private static final Set<String> KEEP_REASONS = Set.of("BEFORE_APPLY_ALL", "BEFORE_OVERWRITE");

    private final CvStudioProperties properties;
    private final RateLimiter minute;
    private final CvDocumentRepository repository;
    private final ObjectMapper json;
    private final Clock clock;

    CvDocumentService(CvStudioProperties properties, RateLimiters limiters, CvDocumentRepository repository,
            ObjectMapper json, Clock clock) {
        this.properties = properties;
        this.minute = limiters.named(CvCheckConfig.STUDIO_MEMBER_MINUTE);
        this.repository = repository;
        this.json = json;
        this.clock = clock;
    }

    /** A CV text as it is split and kept: {@code \n} line breaks, no other control characters, trimmed. */
    public static String clean(String text) {
        return CvDocumentContent.clean(text.replaceAll("\r\n?", "\n")).strip();
    }

    /** {@code created} is false when the member already had a document for the run. */
    public record Opened(CvDocumentView document, boolean created) {
    }

    /** @throws CvCheckProblem 503 {@code cv-studio-disabled} while the switch is off */
    public void requireEnabled() {
        if (!properties.enabled()) {
            throw CvCheckProblem.studioDisabled();
        }
    }

    /** @throws CvCheckProblem 429 {@code cv-check-rate-limited} */
    public void acquireMinute(UUID userId) {
        minute.tryAcquire(userId.toString()).ifPresent(wait -> {
            throw CvCheckProblem.rateLimited(wait);
        });
    }

    public Optional<CvDocumentView> findByRun(UUID ownerId, UUID runId) {
        return repository.findByRun(ownerId, runId).map(this::view);
    }

    /**
     * Creates the document of a run from the full CV text, or answers the one another request just made.
     *
     * @param report the run's report as JSON text
     * @throws CvCheckProblem 404 {@code cv-run-not-found} for no CV report, 400 {@code cv-too-long} for a text that
     *         splits past the limits of a document
     */
    @Transactional
    public Opened open(UUID ownerId, UUID runId, String title, String report, String cvText) {
        JsonNode reportNode = reportNode(report);
        List<CvSection> sections = CvSplitter.split(cvText);
        CvDocumentContent content;
        try {
            content = CvDocumentContent.checked(sections, List.of(), Set.of());
        } catch (CvCheckProblem e) {
            throw CvCheckProblem.tooLong();
        }
        List<StoredSuggestion> suggestions = CvSuggestionLocator.fromReport(reportNode, cvText, content.sections());
        UUID id = UUID.randomUUID();
        Instant now = now();
        String stored = write(content);
        boolean created = repository.insert(id, ownerId, runId, title(title), stored, write(suggestions), now);
        if (created) {
            repository.addVersion(id, 1, "OPENED", stored, now);
        }
        return new Opened(findByRun(ownerId, runId).orElseThrow(CvCheckProblem::documentNotFound), created);
    }

    public CvDocumentView read(UUID ownerId, UUID id) {
        return view(owned(repository.find(ownerId, id)));
    }

    public List<CvDocumentSummary> list(UUID ownerId, UUID runId) {
        return repository.list(ownerId, runId).stream()
                .map(row -> new CvDocumentSummary(row.id(), row.runId(), row.title(), row.revision(), row.updatedAt()))
                .toList();
    }

    public List<CvVersionSummary> versions(UUID ownerId, UUID id) {
        owned(repository.find(ownerId, id));
        return repository.versions(id).stream().map(CvDocumentService::summary).toList();
    }

    public CvVersionView version(UUID ownerId, UUID id, long versionId) {
        owned(repository.find(ownerId, id));
        VersionRow row = repository.findVersion(id, versionId).orElseThrow(CvCheckProblem::documentNotFound);
        CvDocumentContent content = content(row.content());
        return new CvVersionView(row.id(), row.revision(), row.reason(), row.createdAt(), content.sections(),
                content.states());
    }

    /**
     * Replaces sections and states when {@code revision} is current. The replaced content is kept as a version when
     * {@code keepVersion} names a reason or the newest version is {@link #VERSION_INTERVAL} old.
     */
    @Transactional
    public CvDocumentView save(UUID ownerId, UUID id, Integer revision, List<CvSection> sections,
            List<CvSuggestionState> states, String keepVersion) {
        DocumentRow row = current(ownerId, id, revision);
        if (keepVersion != null && !KEEP_REASONS.contains(keepVersion)) {
            throw CvCheckProblem.documentInvalid();
        }
        CvDocumentContent content = CvDocumentContent.checked(sections, states, suggestionIds(row));
        Instant now = now();
        VersionRow newest = repository.newestVersion(id).orElse(null);
        boolean due = newest == null || Duration.between(newest.createdAt(), now).compareTo(VERSION_INTERVAL) >= 0;
        if (keepVersion != null || due) {
            keep(id, row.revision(), keepVersion == null ? "AUTO" : keepVersion, row.content(), now);
        }
        repository.update(ownerId, id, write(content), row.revision() + 1, now);
        return read(ownerId, id);
    }

    /** Stores content a client could not save, without touching the document. */
    @Transactional
    public CvVersionSummary keepConflict(UUID ownerId, UUID id, List<CvSection> sections,
            List<CvSuggestionState> states) {
        DocumentRow row = owned(repository.lock(ownerId, id));
        CvDocumentContent content = CvDocumentContent.checked(sections, states, suggestionIds(row));
        return summary(keep(id, row.revision(), "CONFLICT", write(content), now()));
    }

    @Transactional
    public CvDocumentView restore(UUID ownerId, UUID id, long versionId, Integer revision) {
        DocumentRow row = current(ownerId, id, revision);
        VersionRow version = repository.findVersion(id, versionId).orElseThrow(CvCheckProblem::documentNotFound);
        Instant now = now();
        keep(id, row.revision(), "BEFORE_RESTORE", row.content(), now);
        repository.update(ownerId, id, version.content(), row.revision() + 1, now);
        return read(ownerId, id);
    }

    public void delete(UUID ownerId, UUID id) {
        if (!repository.delete(ownerId, id)) {
            throw CvCheckProblem.documentNotFound();
        }
    }

    public void deleteAll(UUID ownerId) {
        repository.deleteAll(ownerId);
    }

    private DocumentRow current(UUID ownerId, UUID id, Integer revision) {
        DocumentRow row = owned(repository.lock(ownerId, id));
        if (revision == null || revision != row.revision()) {
            throw CvCheckProblem.documentChanged(view(row));
        }
        return row;
    }

    /** The newest version holding {@code content}: that one when it already does, else a new one. */
    private VersionRow keep(UUID documentId, int revision, String reason, String content, Instant now) {
        VersionRow newest = repository.newestVersion(documentId).orElse(null);
        if (newest != null && newest.content().equals(content)) {
            return newest;
        }
        VersionRow added = repository.addVersion(documentId, revision, reason, content, now);
        repository.prune(documentId, NEWER_VERSIONS);
        return added;
    }

    private CvDocumentView view(DocumentRow row) {
        CvDocumentContent content = content(row.content());
        List<CvSuggestion> suggestions = suggestions(row).stream()
                .map(s -> new CvSuggestion(s.id(), s.section(), s.original(), s.improved(), s.reason(),
                        CvSuggestionLocator.locate(s.original(), content.sections()), s.openedItemId(), s.hasBlank(),
                        s.unsupportedNumbers()))
                .toList();
        return new CvDocumentView(row.id(), row.runId(), row.title(), row.revision(), row.createdAt(),
                row.updatedAt(), content.sections(), content.states(), suggestions);
    }

    private List<StoredSuggestion> suggestions(DocumentRow row) {
        return Arrays.asList(json.readValue(row.suggestions(), StoredSuggestion[].class));
    }

    private Set<String> suggestionIds(DocumentRow row) {
        return suggestions(row).stream().map(StoredSuggestion::id).collect(Collectors.toSet());
    }

    private CvDocumentContent content(String stored) {
        return json.readValue(stored, CvDocumentContent.class);
    }

    private String write(Object value) {
        return json.writeValueAsString(value);
    }

    private JsonNode reportNode(String report) {
        try {
            JsonNode node = json.readTree(report);
            if (node.isObject() && node.has("overallScore")) {
                return node;
            }
        } catch (tools.jackson.core.JacksonException e) {
            // Not a report; answered as a run without one. The parse message would quote CV text.
        }
        throw CvCheckProblem.runNotFound();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static DocumentRow owned(Optional<DocumentRow> row) {
        return row.orElseThrow(CvCheckProblem::documentNotFound);
    }

    private static CvVersionSummary summary(VersionRow row) {
        return new CvVersionSummary(row.id(), row.revision(), row.reason(), row.createdAt());
    }

    private static String title(String title) {
        String clean = title == null ? "" : CvDocumentContent.clean(title).strip();
        if (clean.isEmpty()) {
            return DEFAULT_TITLE;
        }
        return clean.length() <= MAX_TITLE_CHARS ? clean : clean.substring(0, MAX_TITLE_CHARS);
    }
}
