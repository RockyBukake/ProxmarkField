const COMMANDS: &[&str] = &[
    "list_usb",
    "open_usb",
    "list_spp",
    "open_spp",
    "scan_spp",
    "share_file",
    "write",
    "close",
    "register_listener",
    "remove_listener",
    "set_keep_screen_on",
];

fn main() {
    tauri_plugin::Builder::new(COMMANDS)
        .android_path("android")
        .try_build()
        .expect("failed to build the transport plugin");
}
