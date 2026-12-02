# CareBridge

CareBridge is an Android app that keeps patients and their care team on the same page. Patients see their appointments, care tasks and care journey in one place, can ask for support such as wheelchair access or an interpreter, and can ask an AI assistant questions by voice or text. The care team uses a separate admin portal in the same app to send appointment offers, assign preparation tasks and handle support requests. Both sides are notified at each step.

---

## Why we built it

Getting to a medical visit involves more than the visit itself:

- **Information is scattered.** Visit times, instructions and to-dos are spread across phone calls, paper notes and different portals.
- **Small steps get missed.** A forgotten document or a missed time slot can delay care by weeks.
- **Needs are raised too late.** Wheelchair access, an interpreter or a ride is often arranged at the last minute, or not at all.

This is hardest for older adults and people managing ongoing care. CareBridge puts everything on one home screen, lets the care team send times and tasks straight to the patient, and lets the patient just *ask* ("When is my next appointment?", "What do I need to bring?") instead of searching.

---

## Features

### Patient app
- **Home screen** with the next appointment, quick actions and the assistant button
- **Appointments:** view upcoming visits, accept or decline offers from the care team, check in, and see the clinic on a map
- **Care tasks:** preparation to-dos from the care team; mark them done
- **Care journey:** a timeline of past and upcoming steps
- **Accommodations:** request wheelchair access, an interpreter, transport and more
- **Nearby services:** pharmacies, clinics and other places near you (Google Maps / Places)
- **CareBridge Assistant:** ask questions by voice or text and hear the answer read aloud; works from your real records
- **Profile:** personal details, emergency contact and settings, all with field validation

### Admin portal
- **Overview tiles:** new requests, awaiting reply, upcoming and checked in (tap a tile to see the list)
- **Tabs:** Requests, Offers, New offer, Doctors
- **Offers grouped by patient**, with filters (Upcoming, Checked in, Awaiting, Past, Closed, All)
- **Send appointment offers** and **assign tasks**, then verify completed tasks
- **Manage doctors** and resolve accommodation requests
- **Admin profile:** edit details, change password (re-authenticates first), notification switches, activity log and stats, and log out

### Notifications
Every admin ↔ patient action creates a notification (offer sent, offer accepted or declined, task assigned, task completed and verified, request resolved, patient checked in). Tapping a notification opens the right screen.

> Notifications are delivered while the app is running. Push notifications when the app is fully closed would need a small server (e.g. Firebase Cloud Functions).

---

## How it works

```
Android app (Java)
   ├── Firebase Authentication      sign-in (email + password)
   ├── Firebase Realtime Database   users, appointments, offers, tasks, requests, notifications
   ├── Google Maps / Places         clinic locations and nearby services
   └── n8n webhook  ──►  CareBridge AI Agent (Google Gemini)
```

**How a question gets answered**

1. The patient asks by voice or text. The app builds a snapshot of their care data (next appointment, tasks, journey) with today's date and time zone.
2. The n8n webhook checks the request and verifies the Firebase sign-in token.
3. The AI agent (Gemini, with conversation memory and read-only tools) writes the answer.
4. n8n returns a spoken answer plus an intent label (for example `GET_DISTANCE`).
5. The app reads the answer aloud and shows matching buttons (open map, view tasks, ...).

If the AI service can't be reached, the app still answers common questions from the patient's saved records.

---

## Tech stack

| Part | Technology |
|---|---|
| App | Android, Java 11, Material 3, min SDK 24 |
| Sign-in | Firebase Authentication |
| Data | Firebase Realtime Database (rules in `database.rules.json`) |
| Maps | Google Maps SDK, Places SDK, Play Services Location |
| Networking | OkHttp |
| AI | n8n Cloud workflow + Google Gemini |
| Speech | Android SpeechRecognizer and TextToSpeech |

---

## Project structure

```
CareBridge-main/
├── app/
│   ├── google-services.json            Firebase config for the app
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/example/carebridge/
│       │   ├── SplashActivity, MainActivity (login), CreateAccountActivity
│       │   ├── activity_home, activity_profile, activity_journey
│       │   ├── AppointmentsDialog, TasksDialog, AccommodationDialog
│       │   ├── VoiceAssistantActivity, AssistantContextBuilder, AssistantActions
│       │   ├── AdminActivity, AdminProfileActivity, AdminLog
│       │   ├── NearbyServicesActivity, AppointmentLocationActivity, LocationHelper
│       │   ├── NotificationHelper, FCMService, FormValidator, FirebaseHelper
│       │   └── data models (Appointment, AppointmentOffer, CareTask, Doctor, User, ...)
│       └── res/                        layouts, drawables, colours, launcher icon
├── n8n/
│   ├── carebridge-ai-agent.workflow.json   importable n8n workflow
│   ├── system-prompt.txt                   the AI agent's instructions
│   └── README.md                           AI agent setup details
├── database.rules.json                 Firebase Realtime Database security rules
└── CareBridge-Presentation.pptx        project presentation
```

---

