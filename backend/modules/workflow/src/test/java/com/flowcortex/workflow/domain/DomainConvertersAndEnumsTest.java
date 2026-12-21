package com.flowcortex.workflow.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.api.WorkflowVisibility;
import org.junit.jupiter.api.Test;

class DomainConvertersAndEnumsTest {

    @Test
    void reviewReportReasonAndConverterHandleAllValuesNullAndUnknown() {
        ReviewReportReasonConverter converter = new ReviewReportReasonConverter();
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();

        for (ReviewReportReason reason : ReviewReportReason.values()) {
            String db = converter.convertToDatabaseColumn(reason);
            assertThat(db).isEqualTo(reason.code());
            assertThat(converter.convertToEntityAttribute(db)).isEqualTo(reason);
            assertThat(ReviewReportReason.fromCode(db)).contains(reason);
        }

        assertThat(ReviewReportReason.fromCode("nope")).isEmpty();
        assertThatThrownBy(() -> converter.convertToEntityAttribute("nope"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nope");
    }

    @Test
    void enumConvertersRoundTripAllValuesAndNulls() {
        ReviewTaskStatusConverter reviewTaskStatus = new ReviewTaskStatusConverter();
        assertThat(reviewTaskStatus.convertToDatabaseColumn(null)).isNull();
        assertThat(reviewTaskStatus.convertToEntityAttribute(null)).isNull();
        for (ReviewTaskStatus value : ReviewTaskStatus.values()) {
            String db = reviewTaskStatus.convertToDatabaseColumn(value);
            assertThat(reviewTaskStatus.convertToEntityAttribute(db)).isEqualTo(value);
        }

        RunStatusConverter runStatus = new RunStatusConverter();
        assertThat(runStatus.convertToDatabaseColumn(null)).isNull();
        assertThat(runStatus.convertToEntityAttribute(null)).isNull();
        for (RunStatus value : RunStatus.values()) {
            String db = runStatus.convertToDatabaseColumn(value);
            assertThat(runStatus.convertToEntityAttribute(db)).isEqualTo(value);
        }

        RunStepStatusConverter runStepStatus = new RunStepStatusConverter();
        assertThat(runStepStatus.convertToDatabaseColumn(null)).isNull();
        assertThat(runStepStatus.convertToEntityAttribute(null)).isNull();
        for (RunStepStatus value : RunStepStatus.values()) {
            String db = runStepStatus.convertToDatabaseColumn(value);
            assertThat(runStepStatus.convertToEntityAttribute(db)).isEqualTo(value);
        }

        VisibilityChangeTriggerConverter trigger = new VisibilityChangeTriggerConverter();
        assertThat(trigger.convertToDatabaseColumn(null)).isNull();
        assertThat(trigger.convertToEntityAttribute(null)).isNull();
        for (VisibilityChangeTrigger value : VisibilityChangeTrigger.values()) {
            String db = trigger.convertToDatabaseColumn(value);
            assertThat(trigger.convertToEntityAttribute(db)).isEqualTo(value);
        }

        WorkflowModerationStatusConverter moderation = new WorkflowModerationStatusConverter();
        assertThat(moderation.convertToDatabaseColumn(null)).isNull();
        assertThat(moderation.convertToEntityAttribute(null)).isNull();
        for (WorkflowModerationStatus value : WorkflowModerationStatus.values()) {
            String db = moderation.convertToDatabaseColumn(value);
            assertThat(moderation.convertToEntityAttribute(db)).isEqualTo(value);
        }

        WorkflowStatusConverter status = new WorkflowStatusConverter();
        assertThat(status.convertToDatabaseColumn(null)).isNull();
        assertThat(status.convertToEntityAttribute(null)).isNull();
        for (WorkflowStatus value : WorkflowStatus.values()) {
            String db = status.convertToDatabaseColumn(value);
            assertThat(status.convertToEntityAttribute(db)).isEqualTo(value);
        }

        WorkflowVersionSourceConverter versionSource = new WorkflowVersionSourceConverter();
        assertThat(versionSource.convertToDatabaseColumn(null)).isNull();
        assertThat(versionSource.convertToEntityAttribute(null)).isNull();
        for (WorkflowVersionSource value : WorkflowVersionSource.values()) {
            String db = versionSource.convertToDatabaseColumn(value);
            assertThat(versionSource.convertToEntityAttribute(db)).isEqualTo(value);
        }

        WorkflowVisibilityConverter visibility = new WorkflowVisibilityConverter();
        assertThat(visibility.convertToDatabaseColumn(null)).isNull();
        assertThat(visibility.convertToEntityAttribute(null)).isNull();
        for (WorkflowVisibility value : WorkflowVisibility.values()) {
            String db = visibility.convertToDatabaseColumn(value);
            assertThat(visibility.convertToEntityAttribute(db)).isEqualTo(value);
        }
    }

    @Test
    void versionSourceRenameableAndReviewSortValues() {
        assertThat(WorkflowVersionSource.MANUAL.renameable()).isTrue();
        assertThat(WorkflowVersionSource.HOTFIX.renameable()).isTrue();
        assertThat(WorkflowVersionSource.PUBLISH.renameable()).isFalse();
        assertThat(WorkflowVersionSource.ROLLBACK.renameable()).isFalse();
        assertThat(ReviewSort.values()).containsExactly(ReviewSort.NEWEST, ReviewSort.HELPFUL);
    }
}
