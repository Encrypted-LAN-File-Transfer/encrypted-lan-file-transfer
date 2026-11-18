
package com.encryptedlan.network.framing;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;

import java.io.InputStream;

import java.io.EOFException;

import java.io.IOException;



class MessageCodecTest {

    @Test
    void shouldEncodeMessageCorrectly() throws Exception {

        MessageCodec codec = new MessageCodec();

        Message message = new Message(
                MessageType.FILE_CHUNK,
                new byte[]{10, 20, 30}
        );

        ByteArrayOutputStream output =
                new ByteArrayOutputStream();

        codec.write(message, output);

        byte[] frame = output.toByteArray();

        assertEquals(8, frame.length);

        assertEquals(4, frame[0] & 0xFF);

        assertEquals(0, frame[1] & 0xFF);
        assertEquals(0, frame[2] & 0xFF);
        assertEquals(0, frame[3] & 0xFF);
        assertEquals(3, frame[4] & 0xFF);

        assertArrayEquals(
                new byte[]{10, 20, 30},
                new byte[]{
                        frame[5],
                        frame[6],
                        frame[7]
                }
        );
    }



    @Test
    void shouldDecodeMessageCorrectly() throws Exception {

        MessageCodec codec = new MessageCodec();

        Message originalMessage = new Message(
                MessageType.FILE_CHUNK,
                new byte[]{10, 20, 30}
        );

        // Encode the message
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        codec.write(originalMessage, output);

        // Convert encoded bytes into an input stream
        ByteArrayInputStream input =
                new ByteArrayInputStream(output.toByteArray());

        // Decode the message
        Message decodedMessage = codec.read(input);

        // Verify that the decoded message is not null
        assertNotNull(decodedMessage);

        // Compare original and decoded messages
        assertEquals(
                originalMessage.getType(),
                decodedMessage.getType()
        );

        assertArrayEquals(
                originalMessage.getPayload(),
                decodedMessage.getPayload()
        );
    }


    private static class OneByteAtATimeInputStream extends InputStream {

        private final byte[] data;
        private int position = 0;

        public OneByteAtATimeInputStream(byte[] data) {
            this.data = data;
        }

        @Override
        public int read() {

            if (position >= data.length) {
                return -1;
            }

            return data[position++] & 0xFF;
        }
    }


    @Test
    void shouldDecodeMessageWhenBytesArriveOneAtATime() throws Exception {

        MessageCodec codec = new MessageCodec();

        Message originalMessage = new Message(
                MessageType.FILE_CHUNK,
                new byte[]{10, 20, 30}
        );

        // Encode the original message
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        codec.write(originalMessage, output);

        // Create an input stream that provides one byte at a time
        InputStream input = new OneByteAtATimeInputStream(
                output.toByteArray()
        );

        // Decode the message
        Message decodedMessage = codec.read(input);

        // Verify the decoded message
        assertEquals(
                originalMessage.getType(),
                decodedMessage.getType()
        );

        assertArrayEquals(
                originalMessage.getPayload(),
                decodedMessage.getPayload()
        );
    }




    @Test
    void shouldReturnNullWhenStreamIsEmpty() throws Exception {

        MessageCodec codec = new MessageCodec();

        ByteArrayInputStream input =
                new ByteArrayInputStream(new byte[0]);

        Message result = codec.read(input);

        assertNull(result);
    }


    @Test
    void shouldThrowEOFExceptionWhenHeaderIsIncomplete() {

        MessageCodec codec = new MessageCodec();

        byte[] incompleteHeader = {
                4, 0, 0
        };

        ByteArrayInputStream input =
                new ByteArrayInputStream(incompleteHeader);

        assertThrows(
                EOFException.class,
                () -> codec.read(input)
        );
    }


    @Test
    void shouldThrowEOFExceptionWhenPayloadIsIncomplete() {

        MessageCodec codec = new MessageCodec();

        byte[] incompletePayload = {
                4, 0, 0, 0, 3,
                10, 20
        };

        ByteArrayInputStream input =
                new ByteArrayInputStream(incompletePayload);

        assertThrows(
                EOFException.class,
                () -> codec.read(input)
        );
    }


        @Test
    void shouldThrowIOExceptionWhenMessageTypeIsUnknown() {

        MessageCodec codec = new MessageCodec();

        byte[] invalidFrame = {
        99 // Unknown message type
         };

        ByteArrayInputStream input =
                new ByteArrayInputStream(invalidFrame);

        assertThrows(
                IOException.class,
                () -> codec.read(input)
        );
    }



    @Test
    void shouldThrowIOExceptionWhenPayloadLengthIsNegative() {

        MessageCodec codec = new MessageCodec();

        byte[] invalidFrame = {
                4,                      // FILE_CHUNK
                (byte) 0xFF,
                (byte) 0xFF,
                (byte) 0xFF,
                (byte) 0xFF             // Payload length = -1
        };

        ByteArrayInputStream input =
                new ByteArrayInputStream(invalidFrame);

        assertThrows(
                IOException.class,
                () -> codec.read(input)
        );
    }



    @Test
    void shouldThrowIOExceptionWhenPayloadLengthExceedsMaximum() {

        MessageCodec codec = new MessageCodec();

        byte[] oversizedFrame = {
                4,              // FILE_CHUNK
                0x00,
                0x10,
                0x00,
                0x01            // Length = 1,048,577 bytes
        };

        ByteArrayInputStream input =
                new ByteArrayInputStream(oversizedFrame);

        assertThrows(
                IOException.class,
                () -> codec.read(input)
        );
}

    @Test
    void shouldThrowIOExceptionWhenWritingPayloadExceedsMaximum() {

    MessageCodec codec = new MessageCodec();

    byte[] oversizedPayload = new byte[1024 * 1024 + 1];

    Message message = new Message(
            MessageType.FILE_CHUNK,
            oversizedPayload
    );

    ByteArrayOutputStream output = new ByteArrayOutputStream();

    assertThrows(
            IOException.class,
            () -> codec.write(message, output)
    );
}


    @Test
    void shouldDecodeMessageWithEmptyPayload() {

        MessageCodec codec = new MessageCodec();

        byte[] frame = {
                2,              // TRANSFER_ACCEPT
                0, 0, 0, 0       // Payload length = 0
        };

        ByteArrayInputStream input =
                new ByteArrayInputStream(frame);

        Message message = assertDoesNotThrow(
                () -> codec.read(input)
        );

        assertEquals(MessageType.TRANSFER_ACCEPT, message.getType());
        assertEquals(0, message.getPayload().length);
    }




            }
