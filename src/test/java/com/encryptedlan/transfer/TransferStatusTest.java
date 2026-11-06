
package com.encryptedlan.transfer;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TransferStatusTest {

    @Test
    void shouldAllowValidTransition() {
        assertTrue(
                TransferStatus.PENDING.canMoveTo(
                        TransferStatus.AWAITING_ACCEPT
                )
        );
    }

    @Test
    void shouldRejectInvalidTransition() {
        assertFalse(
                TransferStatus.COMPLETED.canMoveTo(
                        TransferStatus.IN_PROGRESS
                )
        );
    }

    @Test
    void shouldRecognizeTerminalStatus() {
        assertTrue(TransferStatus.COMPLETED.isTerminal());
        assertTrue(TransferStatus.FAILED.isTerminal());
        assertFalse(TransferStatus.IN_PROGRESS.isTerminal());
    }
}
