package com.flowcortex.onboarding.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.ConstraintValidatorContext.ConstraintViolationBuilder;
import jakarta.validation.ConstraintValidatorContext.ConstraintViolationBuilder.NodeBuilderCustomizableContext;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SampleFieldsPresentValidatorTest {

    private SampleFieldsPresentValidator validator;
    private ConstraintValidatorContext context;
    private ConstraintViolationBuilder builder;
    private NodeBuilderCustomizableContext nodeBuilder;

    @BeforeEach
    void setUp() {
        validator = new SampleFieldsPresentValidator();
        context = mock(ConstraintValidatorContext.class);
        builder = mock(ConstraintViolationBuilder.class);
        nodeBuilder = mock(NodeBuilderCustomizableContext.class);
        when(context.getDefaultConstraintMessageTemplate()).thenReturn("{default}");
        when(context.buildConstraintViolationWithTemplate(anyString())).thenReturn(builder);
        when(builder.addPropertyNode(anyString())).thenReturn(nodeBuilder);
    }

    @Test
    void nullBodyOrNullWorkflowIdIsValid() {
        assertThat(validator.isValid(null, context)).isTrue();
        assertThat(validator.isValid(new AdminOnboardingSampleUpdate(null, null, null), context)).isTrue();
        verify(context, never()).disableDefaultConstraintViolation();
    }

    @Test
    void workflowWithNonBlankInputAndSourceLocaleIsValid() {
        AdminOnboardingSampleUpdate body = new AdminOnboardingSampleUpdate(UUID.randomUUID().toString(), "Hello", "en");

        assertThat(validator.isValid(body, context)).isTrue();
        verify(builder, never()).addPropertyNode(anyString());
    }

    @Test
    void missingOrBlankInputAndNullLocaleProduceFieldViolations() {
        String id = UUID.randomUUID().toString();

        assertThat(validator.isValid(new AdminOnboardingSampleUpdate(id, null, "en"), context)).isFalse();
        assertThat(validator.isValid(new AdminOnboardingSampleUpdate(id, "   ", null), context)).isFalse();
        assertThat(validator.isValid(new AdminOnboardingSampleUpdate(id, "Hello", null), context)).isFalse();

        verify(builder, org.mockito.Mockito.times(2)).addPropertyNode("sampleInput");
        verify(builder, org.mockito.Mockito.times(2)).addPropertyNode("sourceLocale");
    }
}
