---
name: OpenBabyBuddy
description: A shared care log for day and night.
colors:
  ink: "#173834"
  muted: "#536b67"
  paper: "#fff"
  bg: "#f6f8f5"
  line: "#dbe4df"
  accent: "#0b665a"
  on-accent: "#fff"
  soft: "#e8f3ed"
  focus: "#11826d"
  danger: "#ab3231"
  feed: "#0a675b"
  diaper: "#88521c"
  sleep: "#564a97"
  pump: "#265e8f"
  feed-bg: "#d8f2e7"
  diaper-bg: "#ffedcf"
  sleep-bg: "#ebe7fb"
  pump-bg: "#deedfc"
  rose: "#974562"
  rose-bg: "#fae4ed"
  sky: "#104e4c"
  dark-ink: "#eff4ed"
  dark-muted: "#aabfb7"
  dark-paper: "#182e2c"
  dark-bg: "#0f211f"
  dark-line: "#354e49"
  dark-accent: "#94dfc7"
  dark-on-accent: "#122e29"
  dark-soft: "#243f3b"
  dark-focus: "#f6d793"
  dark-danger: "#ff9c95"
  dark-feed: "#a6e8ca"
  dark-diaper: "#f6d393"
  dark-sleep: "#d4caff"
  dark-pump: "#b8dfff"
  dark-feed-bg: "#21483d"
  dark-diaper-bg: "#493b25"
  dark-sleep-bg: "#36324e"
  dark-pump-bg: "#203e54"
  dark-rose: "#ffc5d7"
  dark-rose-bg: "#4b2e3e"
  dark-sky: "#0d3937"
  white: "#fff"
  delete: "#a33235"
  moon: "#ffda80"
typography:
  display:
    fontFamily: "'Nunito Variable', sans-serif"
    fontSize: "clamp(3.1rem, 5.15vw, 4.8rem)"
    fontWeight: 850
    lineHeight: 1.04
    letterSpacing: "-0.038em"
  headline:
    fontFamily: "'Nunito Variable', sans-serif"
    fontSize: "clamp(1.85rem, 3vw, 2.2rem)"
    fontWeight: 820
    lineHeight: 1.2
    letterSpacing: "-0.025em"
  title:
    fontFamily: "'Nunito Variable', sans-serif"
    fontSize: "1.27rem"
    fontWeight: 820
    lineHeight: 1.2
    letterSpacing: "-0.025em"
  elapsed:
    fontFamily: "'Nunito Variable', sans-serif"
    fontSize: "clamp(1.4rem, 2.3vw, 2rem)"
    fontWeight: 840
    lineHeight: 1.2
    letterSpacing: "-0.035em"
  body:
    fontFamily: "'Figtree Variable', sans-serif"
    fontSize: "1rem"
    fontWeight: 400
    lineHeight: 1.45
  label:
    fontFamily: "'Figtree Variable', sans-serif"
    fontSize: "0.93rem"
    fontWeight: 650
    lineHeight: 1.45
  action:
    fontFamily: "'Figtree Variable', sans-serif"
    fontSize: "0.96rem"
    fontWeight: 700
    lineHeight: 1.25
  input:
    fontFamily: "'Figtree Variable', sans-serif"
    fontSize: "1rem"
    fontWeight: 480
    lineHeight: 1.4
rounded:
  segment: "9px"
  photo: "10px"
  field: "11px"
  button: "12px"
  shortcut: "14px"
  panel: "16px"
  dialog: "20px"
  circle: "50%"
spacing:
  inset: "4px"
  icon: "8px"
  controls: "12px"
  stack: "17px"
  gutter: "18px"
  section: "24px"
components:
  button-primary:
    backgroundColor: "{colors.accent}"
    textColor: "{colors.on-accent}"
    rounded: "{rounded.button}"
    typography: "{typography.action}"
    padding: "12px 19px"
  button-secondary:
    backgroundColor: "{colors.soft}"
    textColor: "{colors.accent}"
    rounded: "{rounded.button}"
    typography: "{typography.action}"
    padding: "12px 19px"
  button-delete:
    backgroundColor: "{colors.delete}"
    textColor: "{colors.white}"
    rounded: "{rounded.button}"
    typography: "{typography.action}"
    padding: "12px 19px"
  button-text:
    textColor: "{colors.accent}"
  button-icon:
    textColor: "{colors.ink}"
    rounded: "{rounded.circle}"
    width: "44px"
  input:
    backgroundColor: "{colors.paper}"
    textColor: "{colors.ink}"
    rounded: "{rounded.field}"
    typography: "{typography.input}"
    padding: "10px 12px"
  choice-selected:
    backgroundColor: "{colors.paper}"
    textColor: "{colors.accent}"
    rounded: "{rounded.segment}"
    padding: "8px 3px"
  navigation-mobile:
    backgroundColor: "{colors.paper}"
    textColor: "{colors.muted}"
  shortcut-feed:
    backgroundColor: "{colors.feed-bg}"
    textColor: "{colors.feed}"
    rounded: "{rounded.shortcut}"
  panel:
    backgroundColor: "{colors.paper}"
    textColor: "{colors.ink}"
    rounded: "{rounded.panel}"
  timer:
    backgroundColor: "{colors.sky}"
    textColor: "{colors.white}"
    rounded: "{rounded.button}"
    padding: "14px 18px"
---

# Design System: OpenBabyBuddy

<!-- impeccable:design-map -->
Name: OpenBabyBuddy
Colors: primary: accent #0b665a; secondary: danger #ab3231; neutral: ink #173834; primary: on-accent #fff; primary: soft #e8f3ed; primary: focus #11826d; primary: sky #104e4c (+38 more in the sidecar)
Fonts: Nunito Variable (display, headline, title, elapsed); Figtree Variable (body, label, action, input)
Spacing: inset 4px, icon 8px, controls 12px, stack 17px, gutter 18px, section 24px
Radius: segment 9px, photo 10px, field 11px, button 12px, shortcut 14px, panel 16px, dialog 20px, circle 50%
North Star: "Nursery night-light"
Rules:
- The Activity Color Rule. Keep the same activity color across shortcuts, journal symbols and chart series.
- The Time Rule. Use tabular numerals for timers, timestamps and measurements so changing digits stay aligned.
Don't:
- Don't present a nap estimate as a logged sleep.
- Don't rely on color alone to identify an activity.
Do:
- Do keep authors and times legible beside the activity details.
- Do give icon-only controls accessible names.
Full: .impeccable/design-full.md (read a section when you need its detail)
