# CareBridge AI Agent (n8n)

The Android app's **CareBridge Assistant** screen (`VoiceAssistantActivity`) sends each
question to an n8n webhook and reads the answer out loud.

## Why the wrong appointment date happened

The app stores appointment dates as free text (`date: "Nov 22, 2026"`, `time: "10:00 AM"`).
Each record also has a `timestamp`, which is the time the patient **booked** the appointment,
not the time of the visit. A language model reading the raw records:

1. doesn't know what today's date is, so it can't tell which appointment is "next", and
2. often picks up `timestamp` (a big epoch number) and turns it into a date, which gives the booking day instead of the visit day.

**The fix:** the app now works out the dates itself (`AssistantContextBuilder` +
`AppointmentDateUtils`), sorts the appointments, and sends the agent today's date, the time
zone, and a ready-made `NEXT APPOINTMENT` line. The agent's system prompt tells it to use that
line as written. New bookings also save an `appointmentAt` field (the visit time in epoch ms),
so anything else that reads Firebase can sort correctly.

## What the app sends (POST, JSON)

```json
{
  "message": "What is my next appointment?",
  "idToken": "<Firebase ID token>",
  "conversationId": "uuid, one per screen session",
  "userId": "john_doe",
  "patientName": "John Doe",
  "today": "Friday, November 27, 2026",
  "currentDateTime": "2026-11-27T11:19:00-07:00",
  "timeZone": "America/Vancouver",
  "locale": "en-CA",
  "contextText": "Today is …\nNEXT APPOINTMENT: with Dr. Sarah Jenkins (Cardiology) on Saturday, December 5, 2026 at 10:00 AM, in 8 days, at Medical Center, Suite 304\n…",
  "context": { "nextAppointment": { … }, "upcomingAppointments": [ … ], "openTasks": [ … ], "careJourney": [ … ] },
  "history": [ { "role": "user", "content": "…" }, { "role": "assistant", "content": "…" } ]
}
```

The app expects a reply like `{ "answer": "…" }`. It also accepts `output`, `response`, `text`,
an array such as `[{ "output": "…" }]`, or plain text.

## Option A: update the workflow you already have (recommended)

1. Open your **AI Agent** node, then **Options → System Message**.
2. Paste the contents of `system-prompt.txt`.
   - If your agent node comes straight after the Webhook node you can keep the
     `$('Webhook').item.json.body…` expressions as they are. If your Webhook node has a different name, change `'Webhook'` to that name.
3. Set the agent's **Prompt (User Message)** to `{{ $('Webhook').item.json.body.message }}`.
4. Memory node: set **Session Key** to `{{ $('Webhook').item.json.body.conversationId }}`.
5. If your agent has Firebase/HTTP **tools** that fetch appointments, you can keep them. The system prompt
   tells it to trust `NEXT APPOINTMENT` over anything it calculates itself. Removing those tools makes it faster.
6. Make sure the last node returns `{ "answer": "{{ $json.output }}" }`.

## Option B: import the ready-made workflow

1. In n8n: **Workflows → Import from file → `carebridge-ai-agent.workflow.json`**.
2. Open **OpenAI Chat Model** and choose your OpenAI credential. Any chat model works; you can swap in Anthropic, Gemini and so on.
3. If your old workflow checked the Firebase `idToken`, copy that node in between
   **Webhook** and **CareBridge AI Agent**.
4. **Activate** the workflow (toggle at the top right).

## Test vs production URL

`VoiceAssistantActivity` has:

```java
private static final boolean USE_TEST_WEBHOOK = false;
```

- `false` uses `https://YOUR-N8N-INSTANCE/webhook/carebridge-ai`. This only works when the workflow is **Active**.
- `true` uses `…/webhook-test/carebridge-ai`. This only works while you've clicked **Listen for test event** in the editor.

If n8n can't be reached, the app still answers common questions (next appointment, location, tasks,
instructions) from the patient's saved records and shows a small note under the answer.
