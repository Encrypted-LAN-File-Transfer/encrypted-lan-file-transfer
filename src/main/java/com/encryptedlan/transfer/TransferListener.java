
package com.encryptedlan.transfer;

/**
 * Receives transfer lifecycle events.
 */
public interface TransferListener {

    void onStatusChanged(Transfer transfer);

    void onProgress(Transfer transfer);

    void onError(Transfer transfer, String message);
}
