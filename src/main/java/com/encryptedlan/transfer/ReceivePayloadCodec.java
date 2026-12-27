package com.encryptedlan.transfer;

import java.io.IOException;
import java.util.UUID;

/**
 * The payload formats that M7 needs from M2 to receive a file, as agreed in issue #63.
 *
 * <p>M2 owns the implementation. Decoders must throw {@link IOException} for a payload
 * that is too short, too long, or that holds an unknown code. The signed offer and the
 * final ACK are not here, because they come from the M3 contract.</p>
 */
public interface ReceivePayloadCodec {

    /** The user refused the offer. */
    int REJECT_BY_USER = 1;
    /** The offer is not valid. */
    int REJECT_INVALID_OFFER = 2;

    /** One side cancelled the transfer. */
    int ERROR_CANCELLED = 1;
    /** A message was unexpected or malformed. */
    int ERROR_INVALID_MESSAGE = 2;
    /** A chunk could not be decrypted and authenticated. */
    int ERROR_DECRYPTION = 3;
    /** The file could not be written or published. */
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
