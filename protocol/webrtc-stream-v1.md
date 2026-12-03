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

### Windows-to-Android file transfer

The Android receiver sends encrypted `nexalink-file-ready-v1` after approval and preparing a pending Downloads entry. Windows then sends the same header, chunks and end marker as in the other direction. Android publishes the entry only after all chunks arrive and sends `nexalink-file-saved-v1` as the final frame. The file name is chosen locally by the Android user.

### Android-to-Android location

The receiving phone acts as the application handshake responder regardless of which phone created the WebRTC room. After explicit approval, it sends encrypted `nexalink-location-ready-v1`. The sharing phone waits for that readiness message before retrieving a location fix, then uses the same coordinate payload and receipts used for Windows.

## Android screen preview

The sharing phone initiates the app handshake. After both sides approve, the viewer requests each frame with encrypted `nexalink-screen-next-v1`. The sharing phone asks for Android MediaProjection consent before capturing any frame. It responds with the encrypted UTF-8 prefix `nexalink-screen-frame-v1`, a NUL byte and a JPEG no larger than 47,000 bytes, with a maximum dimension of 320 pixels.

The viewer ends with `nexalink-screen-end-v1`; the sharing phone returns `nexalink-screen-ended-v1` and expects a receipt. The view lasts at most 25 seconds after the first frame, within the existing 60-second approval grant. Malformed frames, capture stop, or transport closure end the session.

The Windows assistance preview uses the same screen frames. Android initiates the app handshake and requests frames, and the Windows companion acts as responder and screen source. Windows captures its primary screen only after explicit approval in its terminal.

## Live Android location

Both paired phones approve a foreground location session with a five-minute local grant. The receiver sends encrypted `nexalink-location-next-v1` for each approximate fix. It waits for the fix, displays it, and waits about five seconds before requesting the next. Either operator can stop. The receiver uses `nexalink-location-stop-v1`; the sender uses `nexalink-location-ended-v1`, with the standard receipt. Leaving the foreground signals a stop.

## Windows remote input

Windows requests explicit input approval after screen approval in control mode. It sends encrypted `nexalink-input-ready-v1` after local approval. The Android operator can then send `nexalink-input-v1`, NUL and one bounded binary event. Event type 1 carries two big-endian u16 primary-monitor coordinates scaled from 0 to 10,000. Event type 2 carries one key ID from 1 through 7 for Backspace, Tab, Enter, Left, Up, Right or Down. Event type 3 carries 1–128 bytes of printable UTF-8. Windows replies with `nexalink-input-applied-v1` after accepting the event. The Windows operator can revoke input with F12, and Android stops at the screen session limit.

## Quick Windows invitations

A private code has the form `nexalink:invite:1:<mode>:<base64url-https-url>:<room>.<token>:<base64url-windows-spki>`. Room credentials expire after five minutes. The Android initiator sends ASCII `NXQ1`, a two-byte big-endian key length, and its P-256 identity SPKI, then begins the regular handshake. In this mode, the first byte of its authenticated nonce is the action ID, from 1 through 7 in order for check, chat, send to Windows, receive from Windows, location, screen view, and control. Windows accepts only the configured ID.

Android checks the Windows signature against the session pin from the invite. Windows verifies the Android candidate's signature and requires the operator to compare the derived session code with the intended Android user before approving. These identities stay scoped to the current session. The HTTPS rendezvous service exchanges WebRTC signaling only.
