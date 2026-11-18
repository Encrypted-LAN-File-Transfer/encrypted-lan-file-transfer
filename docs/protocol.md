# Network Communication Protocol

**Project:** Encrypted LAN File Transfer

**Module:** M2 — Network Framing and Protocol

**Status:** Proposed — Pending Team Approval

**Implementation Language:** Java 21

---

## 1. Purpose

This document describes the application-level communication protocol used by peers in the Encrypted LAN File Transfer project.

It defines how messages are structured, encoded, transmitted, and decoded over a network connection.

The protocol provides a common message format that allows the different project modules to exchange information consistently.

The framing layer is responsible for:

- Representing messages as sequences of bytes.
- Identifying the type of each message.
- Defining the length of each message payload.
- Reconstructing complete messages from incoming byte streams.
- Validating incoming message frames.

The framing layer does not implement TCP connection management, file transfer coordination, or encryption itself.

---

## 2. General Frame Structure

The protocol uses a fixed-size header followed by a variable-size payload.

Each frame consists of three fields:

| Field | Size | Description |
|---|---:|---|
| TYPE | 1 byte | Identifies the message type. |
| LENGTH | 4 bytes | Specifies the payload length in bytes. |
| PAYLOAD | N bytes | Contains the actual message data. |

### 2.1 Frame Layout

```text
+----------------+----------------------+------------------+
| TYPE (1 byte)  | LENGTH (4 bytes)     | PAYLOAD (N bytes)|
+----------------+----------------------+------------------+
```

The header has a fixed size of 5 bytes.

The total frame size is:

```text
FRAME SIZE = 5 + PAYLOAD LENGTH
```

### 2.2 Field Description

**TYPE**

A one-byte numeric identifier representing the message type.

**LENGTH**

A four-byte integer specifying the exact number of bytes in the payload.

The value is encoded using Big-Endian byte order.

Negative values are rejected by the current implementation.

**PAYLOAD**

A variable-length sequence of bytes containing the message data.

The framing layer treats the payload as opaque binary data. Its internal structure is defined by the corresponding application-level message contract.

### 2.3 Frame Interpretation

The receiver processes each frame in the following order:

1. Read one byte to identify the message type.
2. Read four bytes to determine the payload length.
3. Validate the message type and payload length.
4. Read exactly the specified number of payload bytes.
5. Reconstruct the corresponding Message object.

The LENGTH field allows the receiver to determine where the current frame ends and where the next frame begins.

### 2.4 Example

A TRANSFER_ACCEPT message with a three-byte payload:

```text
02 00 00 00 03 0A 14 1E
```

| Bytes | Meaning |
|---|---|
| `02` | TRANSFER_ACCEPT |
| `00 00 00 03` | Payload length: 3 bytes |
| `0A 14 1E` | Payload data |

---

## 3. Message Type Definitions

Each message contains a one-byte TYPE field identifying its purpose.

The current implementation defines the following message types:

| Code | Message Type | Description |
|---:|---|---|
| 1 | TRANSFER_OFFER | Proposes a file transfer. |
| 2 | TRANSFER_ACCEPT | Accepts a transfer offer. |
| 3 | TRANSFER_REJECT | Rejects a transfer offer. |
| 4 | FILE_CHUNK | Carries a portion of file data. |
| 5 | TRANSFER_COMPLETE | Indicates that a file transfer has completed. |
| 6 | TRANSFER_ACK | Acknowledges the reception of a message or transfer data. |
| 7 | TRANSFER_ERROR | Indicates that a transfer-related error occurred. |

### 3.1 Numeric Code Assignment

Each message type is associated with an explicitly assigned numeric code.

These codes are defined in the `MessageType` Java enum.

The protocol uses explicit numeric assignments instead of enum ordinal positions.

This ensures that message identifiers remain stable even if the order of enum declarations changes.

### 3.2 Message Type Validation

When decoding an incoming frame, the receiver must validate the TYPE field.

If the received numeric code does not correspond to a defined message type, the frame is rejected.

The current `MessageCodec` implementation raises an `IOException` for an unknown message type.

### 3.3 Compatibility Rule

Existing message type codes must not be reassigned to different meanings.

Any future addition or modification of message types must be documented and agreed upon by the project team to maintain compatibility between peers.

