import SwiftUI

/// The foreground and background that identify an activity everywhere it appears.
struct Tone {
    let foreground: Color
    let background: Color

    static let neutral = Tone(foreground: Palette.accent, background: Palette.soft)
    static let feed = Tone(foreground: Palette.feed, background: Palette.feedBg)
    static let diaper = Tone(foreground: Palette.diaper, background: Palette.diaperBg)
    static let sleep = Tone(foreground: Palette.sleep, background: Palette.sleepBg)
    static let pump = Tone(foreground: Palette.pump, background: Palette.pumpBg)
    static let rose = Tone(foreground: Palette.rose, background: Palette.roseBg)
}
