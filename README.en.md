<img src="docs/mascot.svg" width="120" align="right" alt="Mascot">

# AI Andrew

[한국어](README.md) | English

A personal life assistant for my Android phone. The model does not run in the cloud — it runs on **a Mac at home**.
The phone app calls `llama-server` (Ternary Bonsai 2.5 27B) on the Mac over Tailscale. Tool execution and approvals all happen inside the app.

This is a personal project built for my own use, not a service. You are welcome to build it for your own devices.
The app, prompts and docs are in Korean.

```
android/ app ──Tailscale──▶ mac/ llama-server (OpenAI-compatible API)
 └ chat screen, agent loop, approval gate, tools, cards
```

<p>
<img src="docs/screens/home.png" width="250" alt="Home">
<img src="docs/screens/agentic.png" width="250" alt="Steps taken and next steps">
<img src="docs/screens/approval.png" width="250" alt="SMS approval card">
</p>
<p>
<img src="docs/screens/photo.png" width="250" alt="Photo translation">
<img src="docs/screens/health.png" width="250" alt="Health card">
<img src="docs/screens/offline.png" width="250" alt="When the Mac is unreachable">
</p>

Home (taking care of things first: directions to the next event, a missed call), the steps taken and next-step buttons after an answer, the SMS approval card (slide to the end to send), photo translation, the health card, and the sleepy mascot when the Mac is unreachable. All events and records shown are fake demo data from the debug build.

## What it can do

- View, add, edit and delete calendar events (with undo)
- Alarms and timers (handed to the phone's Clock app)
- Contacts, recent calls, reading SMS · sending SMS and placing calls (only after you slide an approval card all the way)
- Steps, sleep and heart rate (Health Connect)
- Weather, date math, translation, Naver search
- Directions (address, distance and map-app buttons), taxi (opens Kakao T with the destination filled in — you press call yourself)
- Ask about a photo: transcribe and translate text, identify things, wedding invitation → calendar event
- Morning briefing notification, an evening recap (what you asked for today and tomorrow's first event), and a home-screen widget
- Taking care of things: the home screen surfaces the next event or a missed call with one-tap buttons, the chat shows the steps it is taking, and answer cards offer next steps (all built by the app, without the model), plus a "used memory" tag when an answer relied on something it remembers
- Watch and tell: "check the weather at Seoul Station again at 6 pm", "tell me at 9 pm if I haven't hit 10,000 steps" (the phone checks at that time without the Mac and sends a notification)
- Even when the Mac is unreachable, timers, alarms and today's remaining events work right on the phone

Other apps are only opened through links. The assistant never reads or taps another app's screen.

## Principles

- **Approval.** Anything that leaves the phone (SMS, calls) needs you to slide the card to the end. Nothing that spends money.
- **Data stays on the phone.** Chats, calendar, messages and health records are never stored on the Mac. Only coordinates rounded to one decimal go out for weather, and only the query goes out for search.
- **Don't trust the model.** The app validates every tool input and does the date and count math itself.

Policies: [GOAL.md](GOAL.md) · Security: [SECURITY.md](SECURITY.md) · App ↔ Mac contract: [CLAUDE.md](CLAUDE.md) (Korean)

## Setup

You need: an Apple Silicon Mac (16 GB RAM or more; a Windows PC also works), an Android 14+ phone, and the same Tailscale account on both.

1. Model server on the Mac: [docs/model-setup.md](docs/model-setup.md) (`brew install llama.cpp`, `mac/serve.sh`). For a second Mac: [docs/second-mac.md](docs/second-mac.md); for a Windows PC: [docs/windows.md](docs/windows.md).
2. Config files on the Mac you build on (kept outside the repo):
   - `~/.config/bonsai/servers`: server addresses, one per line (`http://<your Mac's Tailscale name>:8080`)
   - `~/.config/bonsai/api-key`: the server key (any long random string)
   - `~/.config/bonsai/naver` (optional): Naver Search API Client ID and Secret, two lines
3. Build and install:
   ```bash
   cd android
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   sh keys.sh    # puts the keys on the phone (they are never in the APK)
   ```
4. Because the app is installed outside the Play Store, you must turn on "Allow restricted settings" once in the phone's settings before it can get call-log and SMS permissions.

Tests: `cd android && ./gradlew testDebugUnitTest`

## FAQ

**Does it work on Windows?**
Yes — you can run the model server on a Windows PC or build the app on Windows. Steps and scripts (`windows/serve.ps1`, `android/keys.ps1`) are in [docs/windows.md](docs/windows.md) (Korean). These have not been tested on Windows yet. The phone must be Android.

**Does it need a Samsung phone? What about tablets?**
Any phone on Android 14 or later. Health data is read from Health Connect, so instead of Samsung Health any app that writes to Health Connect (Google Fit, …) works. Alarms and timers go to whatever clock app is installed. Small screens, large text, tablets and landscape were checked on the emulator; real-device use has only been on a Galaxy.

**Can I use an API key (OpenAI, Gemini, …) instead of a local model?**
Not out of the box. The app is built around one principle — chats and personal data never go to a company's servers — and is tuned for `llama-server` running on a Mac at home. To change it yourself, edit `Llm` in [`Agent.kt`](android/app/src/main/java/me/andrew/assistant/Agent.kt):
- Add `model` (the model name) to the request.
- Remove `chat_template_kwargs` and `logit_bias`. The `logit_bias` list bans CJK tokens for the Bonsai tokenizer only and would block random tokens on other models.
- `/health` in `reachable()` and `/props` in `context()` exist only on llama-server. Treat the server as always reachable and use a fixed context size.
- `warm()` sends the prompt once on every connect to fill the cache. Drop it for paid APIs.
- Put an `https://…` address in the server list and the service's key in `~/.config/bonsai/api-key`.

If you do this, your chats, calendar, messages and health records will be sent to that company.

**What if the Mac (server) is off?**
Timers, alarms and today's remaining events are understood by the app without the model and run right away. Everything else waits until the Mac is reachable again.

## License

[MIT](LICENSE)

Weather data by [Open-Meteo](https://open-meteo.com/) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
