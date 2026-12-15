# Notifications on each phone

Notifications start off. Each caregiver can choose their own combination on each device. The family log and live sync work with notifications disabled.

1. Open the private HTTPS address. On iPhone or iPad, use iOS or iPadOS 16.4 or later and **Add to Home Screen** in Safari. Keep **Open as Web App** enabled. On Android, use Chrome’s **Install** option. Launch from the new icon. If prompted to connect again, choose **Family → Link my device** on a signed-in device and scan that QR from the installed app.
2. Open **Family → Notifications**. Select **Other caregivers’ updates** for a generic alert when another person adds, edits or deletes a journal entry. Your own entries are excluded on all your devices. Siri and Home Assistant actions count as the token owner’s updates.
3. Optionally choose an interval after a feed, a diaper change or both. Each reminder runs independently. The server counts from the most recent entry of that type, using the end of a timed feed. A running feed pauses its reminder. The choices are personal preferences and have no medical significance.
4. Choose **Turn on notifications**, allow the browser request, then **Send a test notification**. A successful test response means the push service accepted the message. Check the alert on your device too. Repeat on the other phone.
5. Return here to save changes or choose **Turn off on this device**. Signing out, session expiration and caregiver removal also stop new notifications for the affected sessions.

## Newborn mode

For a temporary feeding schedule, open **Feed**, turn on **Newborn mode** and save the feed. You can also turn it on or off for everyone in **Family → Newborn mode**. It starts off. Choose an interval with your baby’s clinician and turn it off when you no longer need it. Recording a weight does not change the mode.

- **Count from** starts at the beginning of the feed by default. Choose **End** to wait until a caregiver stops the timer. For a bottle or solids, you can enter an end time. A single logged time counts as both start and end.
- **Next feed after** defaults to two hours. Choose an interval or enter a custom number of minutes. The latest feed sets the defaults for everyone, including feeds logged by a shortcut or Home Assistant.
- **Today** shows the countdown, local due time and any time overdue. Tap the countdown to correct the latest feed. A newer feed resets it. Backfilling an earlier entry keeps the current deadline. Deleting the latest feed brings back the previous feed’s countdown.
- On **each phone**, use **Set up feed alerts on this phone** on Today or **Family → Notifications**. Allow notifications and send a test. The shared reminder goes to every subscribed device, including the one that logged the feed. It replaces personal feed reminders while newborn mode is on. Diaper reminders and other caregivers’ updates are independent.

## Delivery timing

Reminders fire once per interval after the latest logged care. A newer entry of the same type resets the clock. The server checks every five seconds and skips times already past when you save notification settings. It skips reminders over 15 minutes late after downtime. Messages expire at the push service after five minutes. Delivery can be delayed or lost when a device is offline, a provider rejects a message or the server is unavailable. Use a separate alarm for time-sensitive care.

## How privacy works

The app generates Web Push signing keys on the server and stores them with subscriptions in the private database. It sends only an encrypted category for an update, feed reminder, diaper reminder or test. The installed app supplies the wording. Anyone who can see the lock screen may see the app name and reminder type. Adjust preview settings on shared devices.

Push requires outbound HTTPS to the device’s browser provider. The provider sees the sender’s network address, endpoint, delivery times and a contact URI. The default contact is the configured server origin. To use a different contact, set `VAPID_SUBJECT` to a valid `mailto:` URI or an HTTPS contact URL before starting the server. An invalid contact setting stops startup with a message naming `VAPID_SUBJECT`. Clear the setting to restore the default. The service needs no inbound public port, Apple developer certificate or separate messaging account. The phone still needs the private network to open the journal.

- **Docker kit** — set `VAPID_SUBJECT` in the environment for the install command and again on upgrades.
- **Compose** — put the variable in `.env` and recreate the app container.
- **Native Linux** — add the variable to `server.env` and restart the user service.

Snapshots omit subscriptions and signing keys. After a restore, pair each device again and enable its notifications. Normal restarts keep existing subscriptions.

## If an alert is missing

Open the installed app, check device notification settings, Focus or Do Not Disturb and private network access. Reload after an upgrade so the service worker can activate. Check that the server can reach the browser’s push service over HTTPS. The server accepts Apple, Google FCM, Mozilla and Microsoft push endpoints. Try **Send a test notification**. If a subscription has expired, reconnect it from this screen. The server discards endpoints rejected as gone by the provider.
