package com.encryptedlan.transfer;

import java.io.IOException;
import java.util.UUID;

/**
 * Payload formats required by the M7 receiver.
 *
 * <p>M2 owns the implementation. Decoders reject malformed, truncated,
 * oversized and non-canonical payloads with {@link IOException}.</p>
 */
public interface ReceivePayloadCodec {

    int REJECT_BY_USER = 1;
    int REJECT_INVALID_OFFER = 2;

    int ERROR_CANCELLED = 1;
    int ERROR_INVALID_MESSAGE = 2;
    int ERROR_DECRYPTION = 3;
    int ERROR_FILE = 4;

    record FileChunk(UUID transferId, int index, byte[] encrypted) {
    }

    record TransferError(UUID transferId, int code) {
    }

    byte[] encodeAccept(UUID transferId);

    byte[] encodeReject(UUID transferId, int reasonCode);

    byte[] encodeError(UUID transferId, int errorCode, String message);

    FileChunk decodeChunk(byte[] payload) throws IOException;

    UUID decodeComplete(byte[] payload) throws IOException;

    TransferError decodeError(byte[] payload) throws IOException;
}
