mod protocol;
mod crypto;
mod transport;
mod secure_frame;
mod session_gate;
mod approved_channel;
mod outbound_connection;
mod handshake_verifier;
mod verified_session;
mod session_transcript;
mod handshake_replay;
mod session_assembly;
mod pairing_registry;
mod wire_handshake;
#[cfg(test)]
mod loopback_integration;
mod connection_demo;
mod remote_input;

use connection_demo::Action;

fn main() -> std::process::ExitCode {
    let args: Vec<_> = std::env::args().skip(1).collect();
    let result = match args.as_slice() {
        [command, address] if command == "listen" => {
            address.parse().map_err(std::io::Error::other).and_then(connection_demo::run)
        }
        [command, url] if command == "webrtc-create" => connection_demo::run_webrtc(url, true, Action::Check),
        [command, url] if command == "webrtc-join" => connection_demo::run_webrtc(url, false, Action::Check),
        [command, url] if command == "chat-create" => connection_demo::run_webrtc(url, true, Action::Chat),
        [command, url] if command == "chat-join" => connection_demo::run_webrtc(url, false, Action::Chat),
        [command, url] if command == "file-create" => connection_demo::run_webrtc(url, true, Action::ReceiveFile),
        [command, url] if command == "file-join" => connection_demo::run_webrtc(url, false, Action::ReceiveFile),
        [command, url] if command == "location-create" => connection_demo::run_webrtc(url, true, Action::ReceiveLocation),
        [command, url] if command == "location-join" => connection_demo::run_webrtc(url, false, Action::ReceiveLocation),
        [command, url] if command == "send-create" => connection_demo::run_webrtc(url, true, Action::SendFile),
        [command, url] if command == "send-join" => connection_demo::run_webrtc(url, false, Action::SendFile),
        [command, url] if command == "assist-create" => connection_demo::run_webrtc(url, true, Action::ShareScreen),
        [command, url] if command == "assist-join" => connection_demo::run_webrtc(url, false, Action::ShareScreen),
        [command, url] if command == "control-create" => connection_demo::run_webrtc(url, true, Action::ControlScreen),
        [command, url] if command == "control-join" => connection_demo::run_webrtc(url, false, Action::ControlScreen),
        [command, url] if command == "webrtc-invite" => connection_demo::run_quick_room(url, Action::Check),
        [command, url] if command == "chat-invite" => connection_demo::run_quick_room(url, Action::Chat),
        [command, url] if command == "file-invite" => connection_demo::run_quick_room(url, Action::ReceiveFile),
        [command, url] if command == "send-invite" => connection_demo::run_quick_room(url, Action::SendFile),
        [command, url] if command == "location-invite" => connection_demo::run_quick_room(url, Action::ReceiveLocation),
        [command, url] if command == "assist-invite" => connection_demo::run_quick_room(url, Action::ShareScreen),
        [command, url] if command == "control-invite" => connection_demo::run_quick_room(url, Action::ControlScreen),
        _ => {
            println!("Usage: nexalink-windows-agent listen <local-ip:port>");
            println!("       nexalink-windows-agent webrtc-create <https-signaling-url>");
            println!("       nexalink-windows-agent webrtc-join <https-signaling-url>");
            println!("       nexalink-windows-agent chat-create|chat-join <https-signaling-url>");
            println!("       nexalink-windows-agent file-create|file-join <https-signaling-url>");
            println!("       nexalink-windows-agent location-create|location-join <https-signaling-url>");
            println!("       nexalink-windows-agent send-create|send-join <https-signaling-url>");
            println!("       nexalink-windows-agent assist-create|assist-join <https-signaling-url>");
            println!("       nexalink-windows-agent control-create|control-join <https-signaling-url>");
            println!("       Replace -create with -invite to create a one-session invite.");
            return if args.is_empty() { std::process::ExitCode::SUCCESS } else { std::process::ExitCode::FAILURE };
        }
    };
    match result {
        Ok(()) => std::process::ExitCode::SUCCESS,
        Err(error) => {
            eprintln!("Session failed: {error}");
            std::process::ExitCode::FAILURE
        }
    }
}