## Setup

### 1. Requirements
- **Android Studio** (latest stable) with the Android SDK installed
- **JDK 11 or newer** (the one bundled with Android Studio is fine)
- A **Firebase** project (free Spark plan is enough)
- A **Google Cloud** API key with Maps SDK for Android and Places API enabled
- An **n8n** account (n8n Cloud or self-hosted) and a **Google Gemini** API key from Google AI Studio (free tier works for testing)
- An Android phone (Android 7.0+) or an emulator with Google Play services. A real phone is best for testing voice.

### 2. Get the code
Clone or download the project, then in Android Studio choose **File → Open** and select the `CareBridge-main` folder. Let Gradle sync finish.

### 3. Firebase
1. In the [Firebase console](https://console.firebase.google.com/), create a project (or use the existing one).
2. Add an **Android app** with package name `com.example.carebridge`.
3. Download `google-services.json` and put it in the `app/` folder (replace the existing one if you use your own project).
4. **Authentication → Sign-in method:** enable **Email/Password**.
5. **Realtime Database:** create a database, then open the **Rules** tab and paste the contents of `database.rules.json`. Click **Publish**.

### 4. Create the admin account
The admin is the user stored at `/users/admin` with `role` set to `admin`.

1. In **Authentication → Users**, add a user with the admin's email and a password (at least 8 characters, letters and numbers).
2. In **Realtime Database**, add this under `users`:
   ```json
   "admin": {
     "name": "Care Team Admin",
     "email": "admin@example.com",
     "role": "admin"
   }
   ```
   Use the same email as in step 1. On the first sign-in the app links the login to this profile automatically.

Patients create their own accounts from the **Create account** screen in the app.

### 5. Google Maps
1. In [Google Cloud console](https://console.cloud.google.com/), enable **Maps SDK for Android** and **Places API** for your project, and create an API key.
2. In `app/src/main/AndroidManifest.xml`, set the value of `com.google.android.geo.API_KEY` to your key.
3. Restrict the key to the Android app (package name + SHA-1) before sharing the app.

### 6. AI assistant (n8n + Gemini)
1. In n8n: **Workflows → Import from file →** `n8n/carebridge-ai-agent.workflow.json`.
2. Open the **Google Gemini Chat Model** node, create a credential with your Gemini API key, and choose a model (we use `gemini-3.1-flash-lite`).
3. Open the **CareBridge AI Agent** node and check that the system message matches `n8n/system-prompt.txt`.
4. **Save**, **Publish** and make sure the workflow is **Active**.
5. Copy the production webhook URL and check it matches the one in `VoiceAssistantActivity.java`. Keep `USE_TEST_WEBHOOK = false` for normal use.

See `n8n/README.md` for the exact request and response format.

---

## How to run

### On an emulator
1. In Android Studio, open **Device Manager** and create a device with a **Google Play** system image (needed for Maps and sign-in).
2. Pick the device in the toolbar and click **Run ▶** (or press `Shift + F10`).

### On a real phone
1. On the phone, turn on **Developer options** (tap *Build number* 7 times in Settings → About phone), then turn on **USB debugging**.
2. Connect the phone by USB and allow the debugging prompt.
3. Select the phone in Android Studio and click **Run ▶**.

### From the command line
```bash
# Windows
gradlew.bat assembleDebug
# macOS / Linux
./gradlew assembleDebug
```
The APK is created at `app/build/outputs/apk/debug/app-debug.apk`.

### First run
1. Allow **notifications**, **microphone** (for voice) and **location** (for maps) when asked.
2. Sign in with the **admin** email to open the admin portal, or create a **patient** account to open the patient app.
3. Try it end to end: as admin, send an offer to a patient → as the patient, accept it → check in → watch the admin's *Checked in* tile update.
4. Tap **Ask CareBridge AI** and say "What is my next appointment?".

---

## Troubleshooting

| Problem | Fix |
|---|---|
| Sign-in fails with "No CareBridge profile was found" | The email in Firebase Authentication must match the `email` field under `/users`. |
| "Permission denied" when loading data | Publish the rules from `database.rules.json` in the Firebase console. |
| Map is blank | Check the Maps API key in `AndroidManifest.xml` and that Maps SDK for Android is enabled. |
| Assistant says it can't reach the server | Make sure the n8n workflow is **Active** and published, and that the Gemini credential is valid. The free Gemini tier has daily limits. |
| Voice isn't recognized | Allow the microphone permission and make sure the phone has Google speech services installed. Test on a real phone if the emulator has no mic. |
| No notifications | Allow notifications for CareBridge (Android 13+ asks at first launch). Notifications arrive while the app is running. |
| Android Studio shows old file content | Use **File → Reload All from Disk**. |

---

## Security notes
- Do not commit real API keys or a production `google-services.json` to a public repository.
- Database access is limited by `database.rules.json`: patients can only read and write their own records; the admin can read all.
- The AI agent only uses read-only tools and checks the Firebase sign-in token on every request.
- The assistant gives information, not medical advice.
