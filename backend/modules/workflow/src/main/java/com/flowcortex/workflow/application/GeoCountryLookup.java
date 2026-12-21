package com.flowcortex.workflow.application;

import com.maxmind.geoip2.DatabaseReader;
import com.maxmind.db.Reader.FileMode;
import jakarta.annotation.PreDestroy;
import java.io.File;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Maps a client address to an ISO 3166-1 country with a local MaxMind-format file (DB-IP Country Lite or GeoLite2
 * Country). Empty whenever the country cannot be told; the reason is logged and a missing file warns once.
 */
@Component
class GeoCountryLookup implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GeoCountryLookup.class);
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    private final String dbPath;
    private DatabaseReader reader;
    private boolean opened;

    @Autowired
    GeoCountryLookup(ClipGuardProperties properties) {
        this(properties.geoipDbPath());
    }

    GeoCountryLookup(String dbPath) {
        this.dbPath = dbPath;
    }

    Optional<String> countryOf(String ip) {
        InetAddress address = literal(ip);
        if (address == null) {
            LOG.debug("Clip region check skipped: {} is not an IP address", ip);
            return Optional.empty();
        }
        if (isLocal(address)) {
            LOG.debug("Clip region check skipped: {} is a private or loopback address", ip);
            return Optional.empty();
        }
        DatabaseReader database = reader();
        if (database == null) {
            return Optional.empty();
        }
        try {
            Optional<String> country = database.tryCountry(address).map(found -> found.country().isoCode());
            if (country.isEmpty()) {
                LOG.debug("Clip region check skipped: {} is not in the country database", ip);
            }
            return country;
        } catch (IOException | RuntimeException | com.maxmind.geoip2.exception.GeoIp2Exception e) {
            LOG.debug("Clip region check skipped: lookup of {} failed: {}", ip, e.toString());
            return Optional.empty();
        }
    }

    private synchronized DatabaseReader reader() {
        if (!opened) {
            opened = true;
            if (dbPath == null || dbPath.isBlank()) {
                LOG.warn("No IP-to-country database configured (flowcortex.clip-guard.geoip-db-path); "
                        + "the clip region block allows every request");
            } else {
                try {
                    reader = new DatabaseReader.Builder(new File(dbPath)).fileMode(FileMode.MEMORY_MAPPED).build();
                } catch (IOException | RuntimeException e) {
                    LOG.warn("IP-to-country database {} cannot be read; the clip region block allows every request: {}",
                            dbPath, e.toString());
                }
            }
        }
        return reader;
    }

    private static InetAddress literal(String ip) {
        if (ip == null || !(ip.indexOf(':') >= 0 || IPV4.matcher(ip).matches())) {
            return null;
        }
        try {
            return InetAddress.getByName(ip);
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean isLocal(InetAddress address) {
        return address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address instanceof Inet6Address && (address.getAddress()[0] & 0xFE) == 0xFC;
    }

    @PreDestroy
    @Override
    public synchronized void close() throws IOException {
        if (reader != null) {
            reader.close();
        }
    }
}
