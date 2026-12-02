package com.example.carebridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import android.widget.ImageView;

import androidx.annotation.Nullable;

/**
 * Per-device preferences: text size, which notifications to show, and voice settings.
 * Text size is applied by each screen in attachBaseContext via {@link #wrap(Context)}.
 */
public final class AppSettings {

    private static final String PREFS = "CareBridgeSettings";
    private static final String ASSISTANT_PREFS = "CareBridgeAssistant";   // shared with VoiceAssistantActivity

    public static final String KEY_TEXT_SCALE = "textScale";
    public static final String KEY_NOTIFY_OFFERS = "notifyOffers";
    public static final String KEY_NOTIFY_TASKS = "notifyTasks";
    public static final String KEY_NOTIFY_ACCOMMODATIONS = "notifyAccommodations";
    public static final String KEY_NOTIFY_GENERAL = "notifyGeneral";
    public static final String KEY_SPEECH_RATE = "speechRate";
    public static final String KEY_SPEAK_ANSWERS = "speakAnswers";

    public static final float[] TEXT_SCALES = {1.0f, 1.15f, 1.3f};
    public static final String[] TEXT_SCALE_LABELS = {"Normal", "Large", "Extra large"};

    private AppSettings() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- Text size --------------------------------------------------------------------

    public static float textScale(Context c) {
        return prefs(c).getFloat(KEY_TEXT_SCALE, 1.0f);
    }

    public static void setTextScale(Context c, float scale) {
        prefs(c).edit().putFloat(KEY_TEXT_SCALE, scale).apply();
    }

    /** Returns a context whose font scale includes the user's chosen text size. */
    public static Context wrap(Context base) {
        float scale = textScale(base);
        if (Math.abs(scale - 1.0f) < 0.01f) return base;
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.fontScale = config.fontScale * scale;
        return base.createConfigurationContext(config);
    }

    // ---- Notifications ----------------------------------------------------------------

    public static boolean isEnabled(Context c, String key) {
        return prefs(c).getBoolean(key, true);
    }

    public static void setEnabled(Context c, String key, boolean enabled) {
        prefs(c).edit().putBoolean(key, enabled).apply();
    }

    /** Which setting controls a notification, based on what it's about. */
    public static String keyForNotification(@Nullable String type, @Nullable String offerId,
                                            @Nullable String taskId, @Nullable String accommodationId) {
        if ("accommodation".equalsIgnoreCase(type) || accommodationId != null) return KEY_NOTIFY_ACCOMMODATIONS;
        if (taskId != null) return KEY_NOTIFY_TASKS;
        if (offerId != null) return KEY_NOTIFY_OFFERS;
        return KEY_NOTIFY_GENERAL;
    }

    // ---- Voice --------------------------------------------------------------------------

    public static float speechRate(Context c) {
        return prefs(c).getFloat(KEY_SPEECH_RATE, 0.95f);
    }

    public static void setSpeechRate(Context c, float rate) {
        prefs(c).edit().putFloat(KEY_SPEECH_RATE, rate).apply();
    }

    public static boolean speakAnswers(Context c) {
        return c.getSharedPreferences(ASSISTANT_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SPEAK_ANSWERS, true);
    }

    public static void setSpeakAnswers(Context c, boolean on) {
        c.getSharedPreferences(ASSISTANT_PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SPEAK_ANSWERS, on).apply();
    }

    // ---- Profile photo ------------------------------------------------------------------

    @Nullable
    public static Bitmap decodePhoto(@Nullable String base64) {
        if (base64 == null || base64.isEmpty()) return null;
        try {
            byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception e) {
            return null;
        }
    }

    /** Loads the user's photo into a round ImageView (keeps the default icon if there is none). */
    public static void loadPhotoInto(String userId, ImageView target, int defaultPaddingPx) {
        if (userId == null || userId.isEmpty() || target == null) return;
        FirebaseHelper.getUserRef(userId).child("profilePicture").get().addOnSuccessListener(snap -> {
            Bitmap bmp = decodePhoto(snap.getValue(String.class));
            if (bmp != null) {
                target.setPadding(0, 0, 0, 0);
                target.setImageBitmap(bmp);
            } else {
                target.setPadding(defaultPaddingPx, defaultPaddingPx, defaultPaddingPx, defaultPaddingPx);
                target.setImageResource(R.drawable.ic_nav_profile);
            }
        });
    }
}
