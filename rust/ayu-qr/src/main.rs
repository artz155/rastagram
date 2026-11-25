//! Terminal QR login for Telegram.
//!
//! Prints a scannable QR code for "Link desktop device", polls Telegram until the
//! phone confirms, asks for the 2FA password when the account has one and saves
//! the authorised session as a JSON file. It exists so a session can be linked on
//! a machine without a working phone-code delivery, and it exercises the same
//! `TelegramSession::qr_login` path the Android app will use.
//!
//! ```text
//! cargo run -p ayu-qr -- --session dist\qr-session.json
//! ```
//!
//! Credentials come from `--api-id`/`--api-hash`, then `AYU_API_ID`/`AYU_API_HASH`,
//! then `.gradle-home/gradle.properties` (`ayu.apiId`, `ayu.apiHash`).

use std::fs;
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::thread::sleep;
use std::time::Duration;

use ayu_mtproto::{LoginStep, TelegramConfig, TelegramSession};
use qrcode::{Color, QrCode};

const WHITE_ON_BLACK: &str = "\x1b[48;2;255;255;255m\x1b[38;2;0;0;0m";
const RESET: &str = "\x1b[0m";
const QUIET_ZONE: usize = 2;

fn main() {
    if let Err(error) = run() {
        eprintln!("\nQR login failed: {error}");
    }
    // The console window is started with -NoExit, but pause anyway when the
    // binary is launched by double click so the error does not flash away.
    println!("\nPress Enter to close.");
    let mut line = String::new();
    let _ = io::stdin().read_line(&mut line);
}

fn run() -> Result<(), String> {
    let options = Options::parse()?;
    println!("Connecting to Telegram as API id {}...", options.api_id);
    let config = TelegramConfig::new(options.api_id, options.api_hash.clone(), &options.session);
    let mut session = TelegramSession::connect(config, None).map_err(|error| error.to_string())?;

    if session.is_authorized().map_err(|error| error.to_string())? {
        println!(
            "This session file is already signed in as {}.",
            session.me().unwrap_or("an unknown account")
        );
        if options.probe {
            probe(&mut session);
        }
        return Ok(());
    }

    println!("Session file: {}", options.session.display());
    let mut shown_url = String::new();
    loop {
        let poll = session.qr_login(Vec::new());
        match poll {
            Ok(qr) => {
                if let Some(url) = qr.url {
                    if url != shown_url {
                        draw_qr(&url)?;
                        println!(
                            "Scan this code in Telegram: Settings > Devices > Link Desktop Device"
                        );
                        println!("(link: {url})");
                        if qr.expires_at > 0 {
                            println!("Token expires at Unix time {}.", qr.expires_at);
                        }
                        shown_url = url;
                    }
                }
                match &qr.step {
                    LoginStep::Authorized => {
                        println!(
                            "\nSigned in as {}.",
                            session.me().unwrap_or("an unknown account")
                        );
                        println!("Session saved to {}", options.session.display());
                        return Ok(());
                    }
                    LoginStep::AwaitingPassword { hint } => {
                        ask_password(&mut session, hint.as_deref())?;
                    }
                    _ => {}
                }
            }
            Err(error) => {
                // A short network hiccup should not end the login; the QR code on
                // screen may still be valid.
                eprintln!("poll failed: {error}");
            }
        }
        sleep(Duration::from_secs(2));
    }
}

/// Prints what the linked session can see; used to check the MTProto side
/// without the Android app.
fn probe(session: &mut TelegramSession) {
    match session.fetch_folders() {
        Ok(folders) => {
            println!("folders: {}", folders.len());
            for folder in folders {
                println!(
                    "  id={} title={:?} emoticon={:?} include={} exclude={} pins={}",
                    folder.id,
                    folder.title,
                    folder.emoticon,
                    folder.include_peers.len(),
                    folder.exclude_peers.len(),
                    folder.pinned_peers.len()
                );
            }
        }
        Err(error) => println!("folders failed: {error}"),
    }
    match session.fetch_dialogs(20) {
        Ok(dialogs) => {
            println!("dialogs: {}", dialogs.len());
            for dialog in dialogs.iter().take(5) {
                println!("  {} {:?}", dialog.chat_id, dialog.title);
            }
        }
        Err(error) => println!("dialogs failed: {error}"),
    }
}

fn ask_password(session: &mut TelegramSession, hint: Option<&str>) -> Result<(), String> {
    if let Some(hint) = hint {
        println!("\nTwo-step verification is on (hint: {hint}).");
    } else {
        println!("\nTwo-step verification is on.");
    }
    loop {
        print!("Password: ");
        io::stdout().flush().map_err(|error| error.to_string())?;
        let mut password = String::new();
        io::stdin()
            .read_line(&mut password)
            .map_err(|error| error.to_string())?;
        let password = password.trim();
        if password.is_empty() {
            return Err("empty password".into());
        }
        match session.submit_password(password) {
            Ok(step) => {
                if matches!(step, LoginStep::Authorized) {
                    return Ok(());
                }
                return Err("unexpected login state after the password".into());
            }
            Err(error) => println!("{error}; try again."),
        }
    }
}

