# Home Assistant

Add OpenBabyBuddy as one device with last-care times, live timer indicators and quick logging buttons. The integration runs locally in Home Assistant Core. It uses the private address your phones use and needs no MQTT broker or cloud account.

## Connect

1. Confirm that Home Assistant can resolve and reach the journal’s **private HTTPS address** and trusts its certificate. For Tailscale, give the Home Assistant host or container a route to the server and allow the HTTPS port in your access policy. Keep the journal private. An address that only works on the phone won’t work here.
2. In OpenBabyBuddy, sign in as the owner. Open **Family → Home Assistant → Download integration**. The ZIP contains code only. A source build also puts it at `dist/OpenBabyBuddy-Home-Assistant.zip`.
3. Extract the ZIP into the Home Assistant configuration directory, next to `configuration.yaml`. Check that the resulting path is `custom_components/openbabybuddy/manifest.json` inside that directory. Preserve your other custom components. Restart Home Assistant. A custom integration warning is expected.
4. In Home Assistant, choose **Settings → Devices & services → Add integration → OpenBabyBuddy**. In the app, select **Generate Home Assistant token**. Copy the server address and token into the integration form. The token is only shown once. Keep it out of dashboards, logs and screenshots.
5. Optionally set a bottle volume in whole milliliters. Zero hides that button. Submit, then open the new device and add its entities to your dashboard. In the app, use the refresh button beside the connection status to see the last contact.

## What the controls do

| Entity | Behavior |
| --- | --- |
| Last feed, Last diaper, Last sleep, Last pump | Show the end of the latest completed activity, or its start for an instantaneous entry. An active timer takes priority and shows its start. No matching log gives an unknown value. |
| Feeding, Sleeping, Pumping | Switch on while the corresponding timer is running. |
| Log wet, dirty, or wet and dirty diaper | Save one diaper change at the current time. |
| Start sleep, End sleep | Start or finish the shared sleep timer. |
| Start nursing left, Start nursing right, End feed | Start a feed on the chosen side or finish the current feed. |
| Start pumping, End pumping | Record a pumping interval. Add the amount in the journal afterward. |
| Log a bottle | Save the configured volume. For a different amount use the phone. |

Home Assistant checks for changes every 30 seconds and refreshes after a button press. A phone can finish a timer started on the dashboard and vice versa. Each press can write a real entry under the owner’s name. If a request times out, check the journal before pressing again. Correct mistakes from the journal. Restrict dashboard and automation access to trusted people.

## Privacy, updates and troubleshooting

The dedicated token grants only care times, timer state and these logging actions. It cannot read names, notes, photos, measurements or the full journal. Home Assistant stores its copy of the token and may keep entity history and backups. Protect its configuration and consider excluding these entities from Recorder and third-party exports. Removing a caregiver from the journal does not change their Home Assistant permissions.

- **Integration missing** — check the extracted path for an extra ZIP folder, restart Home Assistant and refresh the browser. To upgrade, replace just the `openbabybuddy` directory with the version served by your app, then restart.
- **Cannot connect** — use the HTTPS origin with its port and no path. Check DNS, the certificate and private routing from the Home Assistant runtime. Requests do not follow redirects. HTTP is allowed only for loopback tests.
- **Token rejected or lost** — the owner can replace it in Family. This immediately disconnects the old token. Use the reauthentication prompt or the integration’s **Reconfigure** menu and enter the new token. To change only the bottle size, leave the token blank in **Reconfigure**. Changing the server address requires a token for the new server.
- **Disconnect** — choose **Revoke token** in Family and remove the integration from Home Assistant. Previous Home Assistant history follows its retention settings. After a journal restore, generate a fresh token.

## Verify the integration from source

Run `sh tests/home-assistant.sh` on a Linux Docker host. The script builds the app and extracts the ZIP from the resulting image. It runs Home Assistant Core with a temporary configuration, an internal Docker network, a synthetic journal held in memory and no published ports. The test exercises the config flow, rejects bad credentials, checks 18 entities with the optional bottle enabled, presses all the buttons and rotates the token. The default image is `ghcr.io/home-assistant/home-assistant:stable`. Set `HA_IMAGE` to test another version.
