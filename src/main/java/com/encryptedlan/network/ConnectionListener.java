
package com.encryptedlan.network;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.function.Consumer;

/**
 * Listens for incoming TCP connections and hands accepted peers
 * to the component responsible for handling them.
 *
 * Runs the accept loop on a dedicated thread so that blocking
 * accept operations do not block the application thread.
 */
public class ConnectionListener {

    private final int port;
    private final Consumer<PeerConnection> onIncoming;

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    /**
     * Creates a listener configured to listen on the specified port.
     *
     * @param port       the local port to listen on (0 selects an available port)
     * @param onIncoming callback invoked when a peer connects
     */
    public ConnectionListener(int port, Consumer<PeerConnection> onIncoming) {
        this.port = port;
        this.onIncoming = onIncoming;
    }

    /**
     * Creates the server socket and starts the listener thread.
     *
     * @throws NetworkException if the server socket cannot be created
     */
    public synchronized void start() throws NetworkException {

        if (running) {
            throw new IllegalStateException("Listener is already running");
        }

        try {
            this.serverSocket = new ServerSocket(port);
        } catch (IOException e) {
            throw new NetworkException(
                    "Could not start listening on port " + port, e
            );
        }

        running = true;

        acceptThread = new Thread(this::acceptLoop, "ConnectionListener");
        acceptThread.start();
    }

    /**
     * Continuously waits for incoming TCP connections.
     * Each accepted socket is wrapped in a PeerConnection
     * and passed to the incoming connection callback.
     */
    private void acceptLoop() {

        while (running) {
            try {
                Socket socket = serverSocket.accept();

                PeerConnection peer = new PeerConnection(socket);
                onIncoming.accept(peer);

            } catch (IOException e) {

                if (!running) {
                    break;
                }

                System.err.println("Unexpected error while accepting connections:");
                e.printStackTrace();

                running = false;
                closeServerSocket();
                break;

            } catch (NetworkException e) {

                System.err.println("Could not initialize incoming peer connection:");
                e.printStackTrace();

            } catch (RuntimeException e) {

                System.err.println("Error while handling an incoming connection:");
                e.printStackTrace();
            }
        }
    }

    /**
     * Stops the listener, closes the server socket and waits
     * for the accept thread to terminate.
     */
    public void stop() {

        running = false;
        closeServerSocket();

        if (acceptThread != null && acceptThread != Thread.currentThread()) {
            try {
                acceptThread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Closes the server socket if it is still open.
     * Closing it unblocks a thread waiting inside accept().
     */
    private void closeServerSocket() {

        if (serverSocket != null && !serverSocket.isClosed()) {
            try {
                serverSocket.close();
            } catch (IOException e) {
                System.err.println("Error while closing server socket:");
                e.printStackTrace();
            }
        }
    }

    /**
     * Returns the actual port assigned to the server socket.
     *
     * @return the local listening port
     * @throws IllegalStateException if the listener has not been started
     */
    public int getLocalPort() {

        if (serverSocket == null) {
            throw new IllegalStateException("Listener has not been started");
        }

        return serverSocket.getLocalPort();
    }
}
