
package com.encryptedlan.transfer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.*;

class TransferStatusTest {

    @Test
    void shouldAllowAllValidTransitions() {
        assertAll(
            () -> assertTrue(TransferStatus.PENDING.canMoveTo(
                    TransferStatus.AWAITING_ACCEPT)),
            () -> assertTrue(TransferStatus.PENDING.canMoveTo(
                    TransferStatus.FAILED)),

            () -> assertTrue(TransferStatus.AWAITING_ACCEPT.canMoveTo(
                    TransferStatus.IN_PROGRESS)),
            () -> assertTrue(TransferStatus.AWAITING_ACCEPT.canMoveTo(
                    TransferStatus.REJECTED)),
            () -> assertTrue(TransferStatus.AWAITING_ACCEPT.canMoveTo(
                    TransferStatus.FAILED)),
            () -> assertTrue(TransferStatus.AWAITING_ACCEPT.canMoveTo(
                    TransferStatus.CANCELLED)),

            () -> assertTrue(TransferStatus.IN_PROGRESS.canMoveTo(
                    TransferStatus.COMPLETED)),
            () -> assertTrue(TransferStatus.IN_PROGRESS.canMoveTo(
                    TransferStatus.CANCELLED)),
            () -> assertTrue(TransferStatus.IN_PROGRESS.canMoveTo(
                    TransferStatus.FAILED))
        );
    }

    @ParameterizedTest
    @EnumSource(TransferStatus.class)
    void shouldValidateAllTransitions(TransferStatus from) {
        for (TransferStatus to : TransferStatus.values()) {
            boolean expected = switch (from) {
                case PENDING ->
                    to == TransferStatus.AWAITING_ACCEPT
                    || to == TransferStatus.FAILED;

                case AWAITING_ACCEPT ->
                    to == TransferStatus.IN_PROGRESS
                    || to == TransferStatus.REJECTED
                    || to == TransferStatus.FAILED
                    || to == TransferStatus.CANCELLED;

                case IN_PROGRESS ->
                    to == TransferStatus.COMPLETED
                    || to == TransferStatus.CANCELLED
                    || to == TransferStatus.FAILED;

                default -> false;
            };

            assertEquals(expected, from.canMoveTo(to),
                    "Incorrect transition: " + from + " -> " + to);
        }
    }

    @Test
    void shouldIdentifyTerminalStates() {
        for (TransferStatus status : TransferStatus.values()) {
            boolean expected = switch (status) {
                case COMPLETED, REJECTED, FAILED, CANCELLED -> true;
                default -> false;
            };

            assertEquals(expected, status.isTerminal());
        }
    }

    @ParameterizedTest
    @EnumSource(TransferStatus.class)
    void shouldRejectNullTransitions(TransferStatus status) {
        assertFalse(status.canMoveTo(null));
    }
}