---

## 4. Payload Length Encoding

The LENGTH field occupies four bytes and specifies the exact payload size in bytes.

### 4.1 Byte Order

The protocol uses Big-Endian byte order for the four-byte LENGTH field.

In Big-Endian representation, the most significant byte is transmitted first.

Examples:

| Decimal Value | Big-Endian Representation |
|---:|---|
| 1 | `00 00 00 01` |
| 3 | `00 00 00 03` |
| 256 | `00 00 01 00` |
| 1024 | `00 00 04 00` |
| 65536 | `00 01 00 00` |

### 4.2 Java Implementation

The current implementation uses Java's `DataOutputStream.writeInt()` to encode the payload length.

The corresponding decoding operation uses `DataInputStream.readInt()`.

Both methods use Big-Endian byte order, ensuring consistent interpretation of the LENGTH field.

### 4.3 Length Interpretation

The LENGTH field represents the number of payload bytes only.

It does not include the TYPE field or the four-byte LENGTH field itself.

For example, a payload containing three bytes has a LENGTH value of `3`, regardless of the five-byte header size.

---

## 5. Validation Rules and Error Handling

The receiver must validate incoming frames before constructing a Message object.

The current MessageCodec implementation applies the following validation rules.

### 5.1 Message Type Validation

The TYPE field must correspond to a defined message type.

If the received code is unknown, the codec raises an `IOException`.

### 5.2 Payload Length Validation

The payload length must satisfy the following conditions:

- It must not be negative.
- It must not exceed the configured maximum payload size.

The current implementation defines:

```java
private static final int MAX_PAYLOAD_SIZE = 1024 * 1024;
```

This corresponds to 1 MiB (1,048,576 bytes).

The current accepted payload length range is therefore:

```text
0 <= PAYLOAD LENGTH <= 1,048,576 bytes
```

A negative length or a length exceeding the maximum causes an `IOException`.

**Note:** The 1 MiB limit reflects the current implementation and remains subject to team approval.

### 5.3 Incomplete Frames

The receiver must obtain the complete frame before returning a Message object.

The following situations are handled:

| Situation | Current behavior |
|---|---|
| Unknown message type | IOException |
| Negative payload length | IOException |
| Payload length exceeding the maximum | IOException |
| Incomplete length field | IOException (EOFException) |
| Incomplete payload | IOException (EOFException) |
| Complete valid frame | Message object returned |

The implementation uses `DataInputStream.readFully()` to ensure that the entire payload is read.

If the stream ends before all payload bytes are received, an exception is raised.

### 5.4 Null Arguments

The current MessageCodec implementation rejects null input and output streams, as well as null messages passed to its write method, using `IllegalArgumentException`.

The Message constructor rejects null message types and payloads using `NullPointerException`.

---

## 6. End-of-Stream Behavior

The protocol distinguishes between a clean end-of-stream and an incomplete frame.

### 6.1 Clean End-of-Stream

If the input stream reaches its end before the first byte of a new frame is read, the codec returns `null`.

This indicates that no new message is available because the stream has ended.

### 6.2 Incomplete Frame

If the stream ends after the beginning of a frame but before the complete header or payload has been read, the codec raises an `IOException`.

This prevents incomplete data from being interpreted as a valid message.

### 6.3 PeerConnection Behavior

The current `PeerConnection.receive()` method delegates message decoding to `MessageCodec`.

Its behavior is:

- Returns a Message when a complete frame is received.
- Returns `null` when the peer closes the connection cleanly before a new frame begins.
- Throws a `NetworkException` when an I/O error or incomplete frame occurs.

The `NetworkException` preserves the original IOException as its cause.

---

## 7. Maximum Payload Size

The current implementation limits the payload size to 1 MiB.

```text
MAX_PAYLOAD_SIZE = 1,048,576 bytes
```

This limit helps prevent excessively large payload allocations during frame decoding.

The maximum complete frame size under the current implementation is:

```text
5 bytes header + 1,048,576 bytes payload

= 1,048,581 bytes
```

The maximum payload size is an implementation-level constraint and remains subject to team approval.

Any modification must be reflected in the codec implementation and this document.

---

## 8. Frame Examples

