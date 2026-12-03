# Windows companion

The Rust companion can accept one foreground, authenticated connection and return an encrypted connection-check response.

## Check a connection from Android

1. Build the Windows companion with `cargo build --release` from this directory. In PowerShell, run `./target/release/nexalink-windows-agent.exe listen 192.168.1.20:4242`, using the PC's own reachable IPv4 address. Use a trusted network and allow the executable through the Windows firewall on that network if prompted.
2. On Android, open **Devices → Pair a device**, generate an invitation, and paste it into the Windows terminal. Paste the Windows invitation into Android and inspect it. Compare both full fingerprints before confirming them on both devices.
3. On Android, create a challenge and paste it into the terminal. Paste the terminal's signed response into Android and save the verified Windows device. Type `listen` in the terminal.
4. On Android, go back to the device list, choose **Check connection** for the Windows device, and enter the PC IP address and port. Compare both displayed session codes. Type the approval shown in the terminal, then tap **Codes match. Approve check** on Android within 15 seconds.
5. Both devices report whether the encrypted check passed. The companion exits after the attempt.

Keep the terminal open throughout pairing and checking. Each companion run creates a fresh temporary Windows identity, so a restart requires pairing again. Both devices need a route to each other. A local network or a configured VPN can supply that route. The companion does not provide NAT traversal or a relay.

## WebRTC companion preview

Keep `nexalink-rtcbridge.exe` beside `nexalink-windows-agent.exe`. The Windows CI artifact includes both binaries. Use `webrtc-create <https-signaling-url>` to create a room or `webrtc-join <https-signaling-url>` to enter a room created by the other peer. The signaling URL must have a certificate trusted by Windows. Pair the app identity and exchange the private room code before comparing the session code. ICE uses STUN to find a direct route.

On Android, select the paired Windows device, tap **Check internet connection**, and enter the same HTTPS signaling URL. If Windows created the room, paste the private code into Android and tap **Join room**. If Windows is joining, tap **Create room** on Android and paste its code into Windows. Compare the session codes, approve on Windows, and tap **Codes match. Approve check** on Android.

Either device can create the WebRTC room. The desktop responds to the NexaLink identity handshake in both room roles. Deploy the signaling service on your own reachable HTTPS endpoint. The connection uses direct ICE candidates. Testing with a physical Android phone on mobile data and a Windows PC on a separate network is pending.

## Send an encrypted message

Use the same pairing and HTTPS signaling setup as the WebRTC connection check. Start the companion with `chat-create <https-signaling-url>` or `chat-join <https-signaling-url>`. On Android, open **Chat**, select your verified Windows device, enter a message, and create or join the room. After comparing the codes, approve chat in the Windows terminal and tap **Codes match. Send message** on Android.

The terminal displays the received message and prompts for a reply. Enter each reply within 30 seconds. Android displays it and can send another message or end the chat. Messages and replies are limited to 4,096 UTF-8 bytes each. The session lasts up to one minute and closes if Android waits more than 20 seconds to send its next message. The apps keep no chat history after leaving the screen.

## Receive a file from Android

Use `file-create <https-signaling-url>` or `file-join <https-signaling-url>` on Windows. Enter a new destination path on a filesystem that supports hard links, such as NTFS. On Android, open the verified Windows device, choose **Send file**, select a file up to 8 MiB, and create or join the room. Compare the session codes before approving the transfer on both devices. Windows saves to the locally chosen path and leaves existing files intact.

## Receive an approximate location

Start `location-create <https-signaling-url>` or `location-join <https-signaling-url>`. On Android, choose **Location → Share once** for the verified Windows device. After local approval on both sides, the terminal shows one approximate location. Coordinates are rounded to three decimal places on Android before sending.

## Send a file to Android

Start `send-create <https-signaling-url>` or `send-join <https-signaling-url>` and enter the path of the local file to send. On Android 10 or newer, choose **Receive file** for the verified Windows device and enter a local Downloads filename. Compare and approve the session codes. The file limit is 8 MiB.

## View a Windows screen from Android

On Windows, run `assist-create <https-signaling-url>` or `assist-join <https-signaling-url>` from the interactive Windows desktop. In Android Devices, choose **View Windows screen** for the verified peer. Both operators compare and approve the session codes. Windows shares a short, low-resolution preview of its primary monitor using Windows PowerShell and System.Drawing. Stop it with Ctrl+C on Windows or **Stop viewing** on Android. This assistance preview is view-only.

## Allow Windows keyboard and mouse input

Run `control-create <https-signaling-url>` or `control-join <https-signaling-url>` and select **Control Windows** on Android. Compare the codes, approve the screen share, and type `enable input` locally to grant input for the session. The Android user can left-click, send printable text and use the four arrow keys, Backspace, Tab or Enter. Press **F12** on the Windows keyboard at any time to revoke input, or Ctrl+C in the companion terminal to stop the process. Windows may block input to elevated applications or protected desktops.

## Windows desktop app

Download the Windows Actions artifact and extract all three executables into one directory. Double-click `NexaLink.exe`, choose a session and room role, then enter the HTTPS signaling URL. The activity panel shows pairing invitations, fingerprints, codes, replies and transfer updates. Select text in that panel and press Ctrl+C to copy it.

The lower panel prompts for each response. Use **Browse…** to choose a file or destination. Confirm fingerprint and session codes on both devices before clicking the corresponding approval button. Remote control still requires a separate input approval. Use **Stop** to close the companion and its WebRTC bridge, and **F12** on the Windows keyboard to revoke input during remote control.

The interface runs the same companion and uses a temporary Windows identity for each session. The terminal commands above remain available.

## Connect Windows and Android using one invite

1. Open `NexaLink.exe`, select a session and leave the room role on **Quick invite**. Start the session. The creator needs a reachable HTTPS signaling server.
2. Click **Copy invite** and share the full code privately with the intended Android user. The code includes the signaling address, a short-lived room credential, the Windows public key for this session, and the requested action.
3. On Android, open **Devices → Join with invite code**, paste the code, and tap **Continue → Connect to Windows**. Prepare a file or message first if the chosen action requires one.
4. Compare the session codes on both devices before approving. Windows prompts for separate input approval in control mode.

The joining user does not enter a signaling URL or do a separate pairing exchange. The approval only applies to the current session and does not save a trusted device. Either device can be on a different network. The preview currently needs a direct ICE route.

The hosted preview package includes `signaling-url.txt` so the creator can start a session without typing the URL. The file points to the [NexaLink Render service](https://nexalink-rendezvous.onrender.com/healthz). Keep it alongside the three executables when extracting the ZIP. Self-hosted deployments can replace the file or set `NEXALINK_SIGNALING_URL`.

### Preconfigure distributions

Deploy the rendezvous service at a reachable HTTPS URL. If distributing through GitHub Actions, set the repository Actions variable `NEXALINK_SIGNALING_URL` to that URL. The Windows artifact then includes `signaling-url.txt`, which the GUI reads on startup. Distribute it beside the executables so Windows users can start a quick invite without entering server details. The value is public connection information and must contain no credentials.
