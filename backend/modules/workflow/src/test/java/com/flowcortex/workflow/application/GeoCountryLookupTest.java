package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class GeoCountryLookupTest {

    private static final Path COMMITTED = Path.of("src/test/resources/geoip/test-country.mmdb");

    private final Logger logger = (Logger) LoggerFactory.getLogger(GeoCountryLookup.class);
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    @TempDir
    Path dir;

    @BeforeEach
    void capture() {
        logged.start();
        logger.addAppender(logged);
    }

    @AfterEach
    void release() throws IOException {
        logger.detachAppender(logged);
        if (opened != null) {
            opened.close();
        }
    }

    private GeoCountryLookup opened;

    private GeoCountryLookup fixtureLookup() {
        opened = new GeoCountryLookup(COMMITTED.toString());
        return opened;
    }

    @Test
    void resolvesAnAddressToItsCountry() throws IOException {
        GeoCountryLookup lookup = fixtureLookup();
        assertThat(lookup.countryOf("203.0.113.9")).contains("KR");
        assertThat(lookup.countryOf("198.51.100.200")).contains("DE");
        assertThat(lookup.countryOf("192.0.2.1")).contains("VN");
    }

    @Test
    void privateLoopbackAndLinkLocalAddressesHaveNoCountry() throws IOException {
        GeoCountryLookup lookup = fixtureLookup();
        assertThat(lookup.countryOf("127.0.0.1")).isEmpty();
        assertThat(lookup.countryOf("10.0.0.1")).isEmpty();
        assertThat(lookup.countryOf("192.168.1.5")).isEmpty();
        assertThat(lookup.countryOf("169.254.1.1")).isEmpty();
        assertThat(lookup.countryOf("::1")).isEmpty();
    }

    @Test
    void anAddressAbsentFromTheFileHasNoCountry() throws IOException {
        assertThat(fixtureLookup().countryOf("8.8.8.8")).isEmpty();
    }

    @Test
    void anIpv6AddressAgainstAnIpv4OnlyFileHasNoCountry() throws IOException {
        assertThat(fixtureLookup().countryOf("2001:db8::1")).isEmpty();
    }

    @Test
    void aBlankOrMissingPathWarnsExactlyOnceAcrossCalls() {
        for (String path : new String[] {"", dir.resolve("absent.mmdb").toString()}) {
            logged.list.clear();
            GeoCountryLookup lookup = new GeoCountryLookup(path);
            Optional<String> first = lookup.countryOf("203.0.113.9");
            Optional<String> second = lookup.countryOf("198.51.100.1");
            assertThat(first).isEmpty();
            assertThat(second).isEmpty();
            assertThat(logged.list.stream().filter(event -> event.getLevel() == Level.WARN)).hasSize(1);
        }
    }

    /** Regenerate with {@code FLOWCORTEX_WRITE_MMDB_FIXTURE=1 ./gradlew :modules:workflow:cleanTest :modules:workflow:test}. */
    @BeforeAll
    static void regenerateOnRequest() throws IOException {
        if (System.getenv("FLOWCORTEX_WRITE_MMDB_FIXTURE") != null) {
            Files.write(COMMITTED, MmdbFixture.bytes());
        }
    }

    @Test
    void theCommittedFixtureIsWhatTheWriterProduces() throws IOException {
        assertThat(Files.readAllBytes(COMMITTED)).isEqualTo(MmdbFixture.bytes());
    }
}
