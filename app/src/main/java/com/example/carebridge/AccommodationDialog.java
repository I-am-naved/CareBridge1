package com.example.carebridge;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.ValueEventListener;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Patient form for accommodation requests, plus a live list of their past requests. */
public class AccommodationDialog extends Dialog {

    public interface OnSubmitted { void onSubmitted(AccommodationRequest request); }

    private final String userId;
    private final String patientName;
    @Nullable private final String presetType;
    @Nullable private final String presetDetails;
    @Nullable private final String presetAppointmentId;
    @Nullable private OnSubmitted onSubmitted;

    private Spinner typeSpinner, appointmentSpinner;
    private EditText detailsInput;
    private Button submit;
    private LinearLayout myRequests;
    private final List<Appointment> upcoming = new ArrayList<>();
    private DatabaseReference myRef;
    private ValueEventListener myListener;

    public AccommodationDialog(@NonNull Context context, String userId, String patientName,
                               @Nullable String presetType, @Nullable String presetDetails,
                               @Nullable String presetAppointmentId) {
        super(context);
        this.userId = FirebaseHelper.sanitizeFirebaseKey(userId);
        this.patientName = patientName == null ? "" : patientName;
        this.presetType = presetType;
        this.presetDetails = presetDetails;
        this.presetAppointmentId = presetAppointmentId;
    }

    public AccommodationDialog setOnSubmitted(OnSubmitted listener) {
        this.onSubmitted = listener;
        return this;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_accommodation);
        if (getWindow() != null) {
            getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        typeSpinner = findViewById(R.id.spinnerAccommodationType);
        appointmentSpinner = findViewById(R.id.spinnerAccommodationAppointment);
        detailsInput = findViewById(R.id.etAccommodationDetails);
        submit = findViewById(R.id.btnSubmitAccommodation);
        myRequests = findViewById(R.id.myAccommodationsContainer);
        findViewById(R.id.btnCloseAccommodation).setOnClickListener(v -> dismiss());

        ArrayAdapter<String> types = new ArrayAdapter<>(getContext(),
                android.R.layout.simple_spinner_item, AccommodationRequest.TYPES);
        types.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        typeSpinner.setAdapter(types);
        if (presetType != null) {
            for (int i = 0; i < AccommodationRequest.TYPES.length; i++) {
                if (AccommodationRequest.TYPES[i].equalsIgnoreCase(presetType)) typeSpinner.setSelection(i);
            }
        }
        if (presetDetails != null) detailsInput.setText(presetDetails);
        if (presetType == null) preselectSavedNeed(types);

        submit.setOnClickListener(v -> submitRequest());
        loadUpcomingAppointments();
        listenToMyRequests();
    }

    /** If the patient saved accessibility needs in their profile, start with the first one. */
    private void preselectSavedNeed(ArrayAdapter<String> types) {
        FirebaseHelper.getUserRef(userId).child("info").get().addOnSuccessListener(snap -> {
            ProfileInfo info = null;
            try { info = snap.getValue(ProfileInfo.class); } catch (Exception ignored) { }
            if (info == null || info.getAccessibilityNeeds().isEmpty()) return;
            String first = info.getAccessibilityNeeds().get(0);
            int pos = types.getPosition(first);
            if (pos >= 0) typeSpinner.setSelection(pos);
            if (detailsInput.getText().length() == 0 && info.getAccessibilityNeeds().size() > 1) {
                detailsInput.setHint("Saved in your profile: " + android.text.TextUtils.join(", ", info.getAccessibilityNeeds()));
            }
        });
    }

    private void loadUpcomingAppointments() {
        FirebaseHelper.getAppointmentsRef(userId).get().addOnCompleteListener(task -> {
            upcoming.clear();
            long now = System.currentTimeMillis();
            if (task.isSuccessful() && task.getResult() != null) {
                for (DataSnapshot c : task.getResult().getChildren()) {
                    Appointment a = c.getValue(Appointment.class);
                    if (a == null) continue;
                    if (a.getId() == null) a.setId(c.getKey());
                    long at = AppointmentDateUtils.parse(a);
                    if (at <= 0 || at + 86_400_000L >= now) upcoming.add(a);
                }
                Collections.sort(upcoming, (x, y) -> Long.compare(AppointmentDateUtils.parse(x), AppointmentDateUtils.parse(y)));
            }
            List<String> labels = new ArrayList<>();
            int preset = 0;
            for (int i = 0; i < upcoming.size(); i++) {
                labels.add(summary(upcoming.get(i)));
                if (upcoming.get(i).getId() != null && upcoming.get(i).getId().equals(presetAppointmentId)) preset = i;
            }
            labels.add("All my visits / general");
            ArrayAdapter<String> adapter = new ArrayAdapter<>(getContext(), android.R.layout.simple_spinner_item, labels);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            appointmentSpinner.setAdapter(adapter);
            appointmentSpinner.setSelection(preset);
        });
    }

    static String summary(Appointment a) {
        long at = AppointmentDateUtils.parse(a);
        String when = at > 0 ? new SimpleDateFormat("EEE, MMM d 'at' h:mm a", Locale.US).format(new Date(at))
                : (a.getDate() == null ? "" : a.getDate());
        return (a.getProviderName() == null ? "Appointment" : a.getProviderName()) + " · " + when;
    }