This section provides examples of complete frames using the current message type assignments.

### 8.1 TRANSFER_ACCEPT

Message type: `TRANSFER_ACCEPT` (code 2)

Payload:

```text
0A 14 1E
```

Encoded frame:

```text
02 00 00 00 03 0A 14 1E
```

Explanation:

- `02`: Message type.
- `00 00 00 03`: Payload length (3 bytes).
- `0A 14 1E`: Payload.

Total frame size: 8 bytes.

### 8.2 TRANSFER_OFFER with an Empty Payload

Message type: `TRANSFER_OFFER` (code 1)

Payload length: 0 bytes.

Encoded frame:

```text
01 00 00 00 00
```

Explanation:

- `01`: Message type.
- `00 00 00 00`: Payload length (0 bytes).
- No payload bytes follow.

Total frame size: 5 bytes.

### 8.3 FILE_CHUNK

Message type: `FILE_CHUNK` (code 4)

Payload:

```text
41 42 43 44
```

Encoded frame:

```text
04 00 00 00 04 41 42 43 44
```

Explanation:

- `04`: Message type.
- `00 00 00 04`: Payload length (4 bytes).
- `41 42 43 44`: Payload data.

Total frame size: 9 bytes.

These examples demonstrate the framing format only. They do not define the internal structure of transfer payloads.

---

## 9. Implementation Mapping

The framing protocol is implemented through the following Java classes.

| Class | Responsibility |
|---|---|
| `Message` | Represents a message using its type and binary payload. |
| `MessageType` | Defines message types and their numeric identifiers. |
| `MessageCodec` | Encodes messages into byte streams and decodes incoming frames. |
| `PeerConnection` | Uses a Socket and MessageCodec to send and receive complete messages. |
| `NetworkException` | Represents failures reported by the network layer. |

### 9.1 Message

The `Message` class stores:

- A MessageType identifying the message.
- A byte array containing its payload.

It creates defensive copies of the payload during construction and retrieval to prevent external modifications to its internal data.

### 9.2 MessageType

The `MessageType` enum defines the supported message types and their explicit numeric codes.

It provides the `fromCode(int code)` method to retrieve a message type from its numeric identifier.

### 9.3 MessageCodec

The `MessageCodec` class is responsible for:

- Writing complete frames to an OutputStream.
- Reading complete frames from an InputStream.
- Validating message types.
- Validating payload lengths.
- Handling incomplete frames.
- Applying the configured maximum payload size.

The codec flushes the output stream after writing a complete frame.

It does not close the streams provided by its callers.

### 9.4 PeerConnection

The `PeerConnection` class represents a communication connection with another peer.

It uses a Socket and MessageCodec to provide:

- `send(Message message)`
- `receive()`
- `close()`

I/O failures are wrapped in `NetworkException`.

The `send()` method is synchronized to prevent concurrent writes from interleaving frame bytes.

Only one thread should call `receive()` at a time on a given PeerConnection.

---

## 10. Payload Format and Module Responsibilities

The framing layer transports payloads as byte arrays.

It does not define the internal serialization format of each message payload.

For example, the payload of a TRANSFER_OFFER may contain transfer metadata, while the payload of a FILE_CHUNK contains file data.

The precise payload structures must be defined and agreed upon by the modules responsible for transfer coordination and application-level message handling.

The framing layer is independent of the internal payload representation, provided that the payload is supplied as a byte array and respects the maximum size constraint.

---

## 11. Compatibility and Future Changes

To maintain compatibility between communicating peers:

- Existing message type codes must remain stable.
- The frame structure must remain consistent between peers.
- The LENGTH field must continue to use Big-Endian byte order.
- Payload length validation must be consistent.
- Any protocol modification must be documented and communicated to the affected modules.

New message types or changes to the framing structure require team review and approval.

---

## 12. Pending Team Approval

The following items require confirmation by the project team:

- Approval of the general frame structure.
- Approval of the seven message type codes.
- Approval of the Big-Endian length encoding.
- Confirmation of the maximum payload size (currently 1 MiB).
- Confirmation of the clean end-of-stream behavior.
- Agreement on the internal payload formats with the relevant modules.
- Review and approval of this document.

**Current Status:** Proposed — Pending Team Approval.
