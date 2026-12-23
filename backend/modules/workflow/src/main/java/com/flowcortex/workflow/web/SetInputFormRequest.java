package com.flowcortex.workflow.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** The whole new form in the order it is shown; an empty list removes it. The service says what is wrong per field. */
record SetInputFormRequest(@NotNull @Size(max = 100) List<@NotNull InputFieldBody> fields) {
}
