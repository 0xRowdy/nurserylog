# Baby Care for Siri and Apple Watch

Each caregiver should set up **Baby Care** on their own iPhone. You can check the last feed, diaper and sleep, log wet, dirty or mixed diapers, record a bottle and start or stop sleep, nursing and pumping timers.

You can also log weight, length and head circumference, add notes from a doctor visit, record a vaccine name or save a general care note. Enter **grams** for weight, **centimeters** for length and head circumference and **milliliters** for bottles and pumping, even if the app displays US units. Each selection records a separate entry at the current time. Use the journal to correct a time or add more details.

## Set up on iPhone

1. Connect to your private network and open OpenBabyBuddy. Find the shortcut settings and generate your personal token. Keep that screen open.
2. Download [Baby Care.shortcut](../public/Baby%20Care.shortcut) from the app. Open it in Files if Safari saves it to Downloads. Review it in Shortcuts and tap **Set Up Shortcut**.
3. Paste your private HTTPS address, including its port if shown. Use just the origin, such as `https://baby.example.net:9443`. Check the host carefully. The shortcut sends your token there.
4. Paste your token without the word `Bearer` and tap **Add Shortcut**. If iOS skips the questions, edit the first two **Text** actions to enter the server address and token in that order.
5. Run **Baby Care** on the phone, choose **Check status** and allow the connection only to your own server. This confirms access without creating an entry.

Say “Siri, Baby Care” and pick an action, or tap the shortcut to use it silently. Wait for the server’s reply. If a request times out, check the journal before retrying to avoid duplicates. Requests require a live connection.

## Apple Watch

On iPhone, open the shortcut’s details and enable **Show on Apple Watch** if needed. Open **Baby Care** in Shortcuts on your watch and try **Check status** first. An Apple Watch may have no route to a server that requires the iPhone’s Tailscale connection. In that case, run the shortcut on the connected iPhone, or use a trusted private HTTPS address reachable from both devices. Keep the server private.

## Privacy and recovery

The download contains no server address, token or family data. The installed shortcut stores the token in a visible Text action. Anyone with it and network access can check recent care and log activities as you. Shortcuts may sync it through iCloud. Siri and dictation may send spoken requests, including medical notes, to Apple for processing. Type sensitive notes directly into the web app to avoid those voice services. Never share a configured shortcut.

Revoke a lost token in OpenBabyBuddy. Generating a new token also invalidates the previous one. Replace the second Text action on any device that still uses the old token.

## Rebuild and check on macOS

From the project root, run `python3 scripts/shortcuts/build.py` to sign a fresh generic shortcut with Apple’s Shortcuts command. Run `python3 -B scripts/shortcuts/verify.py` to verify the archive signature against its embedded key and compare all actions and blank import fields with the source. This check does not install the shortcut or run Siri.
