package com.flowcortex.mail.links;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.mail.api.MailCategory;
import org.junit.jupiter.api.Test;

class LinkListTest {

    @Test
    void mapsCategoriesAndExposesWireNamesAndColumns() {
        assertThat(LinkList.of(MailCategory.CARE)).contains(LinkList.CARE);
        assertThat(LinkList.of(MailCategory.PROMOTIONAL)).contains(LinkList.MARKETING);
        assertThat(LinkList.of(MailCategory.TRANSACTIONAL)).isEmpty();

        assertThat(LinkList.CARE.wire()).isEqualTo("care");
        assertThat(LinkList.CARE.column()).isEqualTo("care_unsubscribed_at");
        assertThat(LinkList.MARKETING.wire()).isEqualTo("marketing");
        assertThat(LinkList.MARKETING.column()).isEqualTo("marketing_unsubscribed_at");
    }

    @Test
    void linkSourceWireValues() {
        assertThat(LinkSource.FOOTER_LINK.wire()).isEqualTo("footer_link");
        assertThat(LinkSource.ONE_CLICK.wire()).isEqualTo("one_click");
        assertThat(LinkSource.PREFERENCES.wire()).isEqualTo("preferences");
    }
}
