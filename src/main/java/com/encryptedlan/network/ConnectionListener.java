package com.encryptedlan.network;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Accepts incoming TCP connections and dispatches initialized peers
 * to the application callback without running that callback on the
 * blocking accept thread.
 */
public class ConnectionListener {

    private static final Logger LOGGER = Logger.getLogger(ConnectionListener.class.getName());

    private static final int SOCKET_READ_TIMEOUT_MS = 30_000;
    private static final int CALLBACK_SHUTDOWN_WAIT_MS = 1_000;
    private static final int ACCEPT_THREAD_JOIN_MS = 1_000;

    private final int port;
    private final Consumer<PeerConnection> onIncoming;
    private final ConnectionLimiter connectionLimiter;

    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;
    private volatile ExecutorService callbackExecutor;
    private volatile boolean running;

    /**
     * Convenience constructor for standalone listener use.
     * NetworkServiceImpl should use the constructor that receives its
     * shared limiter so incoming and outgoing connections share one limit.
     */
    public ConnectionListener(int port, Consumer<PeerConnection> onIncoming) {
        this(port, onIncoming, new ConnectionLimiter());
    }

    public ConnectionListener(
            int port,
            Consumer<PeerConnection> onIncoming,
            ConnectionLimiter connectionLimiter) {
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 0 and 65535");
        }
        if (onIncoming == null) {
            throw new IllegalArgumentException("onIncoming callback cannot be null");
        }
        if (connectionLimiter == null) {
            throw new IllegalArgumentException("connectionLimiter cannot be null");
        }

        this.port = port;
        this.onIncoming = onIncoming;
        this.connectionLimiter = connectionLimiter;
    }

    /**
     * Opens the server socket and starts a daemon accept thread.
     */
    public synchronized void start() throws NetworkException {
        if (running) {
            throw new IllegalStateException("Listener is already running");
        }

        try {
            serverSocket = new ServerSocket(port);
        } catch (IOException e) {
            throw new NetworkException("Could not start listening on port " + port, e);
        }

        callbackExecutor = Executors.newFixedThreadPool(
                connectionLimiter.getMaxConnections(),
                new DaemonThreadFactory("IncomingPeerHandler"));

        running = true;
        acceptThread = new Thread(this::acceptLoop, "ConnectionListener");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void acceptLoop() {
        try {
            while (running) {
                try {
                    Socket socket = serverSocket.accept();
                    prepareIncomingSocket(socket);
                } catch (IOException e) {
                    if (running) {
                        LOGGER.log(Level.SEVERE, "Unexpected error while accepting connections", e);
                    }
                    break;
                }
            }
        } finally {
            running = false;
            ExecutorService executor = callbackExecutor;
            if (executor != null) {
                executor.shutdown();
            }
        }
    }

    private void prepareIncomingSocket(Socket socket) {
        ConnectionLimiter.Reservation reservation = connectionLimiter.tryReserve();

        if (reservation == null) {
            closeSocket(socket);
            return;
        }

        PeerConnection peer = null;

        try {
            socket.setSoTimeout(SOCKET_READ_TIMEOUT_MS);
            socket.setTcpNoDelay(true);

            // The reservation is released by PeerConnection's close callback.
            peer = new PeerConnection(socket, reservation::release);

            IncomingTask task = new IncomingTask(peer);
            callbackExecutor.execute(task);

        } catch (IOException | NetworkException e) {
            reservation.release();
            closeSocket(socket);
            LOGGER.log(Level.WARNING, "Could not initialize incoming peer connection", e);

        } catch (RejectedExecutionException e) {
            // The executor is shutting down. The peer was not handed to the callback.
            if (peer != null) {
                closePeer(peer);
            } else {
                reservation.release();
                closeSocket(socket);
            }
        }
    }

    /**
     * Stops accepting new peers. It deliberately does not close established peers.
     * Callback shutdown is bounded so a slow application callback cannot hang
     * stop().
     */
    public void stop() {
        running = false;
        closeServerSocket();

        Thread thread = acceptThread;
        if (thread != null && thread != Thread.currentThread()) {
            try {
                thread.join(ACCEPT_THREAD_JOIN_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        ExecutorService executor = callbackExecutor;
        if (executor != null) {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(CALLBACK_SHUTDOWN_WAIT_MS, TimeUnit.MILLISECONDS)) {
                    List<Runnable> pending = executor.shutdownNow();
                    for (Runnable task : pending) {
                        if (task instanceof IncomingTask) {
                            ((IncomingTask) task).closeIfNotStarted();
                        }
                    }
                }
            } catch (InterruptedException e) {
                List<Runnable> pending = executor.shutdownNow();
                for (Runnable task : pending) {
                    if (task instanceof IncomingTask) {
                        ((IncomingTask) task).closeIfNotStarted();
                    }
                }
                Thread.currentThread().interrupt();
            }
        }
    }

    private void closeServerSocket() {
        ServerSocket current = serverSocket;
        if (current != null && !current.isClosed()) {
            try {
                current.close();
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Error while closing server socket", e);
            }
        }
    }

    private static void closeSocket(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Error while closing rejected socket", e);
        }
    }

    private static void closePeer(PeerConnection peer) {
        try {
            peer.close();
        } catch (NetworkException e) {
            LOGGER.log(Level.WARNING, "Error while closing peer connection", e);
        }
    }

    public boolean isRunning() {
        return running;
    }

    /**
     * Returns the actual local port, including the OS-assigned port when
     * the listener was started with port 0.
     */
    public int getLocalPort() {
        ServerSocket current = serverSocket;
        if (current == null || current.isClosed()) {
            throw new IllegalStateException("Listener is not currently listening");
        }
        return current.getLocalPort();
    }

    private final class IncomingTask implements Runnable {
        // 0 = pending, 1 = running, 2 = cancelled before start
        private final AtomicInteger state = new AtomicInteger(0);
        private final PeerConnection peer;

        private IncomingTask(PeerConnection peer) {
            this.peer = peer;
        }

        @Override
        public void run() {
            if (!state.compareAndSet(0, 1)) {
                return;
            }

            try {
                onIncoming.accept(peer);
            } catch (RuntimeException e) {
                // A callback that fails has not successfully taken ownership.
                closePeer(peer);
                LOGGER.log(Level.WARNING, "Incoming connection callback failed", e);
            }
        }

        private void closeIfNotStarted() {
            if (state.compareAndSet(0, 2)) {
                closePeer(peer);
            }
        }
    }

    private static final class DaemonThreadFactory implements java.util.concurrent.ThreadFactory {
        private final String prefix;
        private final AtomicInteger sequence = new AtomicInteger();

        private DaemonThreadFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable task) {
            Thread thread = new Thread(task, prefix + "-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }
}
