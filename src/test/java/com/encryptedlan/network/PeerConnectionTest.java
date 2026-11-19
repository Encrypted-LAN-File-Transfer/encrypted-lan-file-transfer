package com.encryptedlan.network;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

import com.encryptedlan.network.framing.Message;
import com.encryptedlan.network.framing.MessageType;

import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import java.io.OutputStream;

class PeerConnectionTest {

    @Test
    void constructorShouldRejectNullSocket() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new PeerConnection(null)
        );
    }


    @Test
    void shouldSendAndReceiveMessageBetweenTwoPeers() throws Exception {

    try (ServerSocket serverSocket = new ServerSocket(0)) {

        // Peer A connects to the local server
        Socket socketA = new Socket(
                "127.0.0.1",
                serverSocket.getLocalPort()
        );

        // Peer B accepts the connection
        Socket socketB = serverSocket.accept();

        try (socketA; socketB) {

            PeerConnection peerA = new PeerConnection(socketA);
            PeerConnection peerB = new PeerConnection(socketB);

            // Message sent by Peer A
            byte[] payload = "Hello Peer B!".getBytes(
                    StandardCharsets.UTF_8
            );

            Message sentMessage = new Message(
                    MessageType.TRANSFER_OFFER,
                    payload
            );

            // Send the message
            peerA.send(sentMessage);

            // Receive the message
            Message receivedMessage = peerB.receive();

            // Verify the received message
            assertNotNull(receivedMessage);

            assertEquals(
                    MessageType.TRANSFER_OFFER,
                    receivedMessage.getType()
            );

            assertArrayEquals(
                    payload,
                    receivedMessage.getPayload()
            );
        }
    }
}



    @Test
    void receiveShouldReturnNullWhenPeerClosesConnection() throws Exception {

        try (ServerSocket serverSocket = new ServerSocket(0)) {

            Socket socketA = new Socket(
                    "127.0.0.1",
                    serverSocket.getLocalPort()
            );

            Socket socketB = serverSocket.accept();

            PeerConnection peerA = new PeerConnection(socketA);
            PeerConnection peerB = new PeerConnection(socketB);

            // Peer A closes the connection
            peerA.close();

            // Peer B should receive null
            Message receivedMessage = peerB.receive();

            assertNull(receivedMessage);

            peerB.close();
        }
    }


    @Test
void receiveShouldThrowNetworkExceptionWhenFrameIsInterrupted()
        throws Exception {

    try (ServerSocket serverSocket = new ServerSocket(0)) {

        Socket socketA = new Socket(
                "127.0.0.1",
                serverSocket.getLocalPort()
        );

        Socket socketB = serverSocket.accept();

        PeerConnection peerB = new PeerConnection(socketB);

        // Send only the first byte of a frame
        OutputStream output = socketA.getOutputStream();
        output.write(MessageType.TRANSFER_OFFER.getCode());
        output.flush();

        // Close the sender before completing the frame
        socketA.close();

        // The receiver must report a network error
        assertThrows(
                NetworkException.class,
                peerB::receive
        );

        peerB.close();
    }
}
}