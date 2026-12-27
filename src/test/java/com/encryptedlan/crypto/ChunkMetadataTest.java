package com.encryptedlan.crypto;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

class ChunkMetadataTest {
    // Vérifier que le préfixe généré contient bien 4 octets
    @Test
    void testGeneratePrefix() {
        byte[] prefix = ChunkMetadata.generatePrefix();
        assertNotNull(prefix);
        assertEquals(4, prefix.length);
    }

    // Vérifier la structure du nonce
    @Test
    void testBuildNonce() {
        // Utiliser un préfixe fixe pour connaître le résultat attendu
        byte[] prefix = {1, 2, 3, 4};
        int chunkIndex = 5;
        byte[] nonce = ChunkMetadata.buildNonce(prefix, chunkIndex);

        // Représentation binaire attendue du nonce
        byte[] expected = {1, 2, 3, 4,0, 0, 0, 0, 0, 0, 0, 5 };
        // Vérifier la taille totale du nonce
        assertEquals(12, nonce.length);

        // Comparer les deux tableaux octet par octet
        assertArrayEquals(expected, nonce);
    }

    // Vérifier la construction de l'AAD
    @Test
    void testBuildAAD() {
        UUID transferId = new UUID(1L, 2L);
        int chunkIndex = 5;
        boolean isLast = true;
        byte[] aad = ChunkMetadata.buildAAD( transferId , chunkIndex, isLast);

        assertEquals(25, aad.length);
        ByteBuffer buffer = ByteBuffer.wrap(aad);
        assertEquals(1L, buffer.getLong());
        assertEquals(2L, buffer.getLong());
        assertEquals(5L, buffer.getLong());
        assertEquals((byte) 1, buffer.get());
    }

    //in case isLast is false
    @Test
    void testNonLastChunk() {

        byte[] aad = ChunkMetadata.buildAAD(UUID.randomUUID(), 0, false);
        assertEquals((byte) 0, aad[24]);}

    @Test
    void testInvalidChunkIndex() {

        assertThrows(IllegalArgumentException.class,() -> ChunkMetadata.buildNonce(new byte[4], -1));

        assertThrows(IllegalArgumentException.class,() -> ChunkMetadata.buildAAD(UUID.randomUUID(), -1, false));}

    // Vérifier qu'un préfixe de taille incorrecte est rejeté.
    @Test
    void testInvalidPrefix() {

        assertThrows(IllegalArgumentException.class,() -> ChunkMetadata.buildNonce(new byte[3], 0));
    }

    // absence d'un identifiant de transfert.
    @Test
    void testNullTransferId() {
        assertThrows(NullPointerException.class,() -> ChunkMetadata.buildAAD(null, 0, false));
    }
}