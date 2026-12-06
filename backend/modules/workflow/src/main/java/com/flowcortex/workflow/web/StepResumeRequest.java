package com.flowcortex.workflow.web;

/**
 * Optional body of a step retry or execute. {@code acknowledgeCost} is the member's confirmation of a
 * step cost above their balance; absent means not confirmed. Reset takes no body.
 */
record StepResumeRequest(Boolean acknowledgeCost) {
}
