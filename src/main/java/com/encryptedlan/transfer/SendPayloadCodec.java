package com.encryptedlan.transfer;

import java.io.IOException;
import java.util.UUID;

/**
 * The payload formats that M7 needs from M2 to send a file, as agreed in issue #63.
 *
 * <p>M2 owns the implementation. One class can implement this interface and
 * {@link ReceivePayloadCodec}, which also defines the reason and error codes. Decoders must
 * throw {@link IOException} for a payload that is too short, too long, or that holds an
 * unknown code. The signed offer and the final ACK come from the M3 contract.</p>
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
