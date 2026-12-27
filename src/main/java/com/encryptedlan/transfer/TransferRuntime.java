package com.encryptedlan.transfer;

import com.encryptedlan.contact.ContactService;
import com.encryptedlan.crypto.CryptoServiceImpl;
import com.encryptedlan.crypto.Identity;
import com.encryptedlan.crypto.TransferReplayGuard;
import com.encryptedlan.network.NetworkException;
import com.encryptedlan.network.NetworkService;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class TransferRuntime implements AutoCloseable {

    private static final Duration ALLOWED_CLOCK_SKEW = Duration.ofMinutes(5);
    private static final int REPLAY_CAPACITY = 10_000;

    private final NetworkService network;
    private final TransferServiceImpl service;

    private TransferRuntime(NetworkService network, TransferServiceImpl service) {
        this.network = network;
        this.service = service;
    }

    public static <C extends ReceivePayloadCodec & SendPayloadCodec> TransferRuntime start(
            int port, Identity identity, ContactService contacts, NetworkService network,
            C codec, List<TransferListener> listeners) throws NetworkException {
        Objects.requireNonNull(network, "network");
        List<TransferListener> registered = List.copyOf(listeners);
        IncomingOfferVerifier verifier = new IncomingOfferVerifier(contacts, identity,
                new TransferReplayGuard(Clock.systemUTC(), ALLOWED_CLOCK_SKEW, REPLAY_CAPACITY),
                new CryptoServiceImpl());
        OutgoingOfferSigner signer = new OutgoingOfferSigner(identity, new CryptoServiceImpl());

        TransferServiceImpl service = new TransferServiceImpl();
        boolean started = false;
        try {
            registered.forEach(service::addListener);
            new OutgoingFileSender(service, network, contacts, signer, codec);
            IncomingConnectionHandler handler =
                    new IncomingConnectionHandler(service, verifier, codec);
            network.startListening(port, handler::handle);
            started = true;
            return new TransferRuntime(network, service);
        } finally {
            if (!started) {
                service.close();
            }
        }
    }

    public TransferService service() {
        return service;
    }

    public int listeningPort() {
        return network.getListeningPort();
    }

    @Override
    public void close() {
        try {
            network.stop();
        } finally {
            service.close();
        }
    }
}
