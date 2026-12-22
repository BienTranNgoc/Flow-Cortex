package com.flowcortex.workflow.application;

import com.flowcortex.media.api.MediaJobs;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** The step types that work on text, documents and tables inside the application, for {@link StepExecutorRegistry}. */
@Component
class WorkStepExecutors {

    private final List<StepExecutor> all;

    WorkStepExecutors(SaveTemplateStepExecutor saveTemplate, DataStoreSetStepExecutor dataStoreSet,
            DocumentReadStepExecutor documentRead, MediaJobs mediaJobs, DeliverySteps delivery) {
        List<StepExecutor> executors = new ArrayList<>(List.of(new FixedTextStepExecutor(),
                new TextValidateStepExecutor(), saveTemplate, dataStoreSet, documentRead));
        for (ExportStepExecutor.Format format : ExportStepExecutor.Format.values()) {
            executors.add(new ExportStepExecutor(format, mediaJobs));
        }
        executors.add(new TableStepExecutor(TableStepExecutor.COMPUTE));
        executors.add(new TableStepExecutor(TableStepExecutor.CHART));
        executors.addAll(delivery.executors());
        this.all = List.copyOf(executors);
    }

    List<StepExecutor> all() {
        return all;
    }
}
