mod app;
mod config;
mod db;
mod gotohp;
mod icons;
mod media;
mod thumbs;
mod worker;

use app::GoogleUnlimitedApp;
use eframe::egui;
use std::io::Write;

fn install_crash_logger() {
    let default_hook = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        if let Ok(mut f) = std::fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open("gu_crash.log")
        {
            let _ = writeln!(f, "--- PANIC ---\n{info}\n");
        }
        default_hook(info);
    }));
}

fn main() -> eframe::Result<()> {
    install_crash_logger();

    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_title("Google Photos")
            .with_inner_size([1280.0, 760.0])
            .with_min_inner_size([920.0, 580.0]),
        // Prevent Wayland/Hyprland eglSwapBuffers deadlock on hidden workspaces
        // (wl_surface.frame callbacks stop when a workspace is not visible).
        vsync: false,
        ..Default::default()
    };

    eframe::run_native(
        "Google Photos",
        options,
        Box::new(|cc| Ok(Box::new(GoogleUnlimitedApp::new(cc)))),
    )
}
