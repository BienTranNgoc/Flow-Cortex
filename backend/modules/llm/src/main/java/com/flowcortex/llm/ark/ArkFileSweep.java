package com.flowcortex.llm.ark;

import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.llm.ark.ArkFileLedger.Entry;
import com.flowcortex.llm.ark.ArkFiles.Delete;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Deletes the Ark files recorded in the ledger: the oldest rows first, a row leaving the ledger once its
 * delete succeeded or its expiry has passed (Ark drops the file by itself then). The pass ends at the first
 * delete that times out, cannot reach Ark or is refused with a server error, so an unreachable Ark costs one
 * delete timeout and not one per row; the rows left wait for the next pass, and only the ones already
 * expired are dropped without a request. Without a key nothing is sent.
 */
public class ArkFileSweep implements ClusterJob {

    private static final Logger LOG = LoggerFactory.getLogger(ArkFileSweep.class);

    private static final int BATCH = 500;

    private static final Duration DELETE_TIMEOUT = Duration.ofSeconds(30);

    private final ArkFileLedger ledger;

    private final ArkFiles files;

    private final ArkProperties properties;

    private final Clock clock;

    public ArkFileSweep(ArkFileLedger ledger, ArkFiles files, ArkProperties properties, Clock clock) {
        this.ledger = ledger;
        this.files = files;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "llm.ark-file-sweep";
    }

    @Override
    public Duration interval() {
        return Duration.ofMinutes(30);
    }

    @Override
    public void run() {
        if (!properties.hasApiKey()) {
            return;
        }
        Instant now = clock.instant();
        List<Entry> rows = ledger.oldest(BATCH);
        boolean ended = false;
        int deleted = 0;
        int expired = 0;
        int kept = 0;
        for (Entry row : rows) {
            boolean past = !row.expireAt().isAfter(now);
            Delete result = ended ? null : files.delete(row.fileId(), DELETE_TIMEOUT);
            if (result == Delete.DELETED) {
                ledger.remove(row.fileId());
                deleted++;
            } else if (past) {
                ledger.remove(row.fileId());
                expired++;
            } else {
                kept++;
            }
            ended = ended || result == Delete.UNAVAILABLE;
        }
        if (expired > 0) {
            LOG.warn("llm.ark_file_sweep.expired dropped={} reason=expiry_passed_without_delete", expired);
        }
        if (!rows.isEmpty()) {
            LOG.info("llm.ark_file_sweep rows={} deleted={} expired={} kept={} ended_early={}", rows.size(), deleted,
                    expired, kept, ended);
        }
    }
}
