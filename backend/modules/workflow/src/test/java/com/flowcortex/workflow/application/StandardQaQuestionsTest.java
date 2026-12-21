package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.application.QaQuestions.QaQuestion;
import com.flowcortex.workflow.application.QaQuestions.Type;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;

class StandardQaQuestionsTest {

    @Test
    void buildsLocalizedQuestionsAndAggregatesOptionsAcrossLanguages() {
        MessageSource messages = mock(MessageSource.class);
        when(messages.getMessage(anyString(), any(), any(Locale.class)))
                .thenAnswer(inv -> inv.getArgument(0) + ":" + inv.<Locale>getArgument(2).getLanguage());

        List<QaQuestion> en = StandardQaQuestions.in(messages, Locale.ENGLISH);
        assertThat(en).hasSize(3);
        assertThat(en.get(0).id()).isEqualTo("q1");
        assertThat(en.get(0).type()).isEqualTo(Type.SINGLE);
        assertThat(en.get(0).options()).hasSize(4);
        assertThat(en.get(1).id()).isEqualTo("q2");
        assertThat(en.get(1).options()).hasSize(3);
        assertThat(en.get(2).id()).isEqualTo("q3");
        assertThat(en.get(2).type()).isEqualTo(Type.TEXT);
        assertThat(en.get(2).options()).isEmpty();

        Map<String, Set<String>> allOptions = StandardQaQuestions.optionsInEveryLanguage(messages);
        assertThat(allOptions.get("q1")).hasSize(8)
                .contains("qaReview.standard.q1.o1:en", "qaReview.standard.q1.o1:vi");
        assertThat(allOptions.get("q2")).hasSize(6);
        assertThat(allOptions.get("q3")).isEmpty();
    }
}