    private void submitRequest() {
        String type = (String) typeSpinner.getSelectedItem();
        String details = detailsInput.getText().toString().trim();
        if ("Other".equals(type) && details.isEmpty()) {
            detailsInput.setError("Please describe what you need");
            return;
        }
        Appointment appt = null;
        int pos = appointmentSpinner.getSelectedItemPosition();
        if (pos >= 0 && pos < upcoming.size()) appt = upcoming.get(pos);

        submit.setEnabled(false);
        submit.setText("Sending…");
        submitToFirebase(userId, patientName, type, details, appt, "appointments", (ok, req, err) -> {
            if (!ok) {
                submit.setEnabled(true);
                submit.setText("Send to my care team");
                Toast.makeText(getContext(), "Couldn't send: " + err, Toast.LENGTH_LONG).show();
                return;
            }
            detailsInput.setText("");
            submit.setEnabled(true);
            submit.setText("Send to my care team");
            Toast.makeText(getContext(), "Request sent. Your care team will update you here.", Toast.LENGTH_LONG).show();
            if (onSubmitted != null) onSubmitted.onSubmitted(req);
        });
    }

    public interface SubmitResult { void done(boolean ok, AccommodationRequest request, String error); }

    /** Writes the request for both patient and admin, and notifies the admin. Usable without the dialog. */
    public static void submitToFirebase(String userId, String patientName, String type, String details,
                                        @Nullable Appointment appointment, String source, SubmitResult result) {
        String uid = FirebaseHelper.sanitizeFirebaseKey(userId);
        DatabaseReference ref = FirebaseHelper.getAllAccommodationsRef().push();
        String id = ref.getKey();
        if (id == null) { result.done(false, null, "Could not create request"); return; }
        AccommodationRequest req = new AccommodationRequest(id, uid, patientName, type, details,
                appointment == null ? null : appointment.getId(),
                appointment == null ? "General" : summary(appointment), source, System.currentTimeMillis());

        Map<String, Object> updates = new HashMap<>();
        updates.put("/accommodation_requests/" + id, req);
        updates.put("/users/" + uid + "/accommodation_requests/" + id, req);
        DatabaseReference n = FirebaseHelper.getNotificationsRef().push();
        Map<String, Object> notif = new HashMap<>();
        notif.put("recipientId", "admin");
        notif.put("title", "Accommodation request");
        notif.put("body", (patientName.isEmpty() ? uid : patientName) + " needs: " + type);
        notif.put("status", "pending");
        notif.put("accommodationId", id);
        notif.put("timestamp", System.currentTimeMillis());
        updates.put("/notifications/" + n.getKey(), notif);

        FirebaseHelper.getRootRef().updateChildren(updates).addOnCompleteListener(t -> {
            if (t.isSuccessful()) result.done(true, req, null);
            else result.done(false, null, t.getException() == null ? "unknown error" : t.getException().getMessage());
        });
    }

    private void listenToMyRequests() {
        myRef = FirebaseHelper.getUserAccommodationsRef(userId);
        myListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                List<AccommodationRequest> list = new ArrayList<>();
                for (DataSnapshot c : snapshot.getChildren()) {
                    AccommodationRequest r = c.getValue(AccommodationRequest.class);
                    if (r != null) list.add(r);
                }
                Collections.sort(list, (a, b) -> Long.compare(b.getCreatedAt(), a.getCreatedAt()));
                renderMyRequests(list);
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {
                myRequests.removeAllViews();
                myRequests.addView(row("Couldn't load your requests: " + error.getMessage(), "#B42318"));
            }
        };
        myRef.addValueEventListener(myListener);
    }

    private void renderMyRequests(List<AccommodationRequest> list) {
        myRequests.removeAllViews();
        if (list.isEmpty()) {
            myRequests.addView(row("You haven't asked for any accommodations yet.", "#667085"));
            return;
        }
        for (AccommodationRequest r : list) {
            String status = r.getStatus() == null ? AccommodationRequest.STATUS_PENDING : r.getStatus();
            String color = AccommodationRequest.STATUS_ARRANGED.equals(status) ? "#067647"
                    : AccommodationRequest.STATUS_DECLINED.equals(status) ? "#B42318" : "#B54708";
            String label = AccommodationRequest.STATUS_ARRANGED.equals(status) ? "Arranged ✓"
                    : AccommodationRequest.STATUS_DECLINED.equals(status) ? "Not possible" : "Waiting for care team";
            StringBuilder text = new StringBuilder(r.getType()).append("\n").append(label);
            if (r.getAppointmentSummary() != null) text.append(" · ").append(r.getAppointmentSummary());
            if (r.getAdminNote() != null && !r.getAdminNote().isEmpty()) text.append("\nNote: ").append(r.getAdminNote());
            myRequests.addView(row(text.toString(), color));
        }
    }

    private TextView row(String text, String color) {
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTextColor(Color.parseColor(color));
        tv.setTextSize(14);
        int p = Math.round(10 * getContext().getResources().getDisplayMetrics().density);
        tv.setPadding(p, p, p, p);
        tv.setBackgroundResource(R.drawable.bg_input);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = p / 2;
        tv.setLayoutParams(lp);
        return tv;
    }

    @Override
    public void dismiss() {
        if (myRef != null && myListener != null) myRef.removeEventListener(myListener);
        super.dismiss();
    }
}
