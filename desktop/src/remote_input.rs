//! Bounded desktop input for a locally approved interactive session.
use std::io;

pub enum Input {
    Click { x: u16, y: u16 },
    Key(u16),
    Text(Vec<u16>),
}

pub fn decode(payload: &[u8]) -> io::Result<Input> {
    let invalid = || io::Error::new(io::ErrorKind::InvalidData, "invalid remote input");
    match payload {
        [1, a, b, c, d] => {
            let x = u16::from_be_bytes([*a, *b]);
            let y = u16::from_be_bytes([*c, *d]);
            if x > 10_000 || y > 10_000 {
                return Err(invalid());
            }
            Ok(Input::Click { x, y })
        }
        [2, key] => {
            let code = match key {
                1 => 0x08, // Backspace
                2 => 0x09, // Tab
                3 => 0x0D, // Enter
                4 => 0x25, // Left
                5 => 0x26, // Up
                6 => 0x27, // Right
                7 => 0x28, // Down
                _ => return Err(invalid()),
            };
            Ok(Input::Key(code))
        }
        [3, rest @ ..] if (1..=128).contains(&rest.len()) => {
            let text = std::str::from_utf8(rest).map_err(|_| invalid())?;
            if text.chars().any(char::is_control) {
                return Err(invalid());
            }
            Ok(Input::Text(text.encode_utf16().collect()))
        }
        _ => Err(invalid()),
    }
}

#[cfg(windows)]
pub fn apply(input: Input) -> io::Result<()> {
    use std::mem::size_of;
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::*;
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        GetSystemMetrics, SetCursorPos, SM_CXSCREEN, SM_CYSCREEN,
    };

    fn mouse(flags: u32) -> INPUT {
        INPUT {
            r#type: INPUT_MOUSE,
            Anonymous: INPUT_0 { mi: MOUSEINPUT {
                dx: 0, dy: 0, mouseData: 0, dwFlags: flags, time: 0, dwExtraInfo: 0,
            }},
        }
    }

    fn keyboard(key: u16, scan: u16, flags: u32) -> [INPUT; 2] {
        [flags, flags | KEYEVENTF_KEYUP].map(|dw_flags| INPUT {
            r#type: INPUT_KEYBOARD,
            Anonymous: INPUT_0 { ki: KEYBDINPUT {
                wVk: key, wScan: scan, dwFlags: dw_flags, time: 0, dwExtraInfo: 0,
            }},
        })
    }

    let events = match input {
        Input::Click { x, y } => {
            let width = unsafe { GetSystemMetrics(SM_CXSCREEN) };
            let height = unsafe { GetSystemMetrics(SM_CYSCREEN) };
            if width <= 0 || height <= 0 {
                return Err(io::Error::other("primary screen unavailable"));
            }
            let position = |value, extent| (i32::from(value) * (extent - 1)) / 10_000;
            if unsafe { SetCursorPos(position(x, width), position(y, height)) } == 0 {
                return Err(io::Error::last_os_error());
            }
            vec![mouse(MOUSEEVENTF_LEFTDOWN), mouse(MOUSEEVENTF_LEFTUP)]
        }
        Input::Key(code) => {
            let flags = if (0x25..=0x28).contains(&code) { KEYEVENTF_EXTENDEDKEY } else { 0 };
            keyboard(code, 0, flags).to_vec()
        }
        Input::Text(text) => text.into_iter()
            .flat_map(|unit| keyboard(0, unit, KEYEVENTF_UNICODE)).collect(),
    };
    let sent = unsafe { SendInput(events.len() as u32, events.as_ptr(), size_of::<INPUT>() as i32) };
    if sent != events.len() as u32 {
        return Err(io::Error::other("Windows did not accept all input events"));
    }
    Ok(())
}

#[cfg(not(windows))]
pub fn apply(_input: Input) -> io::Result<()> {
    Err(io::Error::new(io::ErrorKind::Unsupported, "remote input requires Windows"))
}

pub struct StopKey(std::sync::Arc<std::sync::atomic::AtomicBool>);

impl StopKey {
    pub fn monitor() -> Self {
        let active = std::sync::Arc::new(std::sync::atomic::AtomicBool::new(true));
        #[cfg(windows)]
        {
            use std::sync::atomic::Ordering;
            use windows_sys::Win32::UI::Input::KeyboardAndMouse::{GetAsyncKeyState, VK_F12};
            let running = active.clone();
            std::thread::spawn(move || {
                while running.load(Ordering::Acquire) {
                    if unsafe { GetAsyncKeyState(i32::from(VK_F12)) } < 0 {
                        running.store(false, Ordering::Release);
                        break;
                    }
                    std::thread::sleep(std::time::Duration::from_millis(20));
                }
            });
        }
        Self(active)
    }

    pub fn check(&self) -> io::Result<()> {
        if self.0.load(std::sync::atomic::Ordering::Acquire) {
            Ok(())
        } else {
            Err(io::Error::new(io::ErrorKind::PermissionDenied, "Windows operator stopped remote input"))
        }
    }
}

impl Drop for StopKey {
    fn drop(&mut self) {
        self.0.store(false, std::sync::atomic::Ordering::Release);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn permits_only_bounded_clicks_and_known_keys() {
        assert!(matches!(decode(&[1, 0x27, 0x10, 0, 0]), Ok(Input::Click { x: 10_000, y: 0 })));
        assert!(matches!(decode(&[2, 3]), Ok(Input::Key(0x0D))));
        for bad in [&[1, 0x27, 0x11, 0, 0][..], &[1, 0, 0], &[2, 12], &[2, 3, 0]] {
            assert!(decode(bad).is_err());
        }
    }

    #[test]
    fn accepts_printable_unicode_and_rejects_control_text() {
        let mut text = vec![3];
        text.extend("Sinhala සි".as_bytes());
        assert!(matches!(decode(&text), Ok(Input::Text(units)) if units == "Sinhala සි".encode_utf16().collect::<Vec<_>>()));
        assert!(decode(b"\x03line\n").is_err());
        assert!(decode(&[3, 0xff]).is_err());
        let mut oversized = vec![b'x'; 130];
        oversized[0] = 3;
        assert!(decode(&oversized).is_err());
    }
}
