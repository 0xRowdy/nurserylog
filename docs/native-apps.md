# iPhone and Android apps

Two native companion apps for your own NurseryLog server: SwiftUI in `apps/ios` and Jetpack Compose in `apps/android`. They show the same journal as the web app, sync live with it, and need nothing new on the server. Caregivers can mix them freely with the web app.

They aren't in an app store. You build them from this repository.

## Install

**iPhone or iPad**, iOS 18 or later. You need a Mac with Xcode 27 and an Apple account.

1. Open `apps/ios/NurseryLog.xcodeproj`.
2. Under **NurseryLog → Signing & Capabilities**, choose your team. If the bundle identifier is taken, change `dev.nurserylog.app` to one of your own.
3. Connect the phone, turn on **Settings → Privacy & Security → Developer Mode** and choose **Run**. With a free Apple account you also trust yourself once, under **Settings → General → VPN & Device Management**, and the app has to be reinstalled every seven days.

**Android** 8 or later. You need Android Studio, or a JDK and the Android SDK.

```sh
cd apps/android
./gradlew :app:installDebug
```

For an app you keep using, build `:app:assembleRelease` and sign it with your own key. Keep that key: updates only install over an app signed with the same one.

## Connect

Choose **Connect this device** and scan the QR code: from the server the first time, from **Family** on a connected phone after that. The app shows the address and asks before it contacts it. You can also type the address and the code.

- The address must be `https://`, as described in the host guides. A certificate from your own authority works once that authority is installed and trusted on the phone.
- When your server is on the home network, the iPhone asks for access to the local network and Android 17 for access to nearby devices. The app can't reach the server without it.
- The sign-in is kept in the iPhone Keychain or behind an Android Keystore key, for this phone only. The journal and photos stay in memory and are gone when the app closes.

## Alerts

Turn them on in **Family → Notifications** on each phone. Feed and diaper reminders, and the shared newborn countdown, are scheduled on the phone itself, so they work without Apple's or Google's push services.

- **Another caregiver's change** reaches a closed app only when the system lets it check in the background. That can take a while. The web app installed to the home screen gets real push messages and is faster for this.
- **Android** can hold a reminder back to save battery. Setting NurseryLog's battery use to Unrestricted avoids that.
- Use a separate alarm for time-sensitive care.

## Only on the web

Importing from another app, Home Assistant, the Siri shortcut, downloading a backup file and the guided tour. **Family → More on the web** opens your server's address.

## Develop

[apps/SPEC.md](../apps/SPEC.md) is the contract both apps follow. Colors, icons, artwork and test cases are generated from the web app:

```sh
node scripts/native/generate.ts
```

The checks are `ios`, `ios-e2e`, `android`, `android-e2e` and `native-contract` in `.agents/skills/verify/scripts/verify.sh`. To try the apps by hand against a throwaway server with a second caregiver, follow the [verify-native skill](../.agents/skills/verify-native/SKILL.md).

## License

Unlike the web app and server, which are MIT, everything in `apps/` uses the [PolyForm Shield license](../apps/LICENSE). Building the apps for your own family is fine, and so is changing them. Using the code to offer a competing app or service isn't, even for free. Fonts, icons and libraries keep [their own licenses](../apps/contract/licenses).
