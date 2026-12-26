package com.encryptedlan.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferServiceImplTest {

    private final TransferServiceImpl service = new TransferServiceImpl();
    private final List<TransferStatus> received = new ArrayList<>();

    @Test
    void rejectNotifiesListenerOnce() {
        Transfer offer = registeredOffer();
        TransferListener listener = listener(() -> { });
        service.addListener(listener);
        service.addListener(listener);

        service.rejectTransfer(offer.getId());

        assertEquals(List.of(TransferStatus.REJECTED), received);
        assertNotNull(offer.getCompletedAt());
        assertThrows(TransferException.class, () -> service.rejectTransfer(offer.getId()));
        assertEquals(1, received.size());
    }

    @Test
    void brokenListenerDoesNotBlockTheOthers() {
        Transfer offer = registeredOffer();
        service.addListener(listener(() -> { throw new IllegalStateException("broken"); }));
        service.addListener(listener(() -> { }));

        service.rejectTransfer(offer.getId());

        assertEquals(2, received.size());
    }

    @Test
    void removedListenerReceivesNothing() {
        Transfer offer = registeredOffer();
        TransferListener listener = listener(() -> { });
        service.addListener(listener);
        service.removeListener(listener);

        service.rejectTransfer(offer.getId());

        assertEquals(TransferStatus.REJECTED, offer.getStatus());
        assertEquals(List.of(), received);
    }

    @Test
    void refusesUnknownAndInvalidOffers() {
        Transfer offer = registeredOffer();
        Transfer pending = Transfer.incoming(UUID.randomUUID(), "b.txt", 1);

        assertThrows(TransferException.class, () -> service.rejectTransfer(UUID.randomUUID()));
        assertThrows(TransferException.class, () -> service.registerOffer(offer));
        assertThrows(IllegalArgumentException.class, () -> service.registerOffer(pending));
    }

    private Transfer registeredOffer() {
        Transfer offer = Transfer.incoming(UUID.randomUUID(), "a.txt", 1);
        offer.moveTo(TransferStatus.AWAITING_ACCEPT);
        service.registerOffer(offer);
        return offer;
    }

    private TransferListener listener(Runnable action) {
        return new TransferListener() {
            @Override
            public void onStatusChanged(Transfer transfer) {
                received.add(transfer.getStatus());
                action.run();
            }

            @Override
            public void onProgress(Transfer transfer) { }

            @Override
            public void onError(Transfer transfer, String message) { }
        };
    }
}
