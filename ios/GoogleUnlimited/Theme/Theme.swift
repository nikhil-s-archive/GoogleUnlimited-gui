import SwiftUI

/// Solid Google Photos Dark Mode palette — matches Android `Theme.kt` and desktop Rust GUI 1:1.
enum GPTheme {
    static let bgChrome       = Color(hex: 0x131314)
    static let bgSurface      = Color(hex: 0x1B1C1D)
    static let bgSearch       = Color(hex: 0x282A2C)
    static let bgCard         = Color(hex: 0x242628)
    static let bgControl      = Color(hex: 0x303236)
    static let bgControlHover = Color(hex: 0x40444A)
    static let bgNavActive    = Color(hex: 0x004A77)
    static let bgBadge        = Color(hex: 0x141518)
    static let borderSubtle   = Color(hex: 0x383A3E)
    static let borderOutline  = Color(hex: 0x70757A)

    static let textPrimary    = Color(hex: 0xE8EAED)
    static let textSecondary  = Color(hex: 0xC4C7C5)
    static let textMuted      = Color(hex: 0x9AA0A6)
    static let textNavActive  = Color(hex: 0xC2E7FF)

    static let accentBlue      = Color(hex: 0xA8C7FA)
    static let accentBlueSolid = Color(hex: 0x0B57D0)
    static let accentGreenBg   = Color(hex: 0x163A24)
    static let accentGreen     = Color(hex: 0x81C995)
    static let accentAmberBg   = Color(hex: 0x403010)
    static let accentAmber     = Color(hex: 0xFDD663)
    static let accentRedBg     = Color(hex: 0x481C1C)
    static let accentRed       = Color(hex: 0xF28B82)
}

extension Color {
    init(hex: UInt32, opacity: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: opacity)
    }
}