/// Draws the QR with half blocks: one terminal cell covers two modules, so the
/// code stays square. White background keeps it scannable on a dark console.
fn draw_qr(url: &str) -> Result<(), String> {
    let code = QrCode::new(url.as_bytes()).map_err(|error| error.to_string())?;
    let width = code.width();
    let colors = code.to_colors();
    let side = width + QUIET_ZONE * 2;

    let dark = |x: usize, y: usize| -> bool {
        if x < QUIET_ZONE || y < QUIET_ZONE || x >= width + QUIET_ZONE || y >= width + QUIET_ZONE {
            return false;
        }
        colors[(y - QUIET_ZONE) * width + (x - QUIET_ZONE)] == Color::Dark
    };

    // Clear the screen so a refreshed token replaces the old code.
    print!("\x1b[2J\x1b[H\x1b]0;AyuRust QR login\x07");
    let mut y = 0;
    while y < side {
        print!("{WHITE_ON_BLACK}");
        for x in 0..side {
            let top = dark(x, y);
            let bottom = y + 1 < side && dark(x, y + 1);
            let glyph = match (top, bottom) {
                (false, false) => ' ',
                (true, false) => '▀',
                (false, true) => '▄',
                (true, true) => '█',
            };
            print!("{glyph}");
        }
        println!("{RESET}");
        y += 2;
    }
    io::stdout().flush().map_err(|error| error.to_string())?;
    Ok(())
}

struct Options {
    api_id: i32,
    api_hash: String,
    session: PathBuf,
    probe: bool,
}

impl Options {
    fn parse() -> Result<Self, String> {
        let mut api_id = None;
        let mut api_hash = None;
        let mut session = None;
        let mut probe = false;
        let mut args = std::env::args().skip(1);
        while let Some(argument) = args.next() {
            let mut take = |name: &str| args.next().ok_or_else(|| format!("{name} needs a value"));
            match argument.as_str() {
                "--api-id" => {
                    let value = take("--api-id")?;
                    api_id = Some(
                        value
                            .parse::<i32>()
                            .map_err(|_| format!("--api-id is not a number: {value}"))?,
                    );
                }
                "--api-hash" => api_hash = Some(take("--api-hash")?),
                "--session" => session = Some(PathBuf::from(take("--session")?)),
                "--probe" => probe = true,
                "--help" | "-h" => {
                    println!(
                        "Usage: ayu-qr [--api-id N] [--api-hash HEX] [--session PATH]\n\
                         Falls back to AYU_API_ID / AYU_API_HASH and to\n\
                         .gradle-home/gradle.properties (ayu.apiId, ayu.apiHash)."
                    );
                    std::process::exit(0);
                }
                other => return Err(format!("unknown argument: {other}")),
            }
        }

        let (file_id, file_hash) = credentials_from_gradle();
        let api_id = api_id
            .or_else(|| {
                std::env::var("AYU_API_ID")
                    .ok()
                    .and_then(|v| v.parse().ok())
            })
            .or(file_id)
            .ok_or("no api_id: pass --api-id or set AYU_API_ID")?;
        let api_hash = api_hash
            .or_else(|| std::env::var("AYU_API_HASH").ok())
            .or(file_hash)
            .ok_or("no api_hash: pass --api-hash or set AYU_API_HASH")?;

        Ok(Self {
            api_id,
            api_hash,
            session: session.unwrap_or_else(default_session_path),
            probe,
        })
    }
}

fn default_session_path() -> PathBuf {
    repo_root().join("dist").join("qr-session.json")
}

fn repo_root() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .and_then(Path::parent)
        .map(Path::to_path_buf)
        .unwrap_or_else(|| PathBuf::from("."))
}

/// Developer credentials are kept out of git in `.gradle-home/gradle.properties`
/// for the Android build; read the same values so the tool needs no arguments.
fn credentials_from_gradle() -> (Option<i32>, Option<String>) {
    let path = repo_root().join(".gradle-home").join("gradle.properties");
    let Ok(text) = fs::read_to_string(path) else {
        return (None, None);
    };
    let mut id = None;
    let mut hash = None;
    for line in text.lines() {
        let line = line.trim();
        let Some((key, value)) = line.split_once('=') else {
            continue;
        };
        match key.trim() {
            "ayu.apiId" => id = value.trim().parse().ok(),
            "ayu.apiHash" => hash = Some(value.trim().to_string()),
            _ => {}
        }
    }
    (id, hash)
}
