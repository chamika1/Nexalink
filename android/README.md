# Android client

The Kotlin and Jetpack Compose app opens to Devices, Chat and Location. Build and install the debug APK using the [Android build guide](../docs/android-build.md).

## Pair two Android devices

1. Open **Devices → Pair a device** on both devices. Generate and copy each invitation, then exchange the invitation strings.
2. Paste and inspect the other device’s invitation. Compare each full fingerprint with the one displayed on the originating device in person or over a trusted channel. Check the confirmation box on each device when the fingerprints match.
3. On one device, choose **Create and copy challenge** and send it to the other device. On that device, paste it under **Challenge from peer**, choose **Sign and copy response**, and send the response back.
4. On the first device, paste the signed response and choose **Verify response and save device** within two minutes of creating the challenge. Repeat in the opposite direction so both devices save the verified peer.
5. Open **Back to devices** to see saved devices. To revoke a saved identity, choose **Remove device** and confirm.

Invitation QR codes can be displayed. Exchange text for this workflow. Each device stores its own trust registry.

## Check a Windows connection

Use **Devices → Check local connection** for the verified Windows peer once its foreground listener is ready. Follow the [Windows walkthrough](../desktop/README.md#check-a-connection-from-android) to exchange invitations, compare the session code, and run the encrypted check.


## Check a Windows connection over the internet

After pairing, choose **Check internet connection** and enter the same HTTPS signaling service URL as the Windows peer. Create a room or join with the other device's private room code. Compare the session codes and approve the encrypted check. See the [Windows WebRTC walkthrough](../desktop/README.md#webrtc-companion-preview) for the companion commands.

## Chat over WebRTC

Open **Chat**, choose a verified Windows device, write your message, and enter the same HTTPS signaling URL as the companion. Create or join a room started with the companion's `chat-create` or `chat-join` command. Compare the codes before sending. After each reply, send another message or end the chat. The session lasts up to one minute.

## Send a file to Windows

Choose **Send file** on the verified device and select a file up to 8 MiB. Start the corresponding [file session on Windows](../desktop/README.md#receive-a-file-from-android), then compare the session codes and approve the transfer on both devices.

## Share approximate location once

Open **Location**, choose a verified Windows device, and grant approximate location permission if prompted. Start a matching location session on Windows and compare the session codes. Tap **Codes match. Share once** to get and send one approximate location fix. Enable location services if Android cannot get a fix.

## Receive a file from Windows

On Android 10 or newer, choose **Receive file** for the verified Windows device and enter a name for the file in Downloads. Start a matching Windows `send-create` or `send-join` session. After comparing codes and approving on both devices, Android publishes the file to Downloads when the transfer completes. The 8 MiB limit applies in both directions.

## Share approximate location with a paired Android phone

Pair the two phones in both directions. In **Location**, one phone chooses **Share once with Android** and the other chooses **Receive from Android**. Either phone can create the WebRTC room, and the other joins with its code. After comparing session codes, approve on both phones. The sharing device takes one approximate fix and the receiving device displays the coordinates for that session.

## Share a screen with another Android phone

Pair both phones. Open the verified peer under **Devices**, choose **Share screen with Android** on one phone and **View Android screen** on the other, then create or join an internet room. Both people compare and approve the session code. The sharing phone also approves the Android system screen-capture prompt.

The viewer receives a low-resolution encrypted preview for up to 25 seconds after the first frame. Leave the screen or use **Stop sharing** or **Stop viewing** to end the preview. Android's screen-capture controls also stop capture. The viewer receives screen images with no input-control capability.

## View the Windows companion screen

In **Devices**, select **View Windows screen** for the verified PC. Create or join the room using the matching [Windows assistance commands](../desktop/README.md#view-a-windows-screen-from-android). Both users must approve. Android displays a short read-only Windows screen preview.

## Share live approximate location

On paired Android phones, choose **Share live with Android** on the sender and **Receive live location** on the receiver. Approve the same session code on both phones. The receiving phone requests an update about every five seconds, plus any time needed to get a location fix. Sharing ends in under five minutes, when either user presses **Stop location session**, or when either app leaves the foreground. Start a new session to share again.

## Control a Windows screen

Use **Control Windows** for the verified PC. After both people approve the session code, wait for the Windows operator to explicitly enable input. Tap the preview to left-click, use the arrow, Backspace, Tab and Enter buttons, or send text. Select **End control** to stop. The short screen-view limit also applies to control.

## Join using a Windows invite

Ask the intended Windows user to create a **Quick invite**, then open **Devices → Join with invite code**. Paste the full code, review the requested action, and connect. Compare the displayed session code with Windows before approving. The invite includes the network setup information and expires with the room.
