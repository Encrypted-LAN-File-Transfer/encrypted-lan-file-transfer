package com.encryptedlan.transfer;

import java.nio.ByteBuffer;
import java.util.UUID;

final class PayloadBytes {

    private PayloadBytes() {
    }

    static byte[] idBytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits()).array();
    }

    static int codeOf(byte[] payload) {
        return ByteBuffer.wrap(payload).getInt(16);
    }
}
