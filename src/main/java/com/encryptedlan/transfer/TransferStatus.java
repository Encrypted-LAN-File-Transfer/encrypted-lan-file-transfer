
package com.encryptedlan.transfer;

public enum TransferStatus {
    PENDING,
    AWAITING_ACCEPT,
    IN_PROGRESS,
    COMPLETED,
    REJECTED,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED
                || this == REJECTED
                || this == FAILED
                || this == CANCELLED;
    }

    public boolean canMoveTo(TransferStatus next) {
        return switch (this) {
            case PENDING ->
                    next == AWAITING_ACCEPT || next == FAILED;

            case AWAITING_ACCEPT ->
                    next == IN_PROGRESS
                            || next == REJECTED
                            || next == FAILED
                            || next == CANCELLED;

            case IN_PROGRESS ->
                    next == COMPLETED
                            || next == CANCELLED
                            || next == FAILED;

            default -> false;
        };
    }
}
