package com.encryptedlan.transfer;

import java.io.IOException;
import java.util.UUID;

/**
 * Payload formats required by the M7 sender.
 *
 * <p>M2 owns the implementation. Decoders reject malformed, truncated,
 * oversized and non-canonical payloads with {@link IOException}.</p>
 */
public interface SendPayloadCodec {

    record Reject(UUID transferId, int reasonCode) {
    }

    byte[] encodeChunk(UUID transferId, int index, byte[] encrypted);

    byte[] encodeComplete(UUID transferId);

    byte[] encodeError(UUID transferId, int errorCode, String message);

    UUID decodeAccept(byte[] payload) throws IOException;

    Reject decodeReject(byte[] payload) throws IOException;

    ReceivePayloadCodec.TransferError decodeError(byte[] payload) throws IOException;
}
