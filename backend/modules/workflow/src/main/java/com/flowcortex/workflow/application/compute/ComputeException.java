package com.flowcortex.workflow.application.compute;

/** Why a table could not be computed; the message is in the shape the run page reads the column and row from. */
public final class ComputeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** What stopped the computation. */
    public enum Fault {
        COLUMN_MISSING, EXPRESSION_INVALID, NOT_A_NUMBER, TOO_LARGE
    }

    private final Fault fault;

    private ComputeException(Fault fault, String message) {
        super(message);
        this.fault = fault;
    }

    public Fault fault() {
        return fault;
    }

    static ComputeException columnMissing(String column) {
        return new ComputeException(Fault.COLUMN_MISSING, "No column named: " + column);
    }

    static ComputeException expressionInvalid(int position) {
        return new ComputeException(Fault.EXPRESSION_INVALID, "The formula is not valid at character " + position);
    }

    /** @param row 1-based, as the table was given */
    static ComputeException notANumber(int row, String column) {
        return new ComputeException(Fault.NOT_A_NUMBER, "Not a number in row " + row + " of column: " + column);
    }

    static ComputeException tooLarge(String message) {
        return new ComputeException(Fault.TOO_LARGE, message);
    }
}
