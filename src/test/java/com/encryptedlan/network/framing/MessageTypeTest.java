
package com.encryptedlan.network.framing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MessageTypeTest {

    @Test
    void shouldReturnCorrectCode() {
        assertEquals(1, MessageType.TRANSFER_OFFER.getCode());
        assertEquals(4, MessageType.FILE_CHUNK.getCode());
        assertEquals(7, MessageType.TRANSFER_ERROR.getCode());
    }

    @Test
    void shouldConvertCodeToMessageType() {
        assertEquals(
                MessageType.FILE_CHUNK,
                MessageType.fromCode(4)
        );
    }

    @Test
    void shouldRejectUnknownCode() {
        assertThrows(
                IllegalArgumentException.class,
                () -> MessageType.fromCode(99)
        );
    }
}



// Ces trois tests vérifient :
// 1. Que les codes sont correctement attribués.
// 2. Que la conversion numérique vers enum fonctionne.
// 3. Qu'un code inconnu est rejeté.