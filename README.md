# PocketSubstrate
An experimental Android substrate for agent-created apps: embedded Node.js backends, web frontends, native capability grants, and live edits from a desktop over Wi-Fi.

The first pass implements M0–M4 of the [Android-first plan](docs/android-first-plan.md). It includes a native launcher and source/permission review, two example apps, transactional revisions and rollback, a desktop publisher, and foreground lifecycle recovery. Direct Studio adds phone-driven generation. Unreal and llama.cpp are later work.

**Experimental runtime:** the pinned mobile Node 18.20.4 build is obsolete and requires a **4 KiB-page** Android device. This is a development prototype, not a production security release. Emulator checks pass; physical-phone acceptance remains pending. See [validation and limitations](docs/validation.md).

## Build and install

Requirements:

- Desktop Node.js 22 or later and npm.
- JDK 17 or later compatible with Gradle 8.13; select it with `JAVA_HOME`.
- Android SDK platform 36, Build Tools 35.0.1, NDK 27.2.12479018, CMake 3.22.1, and platform-tools. Set `ANDROID_HOME` or an ignored `android/local.properties` with `sdk.dir`.
- Android 10/API 29 or later, arm64-v8a or x86_64, 4 KiB memory pages, and an updated Android System WebView. Check the page size with `adb shell getconf PAGE_SIZE` (must report `4096`).

From the repository root:

```sh
npm ci
npm run prepare:android
cd android
./gradlew :app:assembleDebug :network:assembleDebug
cd ..
adb install -r android/network/build/outputs/apk/debug/network-debug.apk
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

On Windows use `gradlew.bat` instead of `./gradlew`. The wrapper downloads pinned Gradle; preparation downloads and verifies the Node archive and license, then generates SDK/example assets. Run preparation again after editing SDK or example files. Native binaries, generated assets, build output, and local SDK settings are ignored.

**Install both APKs, signed with the same key.** PocketSubstrate has no INTERNET permission. Its separate network helper holds that permission and exposes a signature-protected service; it has no launcher icon. This split prevents generated WebView content from bypassing native network grants through WebRTC. Normal debug builds use the same debug signing key.

Open PocketSubstrate, select **Activity**, inspect an included example, choose its capabilities, and launch. Orbit Tap uses Node for scoring and saved best scores. Field Notes demonstrates app storage and optional approximate location. Android location permission and the sub-app grant are separate decisions.

## Create apps from your phone

Install both updated APKs. Open **Settings → Model & connection → Direct Studio** and enter the base URL and model ID for an OpenAI-compatible Chat Completions endpoint with JSON Schema output.

- For a trusted keyless LAN server, use `http://PRIVATE_IPV4:PORT/v1` and leave **API key** blank. HTTP sends prompts, source and test screenshots unencrypted.
- For a hosted provider, use an HTTPS base such as `https://api.openai.com/v1`. Enter your own API key without the `Bearer` prefix if required. Check provider costs before enabling retries and screenshot testing.

Tap **Use model** to save locally and pause desktop publishing. In **Studio**, describe an app, choose **Create app**, then inspect its files and grants before launching. Tap the pencil to request changes.

Android Keystore protects the key used to encrypt the saved credential. The signed network helper adds the Bearer header only to HTTPS Studio requests and refuses redirects. Generated apps have separate per-origin HTTPS grants and cannot use this credential. Leave the replacement field blank to keep the saved key for the same endpoint, or select **Remove saved key** and save. Saving a different endpoint or switching to the desktop relay clears the previous key. For a distributed app, keep shared provider credentials on a backend.

### Ask about an installed Studio app or change it

Use **Search apps** at the top of **My apps** to filter installed names as you type. Matching ignores case. Clear the field to restore the full list.

With Direct Studio configured, open **Manage → Ask or edit** or tap the pencil while running a Studio app. To target a control, choose **⋯ → Pick element** and tap the control. Check the displayed selector before submitting. **Ask** returns an answer. **Edit** stages a replacement for review, preserving the installed app ID and saved data. Additional edits wait for the previous review and use the active version when they start. Both actions send the active Studio source and request to the configured model, including the selected element description when present. This works for Studio apps originally delivered by a desktop as well.

For an older Studio app that already calls video-only getUserMedia, **Add camera request locally** stages a camera declaration without contacting the model. Inspect the revision, select camera and use **Allow host camera** to authorize Android access. A global camera ban overrides grants. Only grant camera to trusted code. If the app also has network access, it could send captured data to granted destinations.

### Test and repair a Studio app

In **Ask or edit**, describe an action and its expected result, such as “Tap Plus once and check that the count reads 1.” Choose **Test & fix**. Follow progress in **Activity** or return later and open **Test report**.

Use a model that supports OpenAI-compatible image input and structured output. It receives the request and active source and designs up to ten steps. Android runs them in a temporary WebView and Node instance with empty storage and no device or network grants. A private display renders the test app. The host sends the configured endpoint compressed screenshots of that WebView at launch and after the steps, plus diagnostics including observed text and errors. Screenshots stay out of the saved queue. The text report includes the model's observations. Use a trusted endpoint, since HTTP sends this content unencrypted.

On failure the model can propose up to three repairs within an eight-minute run. Each uses the latest candidate and observations, the original permission declarations and the same test steps. Both the scripted checks and screenshot review must pass before a revision goes to review. If the scripted checks pass but the visual assessment flags a problem, the host requests a second assessment. Conflicting verdicts stop the run. Inspect the report and changes before installing.

Tests can click elements, fill fields and check DOM visibility or text. Screenshots help check colors, layout and canvas content. Two still frames cannot establish smooth animation, gesture response or timing-sensitive gameplay. Test hardware and saved data separately.

### Fullscreen and Activity

