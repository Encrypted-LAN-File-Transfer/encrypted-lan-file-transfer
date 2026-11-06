
package com.encryptedlan.transfer;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TransferTest {

    @Test
    void shouldAllowValidTransition() {
        Transfer transfer = new Transfer(
                "rapport.pdf",
                Direction.SEND,
                5000
        );

        transfer.moveTo(TransferStatus.AWAITING_ACCEPT);

        assertEquals(
                TransferStatus.AWAITING_ACCEPT,
                transfer.getStatus()
        );
    }

    @Test
    void shouldRejectInvalidTransition() {
        Transfer transfer = new Transfer(
                "rapport.pdf",
                Direction.SEND,
                5000
        );

        assertThrows(
                IllegalStateException.class,
                () -> transfer.moveTo(TransferStatus.COMPLETED)
        );
    }
}
