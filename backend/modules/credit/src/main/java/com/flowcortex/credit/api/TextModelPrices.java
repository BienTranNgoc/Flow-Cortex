package com.flowcortex.credit.api;

/** The prices active now for one text model; a direction without an active row is null. */
public record TextModelPrices(TextModel model, TextPrice in, TextPrice out) {
}
