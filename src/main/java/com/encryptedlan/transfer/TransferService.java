package com.encryptedlan.transfer;

import java.nio.file.Path;
import java.util.UUID;

public interface TransferService {

    Transfer sendFile(Path file, String contactId);

    void acceptTransfer(UUID transferId, Path destination);

    void rejectTransfer(UUID transferId);

    void cancelTransfer(UUID transferId);

    void addListener(TransferListener listener);

    void removeListener(TransferListener listener);
}