Tap a library row to launch. The four-corner icon hides the host toolbar and system bars. Back restores the toolbar without restarting the app. The overflow menu contains permissions, rollback when available, and Activity.

Direct Studio queues requests while you continue using your app. Open Activity from the toolbar or bottom navigation to watch live output, hide it, cancel work, read an answer, or review and launch a revision. Answers stream as text and generated code streams as raw structured output. Endpoints returning a single JSON response only show the final result. Enable ready notifications in Settings to receive system alerts.

Requests run one at a time. When an edit is waiting for your review, requests for other apps and questions can proceed. Choosing a different connection cancels outstanding work. Direct Studio saves the queue, recent answers and review status in app-private storage. Android WorkManager runs the requests after you leave the app. Android may delay work under battery restrictions. Force-stopping the app suspends work until the next launch. An interrupted request can restart from the beginning, which can repeat a model call. Keep the model server reachable. Failed requests appear in Activity.

Use **Activity → Clear history** to remove completed requests and answers. Pending reviews and active requests remain available. Deleting an app removes its associated requests. Desktop relay publishing still requires the foreground.

### Optional desktop relay

Desktop Studio is a desktop relay for a paired phone. It calls the configured model, validates the returned source and sends a bundle to Android over the existing TLS connection. The phone runs the generated code after you review it.

For an OpenAI-compatible LAN server, choose its model ID from `GET /v1/models`. Set the base URL ending in `/v1` and run these commands from the root in PowerShell, replacing the placeholders.

```powershell
$env:OPENAI_BASE_URL = 'http://MODEL_HOST:PORT/v1'
$env:OPENAI_MODEL = 'MODEL_ID'
npm run studio -- --host DESKTOP_LAN_IP
```

The desktop address must be reachable from the phone. The model address must be reachable from the desktop. The LAN adapter uses Chat Completions with JSON Schema output. Use HTTP only on a trusted network since prompts and draft source travel in cleartext on that leg. An optional `STUDIO_API_KEY` is sent to the configured server.

For hosted OpenAI, leave `OPENAI_BASE_URL` unset and supply `OPENAI_API_KEY` and `OPENAI_MODEL` in the desktop environment. Choose a Responses model with [Structured Outputs](https://developers.openai.com/api/docs/guides/structured-outputs). The hosted key stays on the desktop and is never forwarded to a custom endpoint.

1. Pair in **Settings → Model & connection** using the QR code or link. Studio accepts only the phone paired for this run. Restarting Studio requires pairing again.
2. In **Studio**, describe a small app and select **Create app**. You can cancel an in-progress request. Return to the foreground to catch up after a disconnect.
3. Inspect the generated files and capability requests, then launch to test on Android. All Studio revisions require review.
4. Close the app, enable **Edit latest draft**, replace the prompt with feedback, and choose **Update draft**. Leave the switch off to start a separate app.

Studio holds one latest draft in desktop memory. Editing sends that source and your prompt to the model, including when the draft was discarded or rolled back on the phone. Starting another successful creation replaces the editable draft. Installed apps retain their own copies on the phone. The desktop parses generated JS without executing it. Remote CLI testing and automated repairs are future work.

## Publish changes over Wi-Fi

Run from the root, with desktop and phone on the same reachable network:

```sh
npm run publish -- examples/touch-game --host YOUR_LAN_IP
```

Allow inbound TCP 9443 for the publisher on your private network if needed. On the phone, open **Settings → Model & connection** and scan the QR code or paste its pairing link. Codes expire after five minutes and can be used once. Restart the publisher for a new code. Its certificate identity and hashed client credentials are saved outside the checkout, under the user's `.pocketsubstrate/publisher` directory; `--identity` selects another private directory.

The publisher watches the app and sends each changed bundle. Review a new app in **Activity**, then use **Manage → Allow live edits** and launch it to opt into automatic reloads within existing grants. New capabilities or expanded HTTPS scopes require review. Keep the host foregrounded to receive changes. After backgrounding, close and launch the app again to re-enable its live session.

Both JS runtimes restart on updates. SDK storage persists; rollback restores code, not data. The native **Close app** and **Rollback** controls remain available. Installed apps work offline.

For file import instead of publishing:

```sh
npm run bundle -- examples/touch-game --out dist/touch-game.psub
```

Transfer the file to the phone and select **Apps → Import bundle**. Imported and paired-source apps have separate ownership; use distinct IDs when changing delivery source, or explicitly delete the old app and its data first.

## Authoring and tests

Read the [sub-app authoring contract](docs/agent-authoring.md) for the manifest, SDK, limits, permissions, and Node compatibility. Agents should begin with [AGENTS.md](AGENTS.md). Machine-specific setup notes and credentials belong outside this repository.

```sh
npm test
npm run check
cd android
./gradlew :app:testDebugUnitTest :app:lintDebug :network:lintDebug
./gradlew :app:connectedDebugAndroidTest
```

The instrumentation command requires one connected supported device and installs the helper. It exercises Node isolation, browser networking restrictions, broker grants/bans, real frontend/backend RPC, and revision recovery. The publishing test skips in that suite unless supplied with the live-publisher arguments.

For the complete publisher-to-emulator test, use one dedicated 4 KiB-page emulator:

```sh
cd android
./gradlew :app:assembleDebug :network:assembleDebug :app:assembleDebugAndroidTest
cd ..
npm run test:emulator-e2e
```

Run these from the repository root (the first `cd` enters `android`). The driver installs all APKs, replaces the emulator's test pairing and `e2e-game` app, creates a temporary publisher identity, and checks TLS pairing, live backend edits, capability review, rollback, and lifecycle recovery. It uses the emulator's desktop alias `10.0.2.2`; use the normal publisher for physical phones.
