# NexaLink

NexaLink is a peer-to-peer connectivity prototype for **Android and Windows**. It brings encrypted chat, file transfer, screen sharing, remote assistance, and opt-in location sharing together around verified device pairing and explicit session approval.

## Try the development preview

The default branch contains the Android navigation shell and the core pairing and encrypted-session protocol. The [latest preview branch](https://github.com/chamika1/Nexalink/tree/codex/animated-android-ui) contains the Android app, Windows companion, and WebRTC rendezvous service. Its [Android and Windows setup guide](https://github.com/chamika1/Nexalink/tree/codex/animated-android-ui/desktop#webrtc-companion-preview) covers pairing, room setup, and debug builds.

## Features in the preview

| Feature | What you can try |
| --- | --- |
| Encrypted peer-to-peer chat | Exchange messages and replies between Android and Windows during an approved session. |
| Android–Windows file transfer | Send selected files in either direction. The preview limit is 8 MiB per file. |
| Android screen sharing | Share a short screen preview with a paired Android device after approving capture. |
| Windows remote assistance | View the primary Windows screen from Android. Mouse clicks and keyboard input require separate Windows approval and can be revoked locally. |
| Approximate location sharing | Share one location fix or start a short, foreground live location session between paired Android devices. |
| Direct WebRTC connections | Create or join a room using HTTPS signaling and try a direct connection across networks. |

Full testing across separate networks on physical Android and Windows devices is pending. The builds are development previews.

## Do both devices need the same Wi-Fi?

NexaLink's WebRTC preview is designed to connect devices on different networks. Both peers use a reachable HTTPS rendezvous service for connection setup. Chat, file, location, and screen data travel over the authenticated peer connection. In the direct-only preview, a restrictive NAT or firewall can prevent a connection.

## Project structure

- [Android app](android/) uses Kotlin, Jetpack Compose, and Android Keystore.
- [Windows companion](desktop/) uses Rust.
- [Protocol specifications](protocol/) cover pairing, identity verification, encryption, and session framing.
- [Architecture](docs/architecture.md) explains the trust model and platform constraints.

## Privacy and consent

- Devices pin peer identities after user verification.
- Sensitive actions require approval for the current session. Location sharing is off by default.
- Users can end sharing or revoke remote input during a session.
- The project is designed around user-visible, consent-based sessions.
