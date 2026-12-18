package com.flowcortex.mail.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.flowcortex.mail.links.LinkList;
import com.flowcortex.mail.links.LinkSource;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class LinkActionLogTest {

    private final LinkActionLog log = new LinkActionLog();
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(LinkActionLog.class);

    @BeforeEach
    void setUp() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void recordsPresentFieldsInLowercaseWireFormat() {
        UUID memberId = UUID.randomUUID();

        log.record(LinkActionLog.Outcome.APPLIED, LinkList.CARE, LinkSource.FOOTER_LINK, "reset-password", memberId);

        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.getFirst().getFormattedMessage())
                .isEqualTo("mail.link_action outcome=applied list=care source=footer_link src=reset-password memberId="
                        + memberId);
    }

    @Test
    void recordsNullFieldsAsDashes() {
        log.record(LinkActionLog.Outcome.INVALID, null, null, null, null);

        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.getFirst().getFormattedMessage())
                .isEqualTo("mail.link_action outcome=invalid list=- source=- src=- memberId=-");
    }
}
