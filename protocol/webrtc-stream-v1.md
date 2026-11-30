# WebRTC stream v1

Peers exchange complete, non-trickle SDP descriptions through the [HTTPS rendezvous service](../rendezvous/README.md). The SDP is a WebRTC session description JSON object with a `type` of `offer` or `answer` and an `sdp` string. The private invitation combines the room ID and responder token with a period.

The offerer creates an ordered, reliable WebRTC data channel labeled `nexalink-stream-v1`. Each binary data-channel message contains at most 16 KiB. The receiver reads the concatenated bytes as a stream, so message boundaries carry no meaning. STUN is available for direct ICE candidate discovery.

The [NexaLink handshake](session-v1.md) runs on the byte stream. The ICE offerer and application handshake initiator are independent roles. The current desktop companion implements the application responder. The peers authenticate pinned identities and compare the session code before exchanging encrypted data.

For the connection check, the initiator sends the encrypted UTF-8 string `nexalink-connection-check-v1`. The responder replies with `nexalink-connection-ok-v1` and waits for `nexalink-connection-received-v1` before closing the channel.

## Chat exchange

Each side chooses chat locally before approving the session. After approval, the app initiator sends an encrypted `nexalink-chat-v1` prefix, a NUL byte, and a nonblank UTF-8 message of at most 4,096 bytes. The responder returns an encrypted `nexalink-chat-reply-v1` prefix, a NUL byte, and a reply with the same bounds. The initiator sends `nexalink-connection-received-v1` after validating the reply. The initiator can send another message or send `nexalink-chat-end-v1`. The responder answers the close request with `nexalink-chat-ended-v1` and waits for a receipt before closing. The peers enforce a one-minute local approval window.

## File transfer

The app initiator sends encrypted `nexalink-file-v1` after both sides approve file transfer. Each subsequent chunk starts with byte `0x01` and carries up to 32 KiB of file data. The responder sends `nexalink-file-chunk-ok-v1` after staging each chunk. The initiator sends `nexalink-file-end-v1` at EOF. The responder returns `nexalink-file-saved-v1` once it publishes the file at a path chosen locally, then waits for `nexalink-connection-received-v1`. The maximum is 8 MiB. Successful publication leaves any existing destination intact.

## One-time location sharing

After approving location sharing, the app initiator sends encrypted UTF-8 `nexalink-location-v1`, a NUL byte, and comma-separated latitude and longitude rounded to three decimal places. The responder validates the coordinate ranges, displays the result locally and sends `nexalink-location-received-v1`. The initiator returns `nexalink-connection-received-v1` before the session closes. Each share requires a new approval.
