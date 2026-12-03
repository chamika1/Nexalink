use crate::{handshake_replay::HandshakeReplayGuard, wire_handshake};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use p256::ecdsa::{signature::Signer, Signature, SigningKey, VerifyingKey};
use p256::pkcs8::{DecodePublicKey, EncodePublicKey};
use rand_core::OsRng;
use sha2::{Digest, Sha256};
use std::io::{self, BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::net::{SocketAddr, TcpListener};
use std::time::Duration;
use std::process::{Child, ChildStdin, ChildStdout, Command, Stdio};

fn gui_mode() -> bool {
    std::env::var_os("NEXALINK_GUI").as_deref() == Some(std::ffi::OsStr::new("1"))
}

fn prompt(label: &str) -> io::Result<String> {
    if gui_mode() {
        println!("NEXALINK_PROMPT\t{}", label.trim_end());
    } else {
        print!("{label}");
    }
    read_answer()
}

fn confirm(label: &str, expected: &str, button: &str) -> io::Result<bool> {
    if gui_mode() {
        println!("NEXALINK_CONFIRM\t{expected}\t{button}\t{}", label.trim_end());
        Ok(read_answer()? == expected)
    } else {
        Ok(prompt(label)? == expected)
    }
}

fn read_answer() -> io::Result<String> {
    io::stdout().flush()?;
    let mut response = String::new();
    if io::stdin().read_line(&mut response)? == 0 {
        return Err(io::Error::new(io::ErrorKind::UnexpectedEof, "input closed"));
    }
    Ok(response.trim().to_owned())
}

fn invalid(message: &'static str) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidInput, message)
}

fn fingerprint(key: &[u8]) -> String {
    Sha256::digest(key).iter().map(|byte| format!("{byte:02X}")).collect::<Vec<_>>().join(":")
}

fn invite_key(invitation: &str) -> io::Result<Vec<u8>> {
    let fields: Vec<_> = invitation.split(':').collect();
    let ["nexalink", "pair", "1", _, encoded] = fields.as_slice() else {
        return Err(invalid("invalid Android invitation"));
    };
    let bytes = URL_SAFE_NO_PAD.decode(encoded).map_err(io::Error::other)?;
    let key = VerifyingKey::from_public_key_der(&bytes).map_err(io::Error::other)?;
    if key.to_public_key_der().map_err(io::Error::other)?.as_bytes() != bytes {
        return Err(invalid("invalid Android identity encoding"));
    }
    Ok(bytes)
}

fn pair_response(identity: &SigningKey, nonce: &str, verifier: &str, signer: &str) -> io::Result<String> {
    let nonce = URL_SAFE_NO_PAD.decode(nonce).map_err(io::Error::other)?;
    if nonce.len() != 32 {
        return Err(invalid("invalid pairing challenge"));
    }
    let mut hash = Sha256::new();
    hash.update(format!("NexaLink manual pairing v1\0{verifier}\0{signer}\0"));
    hash.update(nonce);
    let mut message = b"NexaLink identity proof v1\0".to_vec();
    message.extend_from_slice(&hash.finalize());
    let signature: Signature = identity.sign(&message);
    Ok(URL_SAFE_NO_PAD.encode(signature.to_der().as_bytes()))
}

fn pair() -> io::Result<Option<(SigningKey, Vec<u8>)>> {
    let identity = SigningKey::random(&mut OsRng);
    let spki = identity.verifying_key().to_public_key_der().map_err(io::Error::other)?;
    let local_fingerprint = fingerprint(spki.as_bytes());
    println!("Temporary Windows identity for this run.");
    println!("Invitation: nexalink:pair:1:V2luZG93cw:{}", URL_SAFE_NO_PAD.encode(spki.as_bytes()));
    println!("Windows fingerprint: {local_fingerprint}");

    let peer = invite_key(&prompt("Paste the Android invitation: ")?)?;
    let peer_fingerprint = fingerprint(&peer);
    println!("Android fingerprint: {peer_fingerprint}");
    if !confirm("Compare the full fingerprints on both devices. Type yes to continue: ", "yes", "Fingerprints match")? {
        return Ok(None);
    }
    let challenge = prompt("Paste the challenge from Android: ")?;
    println!("Response: {}", pair_response(&identity, &challenge, &peer_fingerprint, &local_fingerprint)?);
    Ok(Some((identity, peer)))
}

pub fn run(address: SocketAddr) -> io::Result<()> {
    let Some((identity, peer)) = pair()? else { return Ok(()) };
    if !confirm("Save the verified Windows device on Android. Type listen when ready: ", "listen", "Listen")? {
        return Ok(());
    }
    let listener = TcpListener::bind(address)?;
    println!("Waiting for one connection on {}. Press Ctrl+C to stop.", listener.local_addr()?);
    let (mut socket, _) = listener.accept()?;
    drop(listener);
    socket.set_read_timeout(Some(Duration::from_secs(15)))?;
    socket.set_write_timeout(Some(Duration::from_secs(15)))?;
    check_connection(&mut socket, &identity, &peer, false, Action::Check, None, None)
}

#[derive(Clone, Copy)]
pub enum Action { Check, Chat, ReceiveFile, SendFile, ReceiveLocation, ShareScreen, ControlScreen }

impl Action {
    fn invite_mode(self) -> u8 {
        match self {
            Self::Check => 1,
            Self::Chat => 2,
            Self::ReceiveFile => 3,
            Self::SendFile => 4,
            Self::ReceiveLocation => 5,
            Self::ShareScreen => 6,
            Self::ControlScreen => 7,
        }
    }
}

pub fn run_webrtc(url: &str, create: bool, action: Action) -> io::Result<()> {
    run_room(url, create, action, false)
}

pub fn run_quick_room(url: &str, action: Action) -> io::Result<()> {
    run_room(url, true, action, true)
}

fn run_room(url: &str, create: bool, action: Action, quick: bool) -> io::Result<()> {
    if matches!(action, Action::ShareScreen | Action::ControlScreen) && !cfg!(windows) {
        return Err(invalid("screen sharing requires Windows"));
    }
    let (identity, peer) = if quick {
        (SigningKey::random(&mut OsRng), Vec::new())
    } else {
        let Some(paired) = pair()? else { return Ok(()) };
        paired
    };
    let destination = if matches!(action, Action::ReceiveFile) {
        let name = prompt("Save the received file to a new path: ")?;
        if name.is_empty() {
            return Err(invalid("a destination path is required"));
        }
        Some(PathBuf::from(name))
    } else if matches!(action, Action::SendFile) {
        let path = PathBuf::from(prompt("Path of the file to send: ")?);
        let metadata = std::fs::metadata(&path)?;
        if !metadata.is_file() || metadata.len() > MAX_FILE_SIZE as u64 {
            return Err(invalid("choose a regular file up to 8 MiB"));
        }
        Some(path)
    } else {
        None
    };
    let room = if create {
        if !quick && !confirm("Save the verified device on Android. Type create when ready: ", "create", "Create room")? {
            return Ok(());
        }
        None
    } else {
        Some(prompt("Save the verified device on Android, then paste the private room code: ")?)
    };
    let binary = std::env::current_exe()?.with_file_name(if cfg!(windows) {
        "nexalink-rtcbridge.exe"
    } else {
        "nexalink-rtcbridge"
    });
    if quick { println!("Connecting to the signaling service. A sleeping host may take a minute to wake."); }
    let mut child = Command::new(binary)
        .args(["-mode", if create { "create" } else { "join" }, "-url", url])
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(if quick { Stdio::piped() } else { Stdio::inherit() })
        .spawn()?;
    let stdin = child.stdin.take().expect("child stdin was piped");
    let stdout = child.stdout.take().expect("child stdout was piped");
    let mut stream = Bridge { child, stdin, stdout };
    if let Some(room) = room {
        writeln!(stream, "{room}")?;
        stream.flush()?;
    }
    let (peer, mode) = if quick {
        let stderr = stream.child.stderr.take().expect("quick invite uses a piped stderr");
        let mut lines = BufReader::new(stderr);
        let mut line = String::new();
        lines.read_line(&mut line)?;
        let room = line.trim().strip_prefix("Share this private room code with the paired peer: ")
            .ok_or_else(|| invalid("could not create an invitation at the signaling server"))?;
        let (id, token) = room.split_once('.').ok_or_else(|| invalid("invalid room code"))?;
        if [id, token].iter().any(|part| URL_SAFE_NO_PAD.decode(part).map_or(true, |key| key.len() != 32)) {
            return Err(invalid("invalid room code"));
        }
        let public_key = identity.verifying_key().to_public_key_der().map_err(io::Error::other)?;
        let mode = action.invite_mode();
        println!("Invite code: nexalink:invite:1:{mode}:{}:{room}:{}",
            URL_SAFE_NO_PAD.encode(url.as_bytes()), URL_SAFE_NO_PAD.encode(public_key.as_bytes()));
        println!("Share only with the intended person. Compare the session code before approving.");
        io::stdout().flush()?;
        std::thread::spawn(move || { let _ = io::copy(&mut lines, &mut io::stderr()); });

        let mut header = [0; 6];
        stream.read_exact(&mut header)?;
        let length = u16::from_be_bytes([header[4], header[5]]) as usize;
        if &header[..4] != b"NXQ1" || !(1..=512).contains(&length) {
            return Err(invalid("invalid invitation handshake"));
        }
        let mut presented = vec![0; length];
        stream.read_exact(&mut presented)?;
        (presented, Some(mode))
    } else {
        (peer, None)
    };
    check_connection(&mut stream, &identity, &peer, true, action, destination.as_deref(), mode)
}

struct Bridge {
    child: Child,
    stdin: ChildStdin,
    stdout: ChildStdout,
}

impl Read for Bridge {
    fn read(&mut self, data: &mut [u8]) -> io::Result<usize> {
        self.stdout.read(data)
    }
}

impl Write for Bridge {
    fn write(&mut self, data: &[u8]) -> io::Result<usize> {
        self.stdin.write(data)
    }

    fn flush(&mut self) -> io::Result<()> {
        self.stdin.flush()
    }
}

impl Drop for Bridge {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

fn check_connection(
    stream: &mut (impl Read + Write),
    identity: &SigningKey,
    peer: &[u8],
    await_ack: bool,
    action: Action,
    destination: Option<&Path>,
    invite_mode: Option<u8>,
) -> io::Result<()> {
    let mut replay = HandshakeReplayGuard::new(8).map_err(io::Error::other)?;
    let mut channel = wire_handshake::respond_for_mode(stream, identity, peer, &mut replay, invite_mode, |code| {
        let expected = format!("approve {code}");
        let label = match action {
            Action::Check => "connection check",
            Action::Chat => "chat",
            Action::ReceiveFile | Action::SendFile => "file transfer",
            Action::ReceiveLocation => "one-time location sharing",
            Action::ShareScreen | Action::ControlScreen => "viewing your primary Windows screen",
        };
        confirm(
            &format!("Session code {code}. Compare on Android, then type {expected} to approve {label}: "),
            &expected,
            "Approve session",
        ).unwrap_or(false)
    })?;
    if matches!(action, Action::Chat) {
        loop {
            let request = channel.receive(stream)?;
            if request == b"nexalink-chat-end-v1" {
                channel.send(stream, b"nexalink-chat-ended-v1")?;
                break;
            }
            let message = request.strip_prefix(b"nexalink-chat-v1\0")
                .ok_or_else(|| invalid("expected a chat message"))?;
            let message = std::str::from_utf8(message).map_err(io::Error::other)?;
            if message.trim().is_empty() || message.len() > 4096 {
                return Err(invalid("invalid chat message"));
            }
            // Debug formatting escapes terminal control characters.
            println!("Android: {message:?}");
            let reply = prompt("Your reply: ")?;
            if reply.is_empty() || reply.len() > 4096 {
                return Err(invalid("reply must contain 1–4096 UTF-8 bytes"));
            }
            let mut payload = b"nexalink-chat-reply-v1\0".to_vec();
            payload.extend_from_slice(reply.as_bytes());
            channel.send(stream, &payload)?;
            require_receipt(&mut channel, stream)?;
            println!("Encrypted reply delivered. Waiting for Android.");
        }
    } else if matches!(action, Action::SendFile) {
        send_file(&mut channel, stream, destination.ok_or_else(|| invalid("missing upload path"))?)?;
    } else if let Some(destination) = destination {
        receive_file(&mut channel, stream, destination)?;
    } else if matches!(action, Action::ShareScreen | Action::ControlScreen) {
        let input = if matches!(action, Action::ControlScreen) {
            if !confirm("Allow clicks and keyboard input for this session? Type enable input: ", "enable input", "Enable input")? {
                return Err(io::Error::new(io::ErrorKind::PermissionDenied, "remote input declined"));
            }
            let stop = crate::remote_input::StopKey::monitor();
            println!("Remote input enabled. Press F12 locally to revoke it.");
            channel.send(stream, b"nexalink-input-ready-v1")?;
            Some(stop)
        } else {
            None
        };
        println!("Sharing the primary screen. Press Ctrl+C to stop.");
        loop {
            let request = channel.receive(stream)?;
            if let Some(stop) = &input {
                stop.check()?;
                if let Some(payload) = request.strip_prefix(b"nexalink-input-v1\0") {
                    let event = crate::remote_input::decode(payload)?;
                    stop.check()?;
                    channel.require_approval()?;
                    crate::remote_input::apply(event)?;
                    channel.send(stream, b"nexalink-input-applied-v1")?;
                    continue;
                }
            }
            if request == b"nexalink-screen-end-v1" {
                channel.send(stream, b"nexalink-screen-ended-v1")?;
                break;
            }
            if request != b"nexalink-screen-next-v1" {
                return Err(invalid("invalid screen request"));
            }
            let mut payload = b"nexalink-screen-frame-v1\0".to_vec();
            payload.extend_from_slice(&capture_primary_screen()?);
            channel.send(stream, &payload)?;
        }
    } else if matches!(action, Action::ReceiveLocation) {
        let message = channel.receive(stream)?;
        let coordinates = message.strip_prefix(b"nexalink-location-v1\0")
            .ok_or_else(|| invalid("expected a location update"))?;
        let (latitude, longitude) = std::str::from_utf8(coordinates).map_err(io::Error::other)?
            .split_once(',').ok_or_else(|| invalid("invalid coordinates"))?;
        let latitude: f64 = latitude.parse().map_err(io::Error::other)?;
        let longitude: f64 = longitude.parse().map_err(io::Error::other)?;
        if !(-90.0..=90.0).contains(&latitude) || !(-180.0..=180.0).contains(&longitude) {
            return Err(invalid("coordinates out of range"));
        }
        println!("Approximate Android location: {latitude:.3}, {longitude:.3}");
        channel.send(stream, b"nexalink-location-received-v1")?;
    } else {
        if channel.receive(stream)? != b"nexalink-connection-check-v1" {
            return Err(invalid("invalid connection check"));
        }
        channel.send(stream, b"nexalink-connection-ok-v1")?;
    }
    if await_ack && !matches!(action, Action::SendFile) {
        require_receipt(&mut channel, stream)?;
    }
    channel.close();
    println!("{}", match action {
        Action::Check => "Encrypted connection check passed.",
        Action::Chat => "Encrypted chat ended.",
        Action::ReceiveFile | Action::SendFile => "Encrypted file transfer complete.",
        Action::ReceiveLocation => "Location session ended.",
        Action::ShareScreen | Action::ControlScreen => "Screen sharing ended.",
    });
    Ok(())
}

fn require_receipt(
    channel: &mut crate::approved_channel::ApprovedChannel,
    stream: &mut impl Read,
) -> io::Result<()> {
    if channel.receive(stream)? != b"nexalink-connection-received-v1" {
        return Err(invalid("invalid acknowledgement"));
    }
    Ok(())
}

const MAX_FILE_SIZE: usize = 8 * 1024 * 1024;

fn receive_file(
    channel: &mut crate::approved_channel::ApprovedChannel,
    stream: &mut (impl Read + Write),
    destination: &Path,
) -> io::Result<()> {
    if channel.receive(stream)? != b"nexalink-file-v1" {
        return Err(invalid("expected a file transfer"));
    }
    // Stage in the destination directory, then publish without overwriting.
    // The sender never controls a filesystem path.
    let parent = destination.parent().ok_or_else(|| invalid("invalid destination path"))?;
    let name = format!(".nexalink-{}.part", rand_core::RngCore::next_u64(&mut OsRng));
    let temporary = parent.join(name);
    let mut file = std::fs::OpenOptions::new().write(true).create_new(true).open(&temporary)?;
    let transfer = (|| -> io::Result<()> {
        let mut written = 0;
        loop {
            let data = channel.receive(stream)?;
            if data == b"nexalink-file-end-v1" {
                break;
            }
            let chunk = data.strip_prefix(b"\x01").ok_or_else(|| invalid("invalid file chunk"))?;
            written += chunk.len();
            if chunk.is_empty() || chunk.len() > 32 * 1024 || written > MAX_FILE_SIZE {
                return Err(invalid("file exceeds transfer limits"));
            }
            file.write_all(chunk)?;
            channel.send(stream, b"nexalink-file-chunk-ok-v1")?;
        }
        file.sync_all()?;
        std::fs::hard_link(&temporary, destination)?;
        Ok(())
    })();
    drop(file);
    let cleanup = std::fs::remove_file(&temporary);
    transfer?;
    cleanup?;
    channel.send(stream, b"nexalink-file-saved-v1")
}

fn send_file(
    channel: &mut crate::approved_channel::ApprovedChannel,
    stream: &mut (impl Read + Write),
    source: &Path,
) -> io::Result<()> {
    if channel.receive(stream)? != b"nexalink-file-ready-v1" {
        return Err(invalid("receiver did not approve the file transfer"));
    }
    let mut file = std::fs::File::open(source)?;
    if !file.metadata()?.is_file() {
        return Err(invalid("choose a regular file"));
    }
    channel.send(stream, b"nexalink-file-v1")?;
    let mut buffer = vec![0; 1 + 32 * 1024];
    buffer[0] = 1;
    let mut total = 0;
    loop {
        let count = file.read(&mut buffer[1..])?;
        if count == 0 {
            break;
        }
        total += count;
        if total > MAX_FILE_SIZE {
            return Err(invalid("file exceeds 8 MiB"));
        }
        channel.send(stream, &buffer[..count + 1])?;
        if channel.receive(stream)? != b"nexalink-file-chunk-ok-v1" {
            return Err(invalid("invalid file chunk acknowledgement"));
        }
    }
    channel.send(stream, b"nexalink-file-end-v1")?;
    if channel.receive(stream)? != b"nexalink-file-saved-v1" {
        return Err(invalid("receiver did not save the file"));
    }
    Ok(())
}

#[cfg(windows)]
fn capture_primary_screen() -> io::Result<Vec<u8>> {
    // The script is fixed. Only locally approved frame requests reach this code.
    const SCRIPT: &str = r#"
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
$bounds = [Windows.Forms.Screen]::PrimaryScreen.Bounds
$scale = [Math]::Min(1, 320.0 / [Math]::Max($bounds.Width, $bounds.Height))
$width = [Math]::Max(1, [int]($bounds.Width * $scale))
$height = [Math]::Max(1, [int]($bounds.Height * $scale))
$original = [Drawing.Bitmap]::new($bounds.Width, $bounds.Height)
$graphics = [Drawing.Graphics]::FromImage($original)
try {
    $graphics.CopyFromScreen($bounds.Location, [Drawing.Point]::Empty, $bounds.Size)
    $scaled = [Drawing.Bitmap]::new($original, $width, $height)
    try {
        $buffer = [IO.MemoryStream]::new()
        try {
            $scaled.Save($buffer, [Drawing.Imaging.ImageFormat]::Jpeg)
            $buffer.WriteTo([Console]::OpenStandardOutput())
        } finally { $buffer.Dispose() }
    } finally { $scaled.Dispose() }
} finally { $graphics.Dispose(); $original.Dispose() }
"#;
    let shell = PathBuf::from(std::env::var_os("SystemRoot").ok_or_else(|| invalid("Windows path unavailable"))?)
        .join("System32").join("WindowsPowerShell").join("v1.0").join("powershell.exe");
    let output = Command::new(shell)
        .args(["-NoProfile", "-NonInteractive", "-Command", SCRIPT])
        .output()?;
    if !output.status.success() || !(1..=47_000).contains(&output.stdout.len()) {
        return Err(io::Error::other("could not capture the primary Windows screen"));
    }
    Ok(output.stdout)
}

#[cfg(not(windows))]
fn capture_primary_screen() -> io::Result<Vec<u8>> {
    Err(invalid("screen sharing requires Windows"))
}
