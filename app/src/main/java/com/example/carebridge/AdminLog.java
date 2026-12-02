package com.example.carebridge;

import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.ServerValue;

import java.util.HashMap;
import java.util.Map;

/**
 * Records what the admin does, so the Admin Profile can show "My activity".
 *
 * Saved under /users/{adminId}/activity/{pushId} = { type, text, timestamp }
 * and running totals under /users/{adminId}/stats/{type}.
 * Both live inside the admin's own user record, which the database rules
 * already let the signed-in admin write.
 */
public final class AdminLog {

    public static final String OFFER_SENT = "OFFER_SENT";
    public static final String REQUEST_ARRANGED = "REQUEST_ARRANGED";
    public static final String REQUEST_DECLINED = "REQUEST_DECLINED";
    public static final String TASK_ASSIGNED = "TASK_ASSIGNED";
    public static final String TASK_VERIFIED = "TASK_VERIFIED";
    public static final String DOCTOR_UPDATED = "DOCTOR_UPDATED";
    public static final String PROFILE_UPDATED = "PROFILE_UPDATED";
    public static final String PASSWORD_CHANGED = "PASSWORD_CHANGED";

    private AdminLog() { }

    /** Adds one entry to the admin's activity log and bumps that type's counter. */
    public static void log(String adminUserId, String type, String text) {
        if (adminUserId == null || adminUserId.trim().isEmpty()) return;
        DatabaseReference me = FirebaseHelper.getUserRef(FirebaseHelper.sanitizeFirebaseKey(adminUserId));
        DatabaseReference entry = me.child("activity").push();

        Map<String, Object> updates = new HashMap<>();
        Map<String, Object> item = new HashMap<>();
        item.put("type", type);
        item.put("text", text);
        item.put("timestamp", ServerValue.TIMESTAMP);
        updates.put("activity/" + entry.getKey(), item);
        updates.put("stats/" + type, ServerValue.increment(1));
        me.updateChildren(updates);
    }
}
