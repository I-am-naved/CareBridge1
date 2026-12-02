package com.example.carebridge;

import android.Manifest;
import android.animation.Animator;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * CareBridge AI assistant: a chat screen where the patient can speak or type a question,
 * the question goes to the n8n AI agent together with an up-to-date snapshot of the
 * patient's care data, and the answer is shown in a chat bubble and read out loud.
 */
public class VoiceAssistantActivity extends AppCompatActivity {

    // ---------------------------------------------------------------------------------------
    // n8n configuration
    // The /webhook-test/ URL only works while the n8n editor is open and "Listen for test event"
    // is running. For normal use, ACTIVATE the workflow in n8n and use the production URL.
    private static final String N8N_PRODUCTION_URL = BuildConfig.N8N_PRODUCTION_URL;
    private static final String N8N_TEST_URL = BuildConfig.N8N_TEST_URL;
    private static final boolean USE_TEST_WEBHOOK = false;
    private static final String N8N_WEBHOOK_URL = USE_TEST_WEBHOOK ? N8N_TEST_URL : N8N_PRODUCTION_URL;
    // ---------------------------------------------------------------------------------------

    private static final int RECORD_AUDIO_REQUEST_CODE = 1002;
    private static final int LOCATION_REQUEST_CODE = 1003;
    private static final String PREF_ASKED_LOCATION = "askedLocation";
    private static final int MAX_HISTORY_MESSAGES = 10;
    private static final String PREFS = "CareBridgeAssistant";
    private static final String PREF_SPEAK = "speakAnswers";
    private static final MediaType JSON_MEDIA_TYPE = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)   // AI agents can take a while to think
            .writeTimeout(15, TimeUnit.SECONDS)
            .build();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final String conversationId = UUID.randomUUID().toString();
    private final List<JSONObject> history = new ArrayList<>();
    private final List<Animator> typingAnimators = new ArrayList<>();

    private UserSession userSession;
    private SharedPreferences prefs;

    // Views
    private ScrollView scrollChat;
    private LinearLayout chatContainer;
    private View welcomeCard;
    private View suggestionsScroll;
    private LinearLayout listeningPanel;
    private TextView tvPartialTranscript;
    private TextView tvHeaderStatus;
    private EditText etMessage;
    private ImageButton btnSend;
    private ImageButton btnMic;
    private ImageButton btnSpeakerToggle;
    private View pulseOuter;
    private View pulseInner;
    @Nullable private View typingView;

    // Speech
    @Nullable private SpeechRecognizer speechRecognizer;
    @Nullable private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean speakAnswers = true;
    private boolean isListening = false;
    private boolean isBusy = false;
    @Nullable private TextView speakingButton;
    @Nullable private ObjectAnimator breathingAnimator;

    // Data
    @Nullable private AssistantContextBuilder.Snapshot latestSnapshot;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppSettings.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_voice_assistant);

        userSession = new UserSession(this);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        speakAnswers = prefs.getBoolean(PREF_SPEAK, true);

        bindViews();
        setupInput();
        updateSpeakerIcon();
        initTextToSpeech();

        String firstName = firstName(userSession.getFullName());
        TextView welcomeTitle = findViewById(R.id.tvWelcomeTitle);
        if (welcomeTitle != null && !firstName.isEmpty()) {
            welcomeTitle.setText("Hi " + firstName + ", how can I help?");
        }

        // Warm up the care snapshot so the first answer is fast.
        refreshSnapshot(null);

        // Location lets the assistant tell the patient how far their appointment is. Ask once.
        if (!LocationHelper.hasLocationPermission(this) && !prefs.getBoolean(PREF_ASKED_LOCATION, false)) {
            prefs.edit().putBoolean(PREF_ASKED_LOCATION, true).apply();
            Toast.makeText(this, "Allow location so I can tell you how far your appointments are.", Toast.LENGTH_LONG).show();
            ActivityCompat.requestPermissions(this, new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION},
                    LOCATION_REQUEST_CODE);
        }
    }

    // =======================================================================================
    // Setup

    private void bindViews() {
        scrollChat = findViewById(R.id.scrollChat);
        chatContainer = findViewById(R.id.chatContainer);
        welcomeCard = findViewById(R.id.welcomeCard);
        suggestionsScroll = findViewById(R.id.suggestionsScroll);
        listeningPanel = findViewById(R.id.listeningPanel);
        tvPartialTranscript = findViewById(R.id.tvPartialTranscript);
        tvHeaderStatus = findViewById(R.id.tvHeaderStatus);
        etMessage = findViewById(R.id.etMessage);
        btnSend = findViewById(R.id.btnSend);
        btnMic = findViewById(R.id.btnMicAssistant);
        btnSpeakerToggle = findViewById(R.id.btnSpeakerToggle);
        pulseOuter = findViewById(R.id.pulseRingOuter);
        pulseInner = findViewById(R.id.pulseRingInner);

        findViewById(R.id.btnBackVoice).setOnClickListener(v -> finish());

        btnMic.setOnClickListener(v -> {
            if (isListening) {
                stopListening();
            } else {
                stopSpeaking();
                startListening();
            }
        });

        btnSpeakerToggle.setOnClickListener(v -> {
            speakAnswers = !speakAnswers;
            prefs.edit().putBoolean(PREF_SPEAK, speakAnswers).apply();
            if (!speakAnswers) stopSpeaking();
            updateSpeakerIcon();
            Toast.makeText(this,
                    speakAnswers ? "Answers will be read out loud" : "Spoken answers turned off",
                    Toast.LENGTH_SHORT).show();
        });

        bindChip(R.id.chipNextAppt, "What is my next appointment?");
        bindChip(R.id.chipWhereAppt, "Where is my next appointment and how far is it from me?");
        bindChip(R.id.chipAccommodation, "I need an accommodation for my appointment.");
        bindChip(R.id.chipStay, "Can you find places to stay near my appointment?");
        bindChip(R.id.chipTasks, "What care tasks do I still need to complete?");
        bindChip(R.id.chipJourney, "Read my latest care instructions.");
        bindChip(R.id.chipHelp, "What can you help me with, and how do I use this app?");
    }

    private void bindChip(int id, String question) {
        View chip = findViewById(id);
        if (chip != null) chip.setOnClickListener(v -> ask(question));
    }

    private void setupInput() {
        etMessage.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                btnSend.setVisibility(s.toString().trim().isEmpty() ? View.GONE : View.VISIBLE);
            }
        });
        etMessage.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendTypedMessage();
                return true;
            }
            return false;
        });
        btnSend.setOnClickListener(v -> sendTypedMessage());
    }

    private void sendTypedMessage() {
        String text = etMessage.getText().toString().trim();
        if (text.isEmpty()) return;
        etMessage.setText("");
        hideKeyboard();
        ask(text);
    }

    // =======================================================================================
    // Asking a question

    private void ask(String rawQuestion) {
        if (rawQuestion == null || rawQuestion.trim().isEmpty()) return;
        if (isBusy) {
            Toast.makeText(this, "One moment, I'm still answering your last question.", Toast.LENGTH_SHORT).show();
            return;
        }
        String question = rawQuestion.trim();
        isBusy = true;
        stopSpeaking();

        if (welcomeCard != null) welcomeCard.setVisibility(View.GONE);
        addUserBubble(question);
        showTyping();
        setHeaderStatus("Thinking…");

        // Always use fresh data so the answer matches what's in Firebase right now,
        // then add distance / travel time, and places to stay when the patient asks.
        AssistantContextBuilder.Topic topic = AssistantContextBuilder.topicOf(question);
        refreshSnapshot(snapshot -> AssistantContextBuilder.enrichWithTravel(this, snapshot, () -> {
            if (topic == AssistantContextBuilder.Topic.LODGING && snapshot.nextLatLng != null) {
                setHeaderStatus("Finding places to stay…");
                LocationHelper.findPlacesToStay(this, snapshot.nextLatLng, (places, error) -> {
                    snapshot.lodging.clear();
                    snapshot.lodging.addAll(places);
                    sendToAgent(question, snapshot);
                });
            } else {
                sendToAgent(question, snapshot);
            }
        }));
    }

    private interface SnapshotReady { void run(@NonNull AssistantContextBuilder.Snapshot s); }

    private void refreshSnapshot(@Nullable SnapshotReady then) {
        String userId = userSession.getUserId();
        if (userId == null || userId.isEmpty()) {
            AssistantContextBuilder.Snapshot empty = new AssistantContextBuilder.Snapshot();
            empty.loadedOk = false;
            latestSnapshot = empty;
            if (then != null) then.run(empty);
            return;
        }
        AssistantContextBuilder.load(userId, userSession.getFullName(), snapshot -> {
            latestSnapshot = snapshot;
            if (then != null) then.run(snapshot);
        });
    }

    private void sendToAgent(String question, AssistantContextBuilder.Snapshot snapshot) {
        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser == null) {
            finishWithFallback(question, snapshot, "Your sign-in has expired. Please sign in again to use the AI assistant.");
            return;
        }

        currentUser.getIdToken(false)
                .addOnSuccessListener(result -> {
                    String idToken = result.getToken();
                    if (idToken == null || idToken.isEmpty()) {
                        finishWithFallback(question, snapshot, "I couldn't verify your sign-in.");
                        return;
                    }
                    postToN8n(question, idToken, snapshot);
                })
                .addOnFailureListener(e ->
                        finishWithFallback(question, snapshot, "I couldn't verify your sign-in."));
    }

    private void postToN8n(String question, String idToken, AssistantContextBuilder.Snapshot snapshot) {
        JSONObject body = new JSONObject();
        try {
            body.put("message", question);
            body.put("idToken", idToken);
            body.put("conversationId", conversationId);
            body.put("userId", userSession.getUserId());
            body.put("patientName", userSession.getFullName());
            body.put("currentDateTime", AppointmentDateUtils.formatIso(snapshot.now));
            body.put("today", AppointmentDateUtils.formatLongDate(snapshot.now));
            body.put("timeZone", TimeZone.getDefault().getID());
            body.put("locale", Locale.getDefault().toLanguageTag());
            if (snapshot.userLat != null && snapshot.userLng != null) {
                body.put("latitude", snapshot.userLat);
                body.put("longitude", snapshot.userLng);
            }
            body.put("context", snapshot.toJson());
            body.put("contextText", snapshot.toText());
            JSONArray hist = new JSONArray();
            for (JSONObject h : history) hist.put(h);
            body.put("history", hist);
        } catch (Exception e) {
            finishWithFallback(question, snapshot, "There was a problem preparing your question.");
            return;
        }

        Request request = new Request.Builder()
                .url(N8N_WEBHOOK_URL)
                .post(RequestBody.create(body.toString(), JSON_MEDIA_TYPE))
                .build();

        httpClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                mainHandler.post(() -> finishWithFallback(question, snapshot,
                        "I couldn't reach the CareBridge AI service."));
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                String text = response.body() != null ? response.body().string() : "";
                int code = response.code();
                boolean ok = response.isSuccessful();
                response.close();
                mainHandler.post(() -> {
                    if (!ok) {
                        String why = code == 404
                                ? "The AI workflow isn't active in n8n (HTTP 404)."
                                : "The AI service returned an error (HTTP " + code + ").";
                        finishWithFallback(question, snapshot, why);
                        return;
                    }
                    String answer = extractAnswer(text);
                    if (answer == null || answer.trim().isEmpty()) {
                        finishWithFallback(question, snapshot, "The AI service sent an empty reply.");
                        return;
                    }
                    finishWithAnswer(question, answer.trim(), null, false, snapshot, extractIntent(text));
                });
            }
        });
    }

    /** n8n failed: answer from the patient's own records when we can, so they still get help. */
    private void finishWithFallback(String question, AssistantContextBuilder.Snapshot snapshot, String reason) {
        if (isFinishing() || isDestroyed()) return;
        String local = AssistantContextBuilder.localAnswer(question, snapshot);
        if (local != null) {
            finishWithAnswer(question, local, "Answered from your saved records · " + reason, false, snapshot, null);
        } else {
            finishWithAnswer(question,
                    "Sorry, I can't answer that right now. " + reason + " Please try again in a moment.",
                    null, true, snapshot, null);
        }
    }

    private void finishWithAnswer(String question, String answer, @Nullable String note, boolean isError) {
        finishWithAnswer(question, answer, note, isError, latestSnapshot, null);
    }

    private void finishWithAnswer(String question, String answer, @Nullable String note, boolean isError,
                                  @Nullable AssistantContextBuilder.Snapshot snapshot, @Nullable String aiIntent) {
        if (isFinishing() || isDestroyed()) return;
        hideTyping();
        isBusy = false;
        setHeaderStatus("Ready to help");

        if (!isError) {
            remember("user", question);
            remember("assistant", answer);
        }
        View bubble = addAssistantBubbleView(answer, note, isError);
        TextView listenButton = bubble.findViewById(R.id.btnListen);
        if (!isError && snapshot != null) {
            AssistantActions.attach(this, bubble, question, aiIntent, snapshot, userSession,
                    this::onAccommodationSubmitted);
        }
        if (speakAnswers && !isError) speak(answer, listenButton);
    }

    /** Called when the patient sends an accommodation request from an action button. */
    private void onAccommodationSubmitted(AccommodationRequest request) {
        String msg = "Done. I've sent your request for " + request.getType().toLowerCase(Locale.US)
                + " to your care team. You'll see the status in the request window, and I can tell you when you ask.";
        View bubble = addAssistantBubbleView(msg, null, false);
        if (speakAnswers) speak(msg, bubble.findViewById(R.id.btnListen));
    }

    /** Reads {"intent": "..."} from the n8n reply, if present. */
    @Nullable
    static String extractIntent(String responseText) {
        try {
            String t = responseText == null ? "" : responseText.trim();
            Object parsed = t.startsWith("[") ? new JSONArray(t).opt(0) : new JSONObject(t);
            if (parsed instanceof JSONObject) {
                JSONObject o = (JSONObject) parsed;
                String intent = o.optString("intent", "");
                if (intent.isEmpty() && o.optJSONObject("output") != null) intent = o.optJSONObject("output").optString("intent", "");
                return intent.isEmpty() ? null : intent;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private void remember(String role, String content) {
        try {
            JSONObject o = new JSONObject();
            o.put("role", role);
            o.put("content", content);
            history.add(o);
            while (history.size() > MAX_HISTORY_MESSAGES) history.remove(0);
        } catch (Exception ignored) { }
    }

    /** Accepts {"answer": …}, {"output": …}, [{"output": …}], nested {"data": {...}} or plain text. */
    @Nullable
    static String extractAnswer(String responseText) {
        if (responseText == null) return null;
        String trimmed = responseText.trim();
        if (trimmed.isEmpty()) return null;
        try {
            Object parsed = trimmed.startsWith("[") ? new JSONArray(trimmed) : new JSONObject(trimmed);
            String found = findAnswer(parsed, 0);
            return found != null ? found : trimmed;
        } catch (Exception e) {
            return trimmed; // plain text reply
        }
    }

    @Nullable
    private static String findAnswer(Object node, int depth) {
        if (depth > 4 || node == null) return null;
        if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            return arr.length() > 0 ? findAnswer(arr.opt(0), depth + 1) : null;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            String[] keys = {"answer", "output", "response", "text", "message", "reply", "content"};
            for (String k : keys) {
                Object v = obj.opt(k);
                if (v instanceof String && !((String) v).trim().isEmpty()) return (String) v;
            }
            for (String k : new String[]{"data", "json", "result", "body"}) {
                String inner = findAnswer(obj.opt(k), depth + 1);
                if (inner != null) return inner;
            }
        }
        return null;
    }

    // =======================================================================================
    // Chat bubbles

    private void addUserBubble(String text) {
        View v = LayoutInflater.from(this).inflate(R.layout.item_chat_user, chatContainer, false);
        ((TextView) v.findViewById(R.id.tvBubbleText)).setText(text);
        appendBubble(v);
    }

    private View addAssistantBubbleView(String text, @Nullable String note, boolean isError) {
        View v = LayoutInflater.from(this).inflate(R.layout.item_chat_assistant, chatContainer, false);
        TextView body = v.findViewById(R.id.tvBubbleText);
        TextView noteView = v.findViewById(R.id.tvBubbleNote);
        TextView listen = v.findViewById(R.id.btnListen);

        body.setText(cleanForDisplay(text));
        if (note != null) {
            noteView.setText(note);
            noteView.setVisibility(View.VISIBLE);
        }
        if (isError) {
            v.findViewById(R.id.bubbleBody).setBackgroundResource(R.drawable.bg_bubble_error);
            listen.setVisibility(View.GONE);
        } else {
            listen.setOnClickListener(b -> {
                if (speakingButton == listen) {
                    stopSpeaking();
                } else {
                    speak(text, listen);
                }
            });
        }
        appendBubble(v);
        return v;
    }

    private void appendBubble(View v) {
        v.setAlpha(0f);
        v.setTranslationY(24f);
        chatContainer.addView(v);
        v.animate().alpha(1f).translationY(0f).setDuration(220).start();
        scrollToBottom();
    }

    private void showTyping() {
        hideTyping();
        typingView = LayoutInflater.from(this).inflate(R.layout.item_chat_typing, chatContainer, false);
        chatContainer.addView(typingView);
        int[] ids = {R.id.dot1, R.id.dot2, R.id.dot3};
        for (int i = 0; i < ids.length; i++) {
            View dot = typingView.findViewById(ids[i]);
            ObjectAnimator a = ObjectAnimator.ofFloat(dot, View.TRANSLATION_Y, 0f, -8f, 0f);
            a.setDuration(600);
            a.setStartDelay(i * 150L);
            a.setRepeatCount(ValueAnimator.INFINITE);
            a.start();
            typingAnimators.add(a);
        }
        scrollToBottom();
    }

    private void hideTyping() {
        for (Animator a : typingAnimators) a.cancel();
        typingAnimators.clear();
        if (typingView != null) {
            chatContainer.removeView(typingView);
            typingView = null;
        }
    }

    private void scrollToBottom() {
        scrollChat.post(() -> scrollChat.smoothScrollTo(0, chatContainer.getBottom()));
    }

    /** Light markdown clean-up so "**Dr. Lee**" or "- item" read nicely in a TextView. */
    static String cleanForDisplay(String text) {
        return text.replace("\\n", "\n")
                .replaceAll("\\*\\*(.+?)\\*\\*", "$1")
                .replaceAll("(?m)^#{1,6}\\s*", "")
                .replaceAll("(?m)^\\s*[-*]\\s+", "• ")
                .trim();
    }

    /** Removes symbols and emoji that TTS engines read out awkwardly. */
    static String cleanForSpeech(String text) {
        String s = cleanForDisplay(text)
                .replace("•", "")
                .replaceAll("[\\p{So}\\p{Cn}\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}]", "")
                .replaceAll("[*_#`>|]", "")
                .replaceAll("https?://\\S+", "the link on screen");
        return s.replaceAll("\\s+", " ").trim();
    }

    // =======================================================================================
    // Speech recognition (voice input)

    private void startListening() {
        if (isBusy) {
            Toast.makeText(this, "One moment, I'm still answering your last question.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_REQUEST_CODE);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Speech recognition isn't available on this device. You can type your question instead.",
                    Toast.LENGTH_LONG).show();
            etMessage.requestFocus();
            return;
        }

        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(recognitionListener);
        }

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());

        setListeningUi(true);
        speechRecognizer.startListening(intent);
    }

    private void stopListening() {
        if (speechRecognizer != null) speechRecognizer.stopListening();
        setListeningUi(false);
    }

    private final RecognitionListener recognitionListener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) {
            tvPartialTranscript.setText("Go ahead, I'm listening");
        }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float rmsdB) {
            float level = Math.max(0f, Math.min(1f, (rmsdB + 2f) / 12f));
            float scale = 1f + level * 0.45f;
            pulseOuter.animate().scaleX(scale).scaleY(scale).setDuration(90).start();
        }
        @Override public void onBufferReceived(byte[] buffer) { }
        @Override public void onEndOfSpeech() {
            tvPartialTranscript.append("…");
        }
        @Override public void onError(int error) {
            setListeningUi(false);
            String msg;
            switch (error) {
                case SpeechRecognizer.ERROR_NO_MATCH:
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    msg = "I didn't catch that. Tap the mic and try again.";
                    break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                    msg = "Voice recognition needs an internet connection.";
                    break;
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    msg = "Microphone permission is needed for voice questions.";
                    break;
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                    msg = "The microphone is busy. Please try again.";
                    if (speechRecognizer != null) { speechRecognizer.destroy(); speechRecognizer = null; }
                    break;
                default:
                    msg = "Voice input stopped (code " + error + "). Please try again.";
            }
            Toast.makeText(VoiceAssistantActivity.this, msg, Toast.LENGTH_SHORT).show();
        }
        @Override public void onResults(Bundle results) {
            setListeningUi(false);
            ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (matches != null && !matches.isEmpty() && !matches.get(0).trim().isEmpty()) {
                ask(capitalise(matches.get(0).trim()));
            } else {
                Toast.makeText(VoiceAssistantActivity.this, "I didn't catch that. Please try again.", Toast.LENGTH_SHORT).show();
            }
        }
        @Override public void onPartialResults(Bundle partialResults) {
            ArrayList<String> partial = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (partial != null && !partial.isEmpty() && !partial.get(0).trim().isEmpty()) {
                tvPartialTranscript.setText(capitalise(partial.get(0)));
            }
        }
        @Override public void onEvent(int eventType, Bundle params) { }
    };

    private void setListeningUi(boolean listening) {
        isListening = listening;
        listeningPanel.setVisibility(listening ? View.VISIBLE : View.GONE);
        suggestionsScroll.setVisibility(listening ? View.GONE : View.VISIBLE);
        btnMic.setBackgroundResource(listening ? R.drawable.bg_mic_button_active : R.drawable.bg_mic_button);
        btnMic.setImageResource(listening ? R.drawable.ic_stop : R.drawable.ic_mic);
        btnMic.setContentDescription(listening ? "Stop listening" : "Tap to speak");
        setHeaderStatus(listening ? "Listening…" : (isBusy ? "Thinking…" : "Ready to help"));

        if (listening) {
            pulseOuter.setAlpha(1f);
            pulseInner.setAlpha(1f);
            breathingAnimator = ObjectAnimator.ofFloat(pulseInner, View.ALPHA, 1f, 0.35f);
            breathingAnimator.setDuration(700);
            breathingAnimator.setRepeatMode(ValueAnimator.REVERSE);
            breathingAnimator.setRepeatCount(ValueAnimator.INFINITE);
            breathingAnimator.start();
        } else {
            if (breathingAnimator != null) breathingAnimator.cancel();
            pulseOuter.animate().alpha(0f).scaleX(1f).scaleY(1f).setDuration(150).start();
            pulseInner.animate().alpha(0f).setDuration(150).start();
        }
    }

    // =======================================================================================
    // Text-to-speech (spoken answers)

    private void initTextToSpeech() {
        tts = new TextToSpeech(this, status -> {
            if (status != TextToSpeech.SUCCESS || tts == null) {
                ttsReady = false;
                return;
            }
            int result = tts.setLanguage(Locale.getDefault());
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                result = tts.setLanguage(Locale.US);
            }
            ttsReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED;
            tts.setSpeechRate(AppSettings.speechRate(this));
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) {
                    mainHandler.post(() -> setHeaderStatus("Speaking…"));
                }
                @Override public void onDone(String utteranceId) {
                    mainHandler.post(() -> onSpeechFinished());
                }
                @Override public void onError(String utteranceId) {
                    mainHandler.post(() -> onSpeechFinished());
                }
                @Override public void onStop(String utteranceId, boolean interrupted) {
                    mainHandler.post(() -> onSpeechFinished());
                }
            });
        });
    }

    private void speak(String text, @Nullable TextView button) {
        if (tts == null || !ttsReady) {
            Toast.makeText(this, "Text-to-speech isn't ready on this device yet.", Toast.LENGTH_SHORT).show();
            return;
        }
        resetSpeakingButton();
        speakingButton = button;
        if (button != null) button.setText("⏹  Stop");
        Bundle params = new Bundle();
        tts.speak(cleanForSpeech(text), TextToSpeech.QUEUE_FLUSH, params, UUID.randomUUID().toString());
    }

    private void stopSpeaking() {
        if (tts != null && tts.isSpeaking()) tts.stop();
        onSpeechFinished();
    }

    private void onSpeechFinished() {
        resetSpeakingButton();
        if (!isListening && !isBusy) setHeaderStatus("Ready to help");
    }

    private void resetSpeakingButton() {
        if (speakingButton != null) speakingButton.setText("🔊  Listen");
        speakingButton = null;
    }

    private void updateSpeakerIcon() {
        btnSpeakerToggle.setImageResource(speakAnswers ? R.drawable.ic_volume_up : R.drawable.ic_volume_off);
        btnSpeakerToggle.setContentDescription(speakAnswers ? "Turn spoken answers off" : "Turn spoken answers on");
    }

    // =======================================================================================
    // Helpers & lifecycle

    private void setHeaderStatus(String status) {
        if (tvHeaderStatus != null) tvHeaderStatus.setText(status);
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(etMessage.getWindowToken(), 0);
    }

    private static String capitalise(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.substring(0, 1).toUpperCase(Locale.getDefault()) + s.substring(1);
    }

    private static String firstName(String full) {
        if (full == null) return "";
        String t = full.trim();
        int space = t.indexOf(' ');
        return space > 0 ? t.substring(0, space) : t;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == RECORD_AUDIO_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startListening();
            } else {
                Toast.makeText(this, "Microphone permission is needed for voice questions. You can still type.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isListening) stopListening();
        stopSpeaking();
    }

    @Override
    protected void onDestroy() {
        hideTyping();
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
            speechRecognizer = null;
        }
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        httpClient.dispatcher().cancelAll();
        super.onDestroy();
    }
}
