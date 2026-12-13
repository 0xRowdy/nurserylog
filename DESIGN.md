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

## Overview

**Creative North Star: "Nursery night-light"**

A butter-yellow crescent smiles above a small house in the welcome illustration. The same moon sits beside the wordmark in the care log. Deep greens and rounded letters carry the illustration’s warmth into everyday controls.

A parent can scan elapsed times first, then read the details and see who logged each entry. At night, pale lettering and muted pools of color keep those landmarks in place.

**Key Characteristics:**

- Rounded headings and aligned numerals
- Labeled care icons on tinted backgrounds
- Thin dividers between records

## Colors

**Primary.** Spruce marks actions and selected controls. The night theme changes the accent to mint and the focus outline to gold. The sky color anchors the running timer. Its text and the delete button’s text stay white in both themes.

**Secondary.** Each activity pairs a foreground with its matching background. Mint marks feeds, amber marks diapers and lavender marks sleep. Blue groups pumping, growth and tummy time. Rose groups milestones and medical records. Error messages use the danger color.

**Neutral.** Ink carries the main reading. Muted text carries times, authors and explanations. Paper sits against a mist background in daylight and a deeper green background at night. The dark-prefixed tokens correspond to the same CSS properties under the dark theme.

**The Activity Color Rule.** Keep the same activity color across shortcuts, journal symbols and chart series. Pair it with an icon or text label.

## Typography

Nunito sets the welcome display, page headings, section titles and elapsed times. Figtree sets records, controls and report data. Both variable fonts ship with the app. Paragraphs have a maximum width of 65ch.

**The Time Rule.** Use tabular numerals for timers, timestamps and measurements so changing digits stay aligned.

## Layout

The main column caps at 1080px beside a fixed 244px rail. The rail shrinks to 214px at 1080px. At 880px and below, a top bar and bottom navigation replace it. Leave room for the device’s safe areas and the fixed controls.

At 720px and below, shortcuts move from six columns to three, the journal and totals stack, and the three latest activities stay side by side. Side gutters shrink from 18px to 12px at 360px. Report panels tighten at 580px. Print hides navigation and removes the panel border.

## Elevation & Depth

Paper, tinted fills and single-pixel rules separate groups. A selected form segment casts a small shadow. Dialogs dim the page and slide up 16px over 240ms. Reduced motion disables transitions and animations.

## Shapes

Fields and buttons have gently rounded corners. Panels and dialogs have larger curves. Icons and initials sit in circles, while photo thumbnails have rounded square edges. The crescent and four-point stars belong to the brand artwork.

## Components

- **Actions.** Filled buttons are at least 46px tall. Secondary actions use a soft fill. Text actions underline on hover. The keyboard outline is 3px wide with a 3px offset.
- **Forms.** Place labels above fields. A selected choice sits on paper within a tinted group. Keep the dialog title and save controls in view as the form scrolls. At 540px and below the dialog docks to the bottom.
- **Navigation.** The rail highlights the current page with a tinted row. The phone bar uses a heavier icon and label, with a 48px circular log button in the center.
- **Care records.** One divided panel groups the latest feed, diaper and sleep. A lavender strip carries the nap estimate and its basis. An active timer gets its own row with elapsed time and a Finish action.
- **Charts.** The selected bar takes the full activity color. Other bars mix that color with paper. The selected day’s reading is also available as text.

## Do's and Don'ts

- **Do** keep authors and times legible beside the activity details.
- **Do** give icon-only controls accessible names.
- **Don't** present a nap estimate as a logged sleep.
- **Don't** rely on color alone to identify an activity.
