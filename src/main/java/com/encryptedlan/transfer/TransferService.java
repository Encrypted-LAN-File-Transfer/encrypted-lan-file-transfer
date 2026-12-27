
package com.encryptedlan.transfer;

import java.nio.file.Path;
import java.util.UUID;

public interface TransferService {

    /**
     * Offers a file to a saved contact and returns at once. The returned copy gives
     * the ID and
     * does not change. Listeners report the rest, starting with {@code PENDING}.
     *
     * @throws TransferException if the contact is unknown or the file cannot be
     *                           sent
     */
    Transfer sendFile(Path file, long contactId);

    void acceptTransfer(UUID transferId, Path destination);

    void rejectTransfer(UUID transferId);

    void cancelTransfer(UUID transferId);

    void addListener(TransferListener listener);

    void removeListener(TransferListener listener);
}
