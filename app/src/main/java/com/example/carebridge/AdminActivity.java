package com.example.carebridge;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.ValueEventListener;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class AdminActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppSettings.wrap(base));
    }
    private LinearLayout doctorsContainer, adminOffersTrackerContainer;
    private TextView doctorsEmptyText, adminOffersEmptyText;
    private Spinner adminDoctorSpinner;
    private EditText adminPatientIdInput, adminDeptInput, adminSlot1Input, adminSlot2Input;
    private final List<Doctor> availableDoctors = new ArrayList<>();
    private final List<Doctor> spinnerDoctors = new ArrayList<>();
    private ValueEventListener doctorsListener, offersListener, notificationsListener, accommodationsListener;
    private com.google.firebase.database.Query adminNotificationsQuery;
    private LinearLayout accommodationsContainer;
    private final List<User> patients = new ArrayList<>();
    private String selectedPatientId = null;

    // --- Organized admin view: tabs, offer filters, summary tiles ---
    private static final String F_UPCOMING = "UPCOMING", F_AWAITING = "AWAITING",
            F_PAST = "PAST", F_CLOSED = "CLOSED", F_ALL = "ALL", F_CHECKEDIN = "CHECKEDIN";
    private static final long ONE_HOUR = 3_600_000L;
    private static final String EXTRA_OPEN_TAB = "openTab";
    private final Map<String, Boolean> adminSettings = new HashMap<>();
    private DatabaseReference adminSettingsRef;
    private ValueEventListener adminSettingsListener;
    private final List<AppointmentOffer> allOffers = new ArrayList<>();
    private final List<AccommodationRequest> allRequests = new ArrayList<>();
    private String offerFilter = F_UPCOMING;
    private boolean showResolvedRequests = false;
    private boolean firstRequestsLoad = true;
    private final java.util.Set<String> collapsedPatients = new java.util.HashSet<>();
    private MaterialButtonToggleGroup adminTabs;
    private ChipGroup offerFilterGroup;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_admin);

        UserSession session = new UserSession(this);
        if (!session.isLoggedIn() || !session.isAdmin()) {
            Toast.makeText(this, "Administrator access required.", Toast.LENGTH_LONG).show();
            FirebaseAuth.getInstance().signOut();
            session.logoutUser();
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        
        // Simulating the backend push notification delivery for testing purposes:
        // We listen to /notifications/ where recipientId == "admin" and status == "pending"
        notificationsListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (isFinishing()) return;
                for (DataSnapshot child : snapshot.getChildren()) {
                    String recipientId = child.child("recipientId").getValue(String.class);
                    String status = child.child("status").getValue(String.class);
                    if ("admin".equals(recipientId) && "pending".equals(status)) {
                        // The admin turned this kind of alert off in My profile → mark it seen, don't show it.
                        if (!adminWantsAlert(child)) {
                            child.getRef().child("status").setValue("delivered");
                            continue;
                        }
                        String title = child.child("title").getValue(String.class);
                        String body = child.child("body").getValue(String.class);
                        
                        Intent intent = new Intent(AdminActivity.this, AdminActivity.class);
                        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        // Tapping the notification opens the right tab.
                        intent.putExtra(EXTRA_OPEN_TAB, child.hasChild("accommodationId") ? "requests" : "offers");

                        NotificationHelper.showNotification(
                                AdminActivity.this,
                                title != null ? title : "CareBridge Admin",
                                body != null ? body : "You have a new update.",
                                intent
                        );
                        
                        // Mark as delivered
                        child.getRef().child("status").setValue("delivered");
                    }
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {}
        };
        // Only this admin's notifications, not every patient's.
        adminNotificationsQuery = FirebaseHelper.getNotificationsRef().orderByChild("recipientId").equalTo("admin");
        adminNotificationsQuery.addValueEventListener(notificationsListener);
        // Keep the admin's notification switches (saved from My profile) up to date.
        adminSettingsRef = FirebaseHelper.getUserRef(FirebaseHelper.sanitizeFirebaseKey(adminId())).child("settings");
        adminSettingsListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot s) {
                adminSettings.clear();
                for (DataSnapshot c : s.getChildren()) {
                    Boolean v = c.getValue(Boolean.class);
                    if (v != null) adminSettings.put(c.getKey(), v);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) { }
        };
        adminSettingsRef.addValueEventListener(adminSettingsListener);

        doctorsContainer = findViewById(R.id.doctorsContainer);
        doctorsEmptyText = findViewById(R.id.doctorsEmptyText);
        adminDoctorSpinner = findViewById(R.id.adminDoctorSpinner);
        adminPatientIdInput = findViewById(R.id.adminPatientIdInput);
        adminDeptInput = findViewById(R.id.adminDeptInput);
        adminSlot1Input = findViewById(R.id.adminSlot1Input);
        adminSlot2Input = findViewById(R.id.adminSlot2Input);
        adminOffersTrackerContainer = findViewById(R.id.adminOffersTrackerContainer);
        adminOffersEmptyText = findViewById(R.id.adminOffersEmptyText);

        Button backButton = findViewById(R.id.adminBackButton);
        Button sendOfferButton = findViewById(R.id.sendOfferButton);

        if (backButton != null) backButton.setOnClickListener(v -> finish());
        View profileButton = findViewById(R.id.adminProfileButton);
        if (profileButton != null) profileButton.setOnClickListener(v ->
                startActivity(new Intent(this, AdminProfileActivity.class)));
        if (sendOfferButton != null) sendOfferButton.setOnClickListener(v -> sendOfferToPatient());

        accommodationsContainer = findViewById(R.id.adminAccommodationsContainer);
        setupTabsAndFilters();
        adminPatientIdInput.setOnClickListener(v -> choosePatient());
        adminSlot1Input.setOnClickListener(v -> pickSlot(adminSlot1Input));
        adminSlot2Input.setOnClickListener(v -> pickSlot(adminSlot2Input));
        adminSlot2Input.setOnLongClickListener(v -> { adminSlot2Input.setText(""); return true; });

        // Android 13+: the admin may log in on a fresh install without ever seeing the patient
        // home screen (which is where the permission used to be requested), so ask here too.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                   != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 102);
        }
        openTabFromIntent(getIntent());

        FirebaseHelper.seedDoctorsIfEmpty();
        listenForDoctors();
        listenForOffers();
        loadPatients();
        listenForAccommodations();
    }

    private void listenForDoctors() {
        doctorsListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                availableDoctors.clear();
                for (DataSnapshot child : snapshot.getChildren()) {
                    Doctor doctor = child.getValue(Doctor.class);
                    if (doctor != null) {
                        if (doctor.getId() == null) doctor.setId(child.getKey());
                        availableDoctors.add(doctor);
                    }
                }
                renderDoctors();
                populateDoctorSpinner();
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {
                toast("Unable to load doctors: " + error.getMessage());
            }
        };
        FirebaseHelper.getDoctorsRef().addValueEventListener(doctorsListener);
    }

    private void renderDoctors() {
        doctorsContainer.removeAllViews();
        if (availableDoctors.isEmpty()) {
            if (doctorsEmptyText != null) {
                doctorsEmptyText.setText("No doctors are available yet.");
                doctorsContainer.addView(doctorsEmptyText);
            }
            return;
        }
        for (Doctor doctor : availableDoctors) {
            View row = LayoutInflater.from(this).inflate(R.layout.item_doctor_row, doctorsContainer, false);
            TextView name = row.findViewById(R.id.docName);
            TextView specialty = row.findViewById(R.id.docSpecialty);
            TextView schedule = row.findViewById(R.id.docSchedule);
            TextView status = row.findViewById(R.id.docStatusBadge);
            if (name != null) name.setText(doctor.getName());
            if (specialty != null) specialty.setText(doctor.getSpecialty() + " • " + doctor.getLocation());
            if (schedule != null) schedule.setText(doctor.getScheduleSummary());
            if (status != null) {
                status.setText(doctor.isAvailable() ? "Available" : "Unavailable");
                stylePill(status, doctor.isAvailable() ? 0xFF067647 : 0xFFB42318,
                        doctor.isAvailable() ? 0xFFECFDF3 : 0xFFFEF3F2);
            }
            if (specialty != null && doctor.getAddress() != null && !doctor.getAddress().isEmpty()) {
                specialty.setText(doctor.getSpecialty() + " • " + doctor.getLocation() + "\n📍 " + doctor.getAddress());
            } else if (specialty != null) {
                specialty.setText(doctor.getSpecialty() + " • " + doctor.getLocation() + "\n📍 No street address yet. Tap to add one");
            }
            row.setOnClickListener(v -> editDoctor(doctor));
            doctorsContainer.addView(row);
        }
    }

    private void populateDoctorSpinner() {
        spinnerDoctors.clear();
        List<String> names = new ArrayList<>();
        for (Doctor doctor : availableDoctors) {
            if (doctor.isAvailable()) {
                spinnerDoctors.add(doctor);
                names.add(doctor.getName() + " (" + doctor.getSpecialty() + ")");
            }
        }
        if (names.isEmpty()) names.add("No available doctors");
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        adminDoctorSpinner.setAdapter(adapter);
    }

    private void sendOfferToPatient() {
        String patientId = selectedPatientId != null ? selectedPatientId
                : adminPatientIdInput.getText().toString().trim().toLowerCase();
        String department = adminDeptInput.getText().toString().trim();
        String slot1 = adminSlot1Input.getText().toString().trim();
        String slot2 = adminSlot2Input.getText().toString().trim();

        if (patientId.isEmpty()) { toast("Choose a patient first."); return; }
        if (spinnerDoctors.isEmpty() || adminDoctorSpinner.getSelectedItemPosition() < 0) {
            toast("There are no available doctors to select."); return;
        }
        List<String> slots = new ArrayList<>();
        if (!slot1.isEmpty()) slots.add(slot1);
        if (!slot2.isEmpty()) slots.add(slot2);
        if (slots.isEmpty()) { toast("Enter at least one available appointment date and time."); return; }
        if (slots.size() != new java.util.HashSet<>(slots).size()) { toast("Remove duplicate time slots."); return; }

        Doctor doctor = spinnerDoctors.get(adminDoctorSpinner.getSelectedItemPosition());
        if (department.isEmpty()) department = doctor.getSpecialty() + " consultation";

        String safePatientId = FirebaseHelper.sanitizeFirebaseKey(patientId);
        DatabaseReference patientRef = FirebaseHelper.getUserRef(safePatientId);
        findPatientAndSaveOffer(patientRef, safePatientId, doctor, department, slots);
    }

    private void findPatientAndSaveOffer(DatabaseReference patientRef, String patientId,
                                         Doctor doctor, String department, List<String> slots) {
        patientRef.addListenerForSingleValueEvent(new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (!snapshot.exists()) {
                    toast("Patient not found. Check the User ID.");
                    return;
                }
                User patient = snapshot.getValue(User.class);
                if (patient == null) {
                    toast("Patient profile could not be read.");
                    return;
                }
                String patientName = patient.getFullName() == null ? patientId : patient.getFullName();
                DatabaseReference rootOfferRef = FirebaseHelper.getAllOffersRef().push();
                String offerId = rootOfferRef.getKey();
                if (offerId == null) { toast("Could not create appointment offer."); return; }

                AppointmentOffer offer = new AppointmentOffer(
                        offerId, patientId, patientName, doctor.getId(), doctor.getName(),
                        department, doctor.getLocation(), "PENDING", slots, System.currentTimeMillis());
                offer.setAddress(doctor.getAddress());

                Map<String, Object> updates = new HashMap<>();
                updates.put("/appointment_offers/" + offerId, offer);
                updates.put("/users/" + patientId + "/appointment_offers/" + offerId, offer);

                // Create a notification request in the database for Cloud Functions/backend to process
                String notificationId = FirebaseHelper.getRootRef().child("notifications").push().getKey();
                if (notificationId != null) {
                    Map<String, Object> notifReq = new HashMap<>();
                    notifReq.put("recipientId", patientId);
                    notifReq.put("title", "New Appointment Offer");
                    notifReq.put("body", "You have a new appointment offer from " + doctor.getName());
                    notifReq.put("offerId", offerId);
                    notifReq.put("status", "pending");
                    notifReq.put("timestamp", System.currentTimeMillis());
                    updates.put("/notifications/" + notificationId, notifReq);
                }

                FirebaseHelper.getRootRef().updateChildren(updates).addOnCompleteListener(task -> {
                    if (task.isSuccessful()) {
                        toast("Appointment offer sent to " + patientName + ". It is waiting for the patient's selection.");
                        AdminLog.log(adminId(), AdminLog.OFFER_SENT,
                                "Sent an offer to " + patientName + " with " + doctor.getName());
                        adminDeptInput.setText("");
                        adminPatientIdInput.setText("");
                        selectedPatientId = null;
                        adminSlot1Input.setText("");
                        adminSlot2Input.setText("");
                        // Show the admin where the new offer lives now.
                        showTab(R.id.tabOffers);
                        selectOfferFilter(F_AWAITING);
                    } else {
                        String message = task.getException() == null ? "Unknown error" : task.getException().getMessage();
                        toast("Could not send offer: " + message);
                    }
                });
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {
                toast("Could not verify patient: " + error.getMessage());
            }
        });
    }

    private void listenForOffers() {
        offersListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                List<AppointmentOffer> offers = new ArrayList<>();
                for (DataSnapshot child : snapshot.getChildren()) {
                    AppointmentOffer offer = child.getValue(AppointmentOffer.class);
                    if (offer != null) {
                        if (offer.getId() == null) offer.setId(child.getKey());
                        offers.add(offer);
                    }
                }
                offers.sort((a, b) -> Long.compare(b.getTimestamp(), a.getTimestamp()));
                renderOffers(offers);
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {
                toast("Unable to load offer updates: " + error.getMessage());
            }
        };
        FirebaseHelper.getAllOffersRef().addValueEventListener(offersListener);
    }

    private void renderOffers(List<AppointmentOffer> offers) {
        allOffers.clear();
        allOffers.addAll(offers);
        updateSummary();
        renderOfferList();
    }

    /** Which filter bucket an offer belongs to. */
    private String categoryOf(AppointmentOffer offer, long now) {
        String state = safe(offer.getStatus(), "PENDING").toUpperCase();
        if ("PENDING".equals(state) || "AVAILABLE".equals(state)) return F_AWAITING;
        if ("CONFIRMED".equals(state)) {
            long at = AppointmentDateUtils.parseSlot(safe(offer.getBookedSlot(), ""));
            return (at > 0 && at + ONE_HOUR < now) ? F_PAST : F_UPCOMING;
        }
        return F_CLOSED; // declined, expired, anything else
    }

    private long visitTime(AppointmentOffer offer) {
        long at = AppointmentDateUtils.parseSlot(safe(offer.getBookedSlot(), ""));
        return at > 0 ? at : 0;
    }

    /** Shows only the offers in the selected filter, sorted the way an admin needs them. */
    private void renderOfferList() {
        long now = System.currentTimeMillis();
        Map<String, Integer> counts = new HashMap<>();
        List<AppointmentOffer> shown = new ArrayList<>();
        for (AppointmentOffer o : allOffers) {
            String cat = categoryOf(o, now);
            counts.put(cat, counts.getOrDefault(cat, 0) + 1);
            boolean checkedIn = F_UPCOMING.equals(cat) && o.isPatientCheckedIn();
            if (checkedIn) counts.put(F_CHECKEDIN, counts.getOrDefault(F_CHECKEDIN, 0) + 1);
            if (F_CHECKEDIN.equals(offerFilter) ? checkedIn
                    : (F_ALL.equals(offerFilter) || cat.equals(offerFilter))) shown.add(o);
        }
        setChipText(R.id.chipUpcoming, "Upcoming", counts.getOrDefault(F_UPCOMING, 0));
        setChipText(R.id.chipCheckedIn, "Checked in", counts.getOrDefault(F_CHECKEDIN, 0));
        setChipText(R.id.chipAwaiting, "Awaiting reply", counts.getOrDefault(F_AWAITING, 0));
        setChipText(R.id.chipPast, "Past", counts.getOrDefault(F_PAST, 0));
        setChipText(R.id.chipClosed, "Declined", counts.getOrDefault(F_CLOSED, 0));
        setChipText(R.id.chipAll, "All", allOffers.size());

        if (F_UPCOMING.equals(offerFilter) || F_CHECKEDIN.equals(offerFilter)) {
            // Soonest visit first; unknown dates last.
            shown.sort((a, b) -> Long.compare(visitTime(a) == 0 ? Long.MAX_VALUE : visitTime(a),
                                              visitTime(b) == 0 ? Long.MAX_VALUE : visitTime(b)));
        } else if (F_PAST.equals(offerFilter)) {
            shown.sort((a, b) -> Long.compare(visitTime(b), visitTime(a))); // most recent first
        } else {
            shown.sort((a, b) -> Long.compare(b.getTimestamp(), a.getTimestamp())); // newest sent first
        }

        adminOffersTrackerContainer.removeAllViews();
        if (shown.isEmpty()) {
            String msg;
            switch (offerFilter) {
                case F_UPCOMING: msg = "No upcoming confirmed visits."; break;
                case F_CHECKEDIN: msg = "No patients have checked in for an upcoming visit."; break;
                case F_AWAITING: msg = "No offers are waiting for a patient reply."; break;
                case F_PAST:     msg = "No past visits yet."; break;
                case F_CLOSED:   msg = "No declined or expired offers."; break;
                default:         msg = "No appointment offers have been sent. Use the New offer tab to send one.";
            }
            if (adminOffersEmptyText != null) {
                adminOffersEmptyText.setText(msg);
                adminOffersTrackerContainer.addView(adminOffersEmptyText);
            }
            return;
        }
        // Group the visits by patient, keeping the filter's order (e.g. soonest visit first).
        java.util.LinkedHashMap<String, List<AppointmentOffer>> byPatient = new java.util.LinkedHashMap<>();
        for (AppointmentOffer o : shown) {
            String key = safe(o.getUserId(), safe(o.getPatientName(), "unknown"));
            List<AppointmentOffer> list = byPatient.get(key);
            if (list == null) { list = new ArrayList<>(); byPatient.put(key, list); }
            list.add(o);
        }
        for (Map.Entry<String, List<AppointmentOffer>> e : byPatient.entrySet()) {
            adminOffersTrackerContainer.addView(buildPatientGroup(e.getKey(), e.getValue(), now));
        }
    }

    /** One card per patient: name, a one-line summary, a Tasks button, and their visits inside. */
    private View buildPatientGroup(String patientKey, List<AppointmentOffer> visits, long now) {
        View group = LayoutInflater.from(this).inflate(R.layout.item_admin_patient_group, adminOffersTrackerContainer, false);
        AppointmentOffer first = visits.get(0);
        String name = safe(first.getPatientName(), safe(first.getUserId(), "Patient"));

        TextView avatar = group.findViewById(R.id.groupAvatar);
        TextView nameView = group.findViewById(R.id.groupName);
        TextView summary = group.findViewById(R.id.groupSummary);
        LinearLayout list = group.findViewById(R.id.groupOffers);
        android.widget.ImageView chevron = group.findViewById(R.id.groupChevron);

        avatar.setText(name.substring(0, 1).toUpperCase(java.util.Locale.US));
        nameView.setText(name);
        summary.setText(groupSummary(visits, now));

        View tasks = group.findViewById(R.id.groupTasksButton);
        String userId = first.getUserId();
        if (userId == null || userId.trim().isEmpty()) tasks.setVisibility(View.GONE);
        else tasks.setOnClickListener(v -> new TasksDialog(this, userId).show());

        for (AppointmentOffer offer : visits) list.addView(buildVisitCard(offer, categoryOf(offer, now), now, list));

        // Tap the header to fold a patient away; remembered while the screen is open.
        boolean collapsed = collapsedPatients.contains(patientKey);
        list.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        chevron.setRotation(collapsed ? -90f : 0f);
        group.findViewById(R.id.groupHeader).setOnClickListener(v -> {
            boolean nowCollapsed = !collapsedPatients.remove(patientKey);
            if (nowCollapsed) collapsedPatients.add(patientKey);
            list.setVisibility(nowCollapsed ? View.GONE : View.VISIBLE);
            chevron.animate().rotation(nowCollapsed ? -90f : 0f).setDuration(150).start();
        });
        return group;
    }

    /** e.g. "2 upcoming visits · next tomorrow" */
    private String groupSummary(List<AppointmentOffer> visits, long now) {
        int n = visits.size();
        switch (offerFilter) {
            case F_UPCOMING: {
                String s = n + (n == 1 ? " upcoming visit" : " upcoming visits");
                long next = visitTime(visits.get(0));
                return next > 0 ? s + "  ·  next " + AppointmentDateUtils.relativeDay(next, now) : s;
            }
            case F_CHECKEDIN: {
                long next = visitTime(visits.get(0));
                String s = "Checked in for " + n + (n == 1 ? " visit" : " visits");
                return next > 0 ? s + "  ·  " + AppointmentDateUtils.relativeDay(next, now) : s;
            }
            case F_AWAITING: return n + (n == 1 ? " offer awaiting reply" : " offers awaiting reply");
            case F_PAST:     return n + (n == 1 ? " past visit" : " past visits");
            case F_CLOSED:   return n + (n == 1 ? " declined or expired offer" : " declined or expired offers");
            default:         return n + (n == 1 ? " offer" : " offers");
        }
    }

    private View buildVisitCard(AppointmentOffer offer, String category, long now, LinearLayout parent) {
            View card = LayoutInflater.from(this).inflate(R.layout.item_admin_offer_card, parent, false);
            TextView patient = card.findViewById(R.id.adminOfferPatient);
            TextView provider = card.findViewById(R.id.adminOfferProviderDept);
            TextView details = card.findViewById(R.id.adminOfferDetails);
            TextView status = card.findViewById(R.id.adminOfferStatusBadge);
            TextView checkinStatus = card.findViewById(R.id.adminOfferCheckinStatus);
            
            // Inside a patient card, each visit is labelled by its doctor.
            if (patient != null) patient.setText(safe(offer.getProviderName(), "Doctor"));
            if (provider != null) provider.setText(safe(offer.getDepartment(), "Consultation"));
            String state = safe(offer.getStatus(), "PENDING").toUpperCase();
            if (status != null) {
                if (F_PAST.equals(category)) {
                    status.setText("Past visit");
                    stylePill(status, 0xFF475467, 0xFFF2F4F7);
                } else if (F_AWAITING.equals(category)) {
                    status.setText("Awaiting reply");
                    stylePill(status, 0xFFB54708, 0xFFFEF6E7);
                } else {
                    status.setText(titleCase(state));
                    switch (state) {
                        case "CONFIRMED": stylePill(status, 0xFF067647, 0xFFECFDF3); break;
                        case "DECLINED":  stylePill(status, 0xFFB42318, 0xFFFEF3F2); break;
                        default:          stylePill(status, 0xFF475467, 0xFFF2F4F7); break;
                    }
                }
            }

            if (checkinStatus != null) {
                checkinStatus.setVisibility(offer.isPatientCheckedIn() ? View.VISIBLE : View.GONE);
            }
            if (details != null) {
                if ("CONFIRMED".equals(state)) {
                    long at = visitTime(offer);
                    String when = safe(offer.getBookedSlot(), "Confirmed slot");
                    if (at > 0) when += "  ·  " + AppointmentDateUtils.relativeDay(at, now);
                    details.setText(when);
                    Button btnAssignTask = card.findViewById(R.id.btnAssignTask);
                    // Prep tasks only make sense before the visit.
                    if (btnAssignTask != null && !F_PAST.equals(category)) {
                        btnAssignTask.setVisibility(View.VISIBLE);
                        btnAssignTask.setOnClickListener(v -> showAssignTaskDialog(offer));
                    }
                    // "Review tasks" now lives once on the patient header, not on every visit.
                }
                else if ("DECLINED".equals(state)) details.setText("Patient declined this offer.");
                else if ("EXPIRED".equals(state)) details.setText("This offer has expired.");
                else details.setText("Times offered: " + (offer.getAvailableSlots() == null ? "Not provided" : android.text.TextUtils.join("  or  ", offer.getAvailableSlots())));
            }
            return card;
    }

    private void showAssignTaskDialog(AppointmentOffer offer) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = 40;
        form.setPadding(pad, 20, pad, 0);

        EditText titleInput = new EditText(this);
        titleInput.setHint("Task Title (e.g. Bring Medical Records)");
        form.addView(titleInput);

        EditText descInput = new EditText(this);
        descInput.setHint("Instructions");
        form.addView(descInput);

        EditText reasonInput = new EditText(this);
        reasonInput.setHint("Reason (Why is this needed?)");
        form.addView(reasonInput);

        TextView dueInput = new TextView(this);
        String dateOnly = safe(offer.getBookedSlot(), "").split(" at ")[0].trim();
        dueInput.setText(dateOnly.isEmpty() ? "Select Due Date" : dateOnly);
        dueInput.setTextSize(16);
        dueInput.setPadding(0, 20, 0, 20);
        dueInput.setOnClickListener(v -> {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            new android.app.DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
                cal.set(year, month, dayOfMonth);
                dueInput.setText(new java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.US).format(cal.getTime()));
            }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH)).show();
        });
        form.addView(dueInput);

        new android.app.AlertDialog.Builder(this)
                .setTitle("Assign Prep Task")
                .setView(form)
                .setPositiveButton("Assign", (dialog, which) -> {
                    String title = titleInput.getText().toString().trim();
                    if (title.isEmpty()) {
                        toast("Task title is required.");
                        return;
                    }
                    String dueDate = dueInput.getText().toString().trim();
                    if ("Select Due Date".equals(dueDate)) dueDate = "";
                    assignTaskToPatient(offer, title, descInput.getText().toString().trim(), 
                                        reasonInput.getText().toString().trim(), dueDate);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void assignTaskToPatient(AppointmentOffer offer, String title, String desc, String reason, String dueDate) {
        String patientId = offer.getUserId();
        DatabaseReference tasksRef = FirebaseHelper.getTasksRef(patientId);
        String taskId = tasksRef.push().getKey();
        if (taskId == null) return;

        UserSession session = new UserSession(this);
        String adminName = session.getFullName().isEmpty() ? "Care Coordinator" : session.getFullName();

        CareTask task = new CareTask(taskId, patientId, title, desc, reason, adminName, offer.getId(), dueDate, "PENDING", System.currentTimeMillis());
        
        Map<String, Object> updates = new HashMap<>();
        updates.put("/users/" + patientId + "/tasks/" + taskId, task);

        // Notify patient
        String notificationId = FirebaseHelper.getRootRef().child("notifications").push().getKey();
        if (notificationId != null) {
            Map<String, Object> notifReq = new HashMap<>();
            notifReq.put("recipientId", patientId);
            notifReq.put("title", "New Care Task");
            notifReq.put("body", "You have a new task assigned for your upcoming appointment with " + offer.getProviderName());
            notifReq.put("offerId", offer.getId());
            notifReq.put("taskId", taskId);
            notifReq.put("status", "pending");
            notifReq.put("timestamp", System.currentTimeMillis());
            updates.put("/notifications/" + notificationId, notifReq);
        }

        FirebaseHelper.getRootRef().updateChildren(updates).addOnCompleteListener(t -> {
            if (t.isSuccessful()) {
                toast("Task assigned successfully.");
                AdminLog.log(adminId(), AdminLog.TASK_ASSIGNED,
                        "Assigned “" + title + "” to " + safe(offer.getPatientName(), patientId));
            } else {
                toast("Failed to assign task.");
            }
        });
    }

    // ---------------------------------------------------------------------------------------
    // Patient picker

    private void loadPatients() {
        FirebaseHelper.getUsersRef().get().addOnCompleteListener(task -> {
            patients.clear();
            if (task.isSuccessful() && task.getResult() != null) {
                for (DataSnapshot c : task.getResult().getChildren()) {
                    User u;
                    try { u = c.getValue(User.class); } catch (Exception e) { u = null; }
                    if (u == null || "admin".equalsIgnoreCase(c.getKey()) || "admin".equalsIgnoreCase(u.getRole())) continue;
                    u.setUserId(c.getKey());
                    patients.add(u);
                }
                patients.sort((a, b) -> safe(a.getFullName(), a.getUserId()).compareToIgnoreCase(safe(b.getFullName(), b.getUserId())));
            }
        });
    }

    private void choosePatient() {
        if (patients.isEmpty()) {
            toast("No patients found yet. Patients appear here after they create an account.");
            loadPatients();
            return;
        }
        String[] labels = new String[patients.size()];
        for (int i = 0; i < patients.size(); i++) {
            User u = patients.get(i);
            labels[i] = safe(u.getFullName(), u.getUserId()) + "  (" + u.getUserId() + ")"
                    + (u.getEmail() == null ? "" : "\n" + u.getEmail());
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("Choose a patient")
                .setItems(labels, (d, which) -> {
                    User u = patients.get(which);
                    selectedPatientId = u.getUserId();
                    adminPatientIdInput.setText(safe(u.getFullName(), u.getUserId()) + " (" + u.getUserId() + ")");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------------------------------------------------------------------------------------
    // Date + time picker → "Nov 28, 2026 at 2:00 PM" (one consistent format the app can read)

    private void pickSlot(EditText target) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.add(java.util.Calendar.DAY_OF_MONTH, 1);
        android.app.DatePickerDialog dp = new android.app.DatePickerDialog(this, (view, y, m, d) -> {
            cal.set(y, m, d);
            new android.app.TimePickerDialog(this, (tv, hour, minute) -> {
                cal.set(java.util.Calendar.HOUR_OF_DAY, hour);
                cal.set(java.util.Calendar.MINUTE, minute);
                target.setText(new java.text.SimpleDateFormat("MMM d, yyyy 'at' h:mm a", java.util.Locale.US)
                        .format(cal.getTime()));
            }, 10, 0, false).show();
        }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH));
        dp.getDatePicker().setMinDate(System.currentTimeMillis() - 1000);
        dp.show();
    }

    // ---------------------------------------------------------------------------------------
    // Doctor editing: address (used for maps & distance), location label, schedule, availability

    private void editDoctor(Doctor doctor) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(48, 16, 48, 0);

        EditText address = new EditText(this);
        address.setHint("Street address, city (e.g. 311 Columbia St, Kamloops, BC)");
        address.setText(safe(doctor.getAddress(), ""));
        form.addView(label("Street address (for maps & distance)"));
        form.addView(address);

        EditText location = new EditText(this);
        location.setHint("e.g. Medical Center, Suite 304");
        location.setText(safe(doctor.getLocation(), ""));
        form.addView(label("Location label shown to patients"));
        form.addView(location);

        EditText schedule = new EditText(this);
        schedule.setHint("e.g. Mon - Thu (09:00 AM - 04:00 PM)");
        schedule.setText(safe(doctor.getScheduleSummary(), ""));
        form.addView(label("Schedule"));
        form.addView(schedule);

        android.widget.CheckBox available = new android.widget.CheckBox(this);
        available.setText("Available for new appointments");
        available.setChecked(doctor.isAvailable());
        form.addView(available);

        new android.app.AlertDialog.Builder(this)
                .setTitle(doctor.getName())
                .setView(form)
                .setPositiveButton("Save", (d, w) -> {
                    Map<String, Object> u = new HashMap<>();
                    u.put("address", address.getText().toString().trim());
                    u.put("location", location.getText().toString().trim());
                    u.put("scheduleSummary", schedule.getText().toString().trim());
                    u.put("available", available.isChecked());
                    FirebaseHelper.getDoctorsRef().child(doctor.getId()).updateChildren(u)
                            .addOnCompleteListener(t -> {
                                toast(t.isSuccessful() ? "Doctor updated." : "Could not save doctor.");
                                if (t.isSuccessful()) AdminLog.log(adminId(), AdminLog.DOCTOR_UPDATED,
                                        "Updated " + doctor.getName() + (available.isChecked() ? "" : " (marked unavailable)"));
                            });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private TextView label(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFF173B57);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setPadding(0, 24, 0, 0);
        return tv;
    }

    // ---------------------------------------------------------------------------------------
    // Accommodation requests

    private void listenForAccommodations() {
        accommodationsListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                List<AccommodationRequest> list = new ArrayList<>();
                for (DataSnapshot c : snapshot.getChildren()) {
                    AccommodationRequest r;
                    try { r = c.getValue(AccommodationRequest.class); } catch (Exception e) { r = null; }
                    if (r == null) continue;
                    if (r.getId() == null) r.setId(c.getKey());
                    list.add(r);
                }
                // Pending first, then newest
                list.sort((a, b) -> {
                    boolean pa = AccommodationRequest.STATUS_PENDING.equals(a.getStatus());
                    boolean pb = AccommodationRequest.STATUS_PENDING.equals(b.getStatus());
                    if (pa != pb) return pa ? -1 : 1;
                    return Long.compare(b.getCreatedAt(), a.getCreatedAt());
                });
                renderAccommodations(list);
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {
                accommodationsContainer.removeAllViews();
                accommodationsContainer.addView(infoRow("Could not load requests: " + error.getMessage()));
            }
        };
        FirebaseHelper.getAllAccommodationsRef().addValueEventListener(accommodationsListener);
    }

    private void renderAccommodations(List<AccommodationRequest> list) {
        allRequests.clear();
        allRequests.addAll(list);
        List<AccommodationRequest> waiting = new ArrayList<>(), resolved = new ArrayList<>();
        for (AccommodationRequest r : list) {
            if (AccommodationRequest.STATUS_PENDING.equals(safe(r.getStatus(), AccommodationRequest.STATUS_PENDING))) waiting.add(r);
            else resolved.add(r);
        }
        TextView header = findViewById(R.id.adminAccommodationsHeader);
        if (header != null) header.setText("Accommodation requests" + (waiting.isEmpty() ? "" : "  ·  " + waiting.size() + " waiting"));
        updateSummary();

        // First time the page loads: open the Requests tab if something is waiting.
        if (firstRequestsLoad) {
            firstRequestsLoad = false;
            if (!waiting.isEmpty()) showTab(R.id.tabRequests);
        }

        accommodationsContainer.removeAllViews();
        if (list.isEmpty()) {
            accommodationsContainer.addView(infoRow("No accommodation requests yet."));
            return;
        }

        accommodationsContainer.addView(groupLabel("Needs action (" + waiting.size() + ")"));
        if (waiting.isEmpty()) accommodationsContainer.addView(infoRow("Nothing waiting. You’re all caught up."));
        for (AccommodationRequest r : waiting) accommodationsContainer.addView(accommodationCard(r));

        if (!resolved.isEmpty()) {
            TextView toggle = groupLabel((showResolvedRequests ? "▾  Hide resolved (" : "▸  Show resolved (") + resolved.size() + ")");
            toggle.setTextColor(0xFF2D8C88);
            toggle.setClickable(true);
            toggle.setOnClickListener(v -> { showResolvedRequests = !showResolvedRequests; renderAccommodations(new ArrayList<>(allRequests)); });
            accommodationsContainer.addView(toggle);
            if (showResolvedRequests) for (AccommodationRequest r : resolved) accommodationsContainer.addView(accommodationCard(r));
        }
    }

    private TextView groupLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setTextColor(0xFF475467);
        tv.setPadding(dp(2), dp(10), dp(2), dp(10));
        return tv;
    }

    private View accommodationCard(AccommodationRequest r) {
            View card = LayoutInflater.from(this).inflate(R.layout.item_admin_accommodation_card, accommodationsContainer, false);
            TextView type = card.findViewById(R.id.accType);
            TextView badge = card.findViewById(R.id.accStatusBadge);
            TextView patient = card.findViewById(R.id.accPatient);
            TextView body = card.findViewById(R.id.accBody);
            TextView sent = card.findViewById(R.id.accSent);

            String status = safe(r.getStatus(), AccommodationRequest.STATUS_PENDING);
            type.setText(safe(r.getType(), "Accommodation"));
            badge.setText(titleCase(status));
            if (AccommodationRequest.STATUS_PENDING.equals(status)) stylePill(badge, 0xFFB54708, 0xFFFEF6E7);
            else if (AccommodationRequest.STATUS_ARRANGED.equals(status)) stylePill(badge, 0xFF067647, 0xFFECFDF3);
            else stylePill(badge, 0xFFB42318, 0xFFFEF3F2);

            patient.setText(safe(r.getPatientName(), r.getUserId()) + "  (" + r.getUserId() + ")");

            StringBuilder sb = new StringBuilder("Visit: ").append(safe(r.getAppointmentSummary(), "General"));
            if (r.getDetails() != null && !r.getDetails().isEmpty()) sb.append("\nDetails: ").append(r.getDetails());
            if (r.getAdminNote() != null && !r.getAdminNote().isEmpty()) sb.append("\nYour note: ").append(r.getAdminNote());
            body.setText(sb.toString());

            sent.setText("Sent " + new java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US)
                    .format(new java.util.Date(r.getCreatedAt())));

            if (AccommodationRequest.STATUS_PENDING.equals(status)) {
                card.findViewById(R.id.accButtons).setVisibility(View.VISIBLE);
                card.findViewById(R.id.btnAccArranged).setOnClickListener(
                        v -> resolveAccommodation(r, AccommodationRequest.STATUS_ARRANGED));
                card.findViewById(R.id.btnAccDecline).setOnClickListener(
                        v -> resolveAccommodation(r, AccommodationRequest.STATUS_DECLINED));
            }
            return card;
    }

    // ---------------------------------------------------------------------------------------
    // Organized view: tabs, offer filters and the summary tiles

    private void setupTabsAndFilters() {
        adminTabs = findViewById(R.id.adminTabs);
        if (adminTabs != null) {
            adminTabs.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
                if (isChecked) showSection(checkedId);
            });
            showSection(adminTabs.getCheckedButtonId());
        }
        offerFilterGroup = findViewById(R.id.offerFilterGroup);
        if (offerFilterGroup != null) {
            offerFilterGroup.setOnCheckedStateChangeListener((group, ids) -> {
                if (ids.isEmpty()) return;
                int id = ids.get(0);
                if (id == R.id.chipUpcoming) offerFilter = F_UPCOMING;
                else if (id == R.id.chipCheckedIn) offerFilter = F_CHECKEDIN;
                else if (id == R.id.chipAwaiting) offerFilter = F_AWAITING;
                else if (id == R.id.chipPast) offerFilter = F_PAST;
                else if (id == R.id.chipClosed) offerFilter = F_CLOSED;
                else offerFilter = F_ALL;
                renderOfferList();
            });
        }
        // Summary tiles jump straight to the matching list.
        View t;
        if ((t = findViewById(R.id.tileRequests)) != null) t.setOnClickListener(v -> { showTab(R.id.tabRequests); scrollToSection(R.id.sectionRequests, 0); });
        if ((t = findViewById(R.id.tileAwaiting)) != null) t.setOnClickListener(v -> openOffers(F_AWAITING));
        if ((t = findViewById(R.id.tileUpcoming)) != null) t.setOnClickListener(v -> openOffers(F_UPCOMING));
        if ((t = findViewById(R.id.tileCheckedIn)) != null) t.setOnClickListener(v -> openOffers(F_CHECKEDIN));
    }

    private void showTab(int tabId) {
        if (adminTabs != null && adminTabs.getCheckedButtonId() != tabId) adminTabs.check(tabId);
        else showSection(tabId);
    }

    private void showSection(int tabId) {
        int[][] map = {
                {R.id.tabRequests, R.id.sectionRequests},
                {R.id.tabOffers, R.id.sectionOffers},
                {R.id.tabNewOffer, R.id.sectionNewOffer},
                {R.id.tabDoctors, R.id.sectionDoctors}};
        for (int[] pair : map) {
            View section = findViewById(pair[1]);
            if (section != null) section.setVisibility(pair[0] == tabId ? View.VISIBLE : View.GONE);
        }
    }

    /** Summary tile tapped: open Offers on that filter and bring the list into view. */
    private void openOffers(String filter) {
        showTab(R.id.tabOffers);
        selectOfferFilter(filter);
        scrollToSection(R.id.sectionOffers, chipIdFor(filter));
    }

    private void scrollToSection(int sectionId, int chipId) {
        View scroll = findViewById(R.id.adminScroll);
        View section = findViewById(sectionId);
        if (!(scroll instanceof android.widget.ScrollView) || section == null) return;
        section.post(() -> {
            ((android.widget.ScrollView) scroll).smoothScrollTo(0, Math.max(0, section.getTop() - dp(8)));
            if (chipId != 0) {
                View chip = findViewById(chipId);
                if (chip != null && chip.getParent() != null && chip.getParent().getParent() instanceof android.widget.HorizontalScrollView) {
                    ((android.widget.HorizontalScrollView) chip.getParent().getParent())
                            .smoothScrollTo(Math.max(0, chip.getLeft() - dp(16)), 0);
                }
            }
        });
    }

    private int chipIdFor(String filter) {
        switch (filter) {
            case F_AWAITING:  return R.id.chipAwaiting;
            case F_CHECKEDIN: return R.id.chipCheckedIn;
            case F_PAST:      return R.id.chipPast;
            case F_CLOSED:    return R.id.chipClosed;
            case F_ALL:       return R.id.chipAll;
            default:          return R.id.chipUpcoming;
        }
    }

    private void selectOfferFilter(String filter) {
        int chipId;
        switch (filter) {
            case F_AWAITING: chipId = R.id.chipAwaiting; break;
            case F_CHECKEDIN: chipId = R.id.chipCheckedIn; break;
            case F_PAST:     chipId = R.id.chipPast; break;
            case F_CLOSED:   chipId = R.id.chipClosed; break;
            case F_ALL:      chipId = R.id.chipAll; break;
            default:         chipId = R.id.chipUpcoming;
        }
        offerFilter = filter;
        if (offerFilterGroup != null) offerFilterGroup.check(chipId);
        renderOfferList();
    }

    private void updateSummary() {
        long now = System.currentTimeMillis();
        int awaiting = 0, upcoming = 0, checkedIn = 0;
        for (AppointmentOffer o : allOffers) {
            String cat = categoryOf(o, now);
            if (F_AWAITING.equals(cat)) awaiting++;
            if (F_UPCOMING.equals(cat)) {
                upcoming++;
                if (o.isPatientCheckedIn()) checkedIn++;
            }
        }
        int waiting = 0;
        for (AccommodationRequest r : allRequests)
            if (AccommodationRequest.STATUS_PENDING.equals(safe(r.getStatus(), AccommodationRequest.STATUS_PENDING))) waiting++;

        setNumber(R.id.statRequests, waiting);
        setNumber(R.id.statAwaiting, awaiting);
        setNumber(R.id.statUpcoming, upcoming);
        setNumber(R.id.statCheckedIn, checkedIn);

        TextView today = findViewById(R.id.adminTodayText);
        if (today != null) {
            int todo = waiting + awaiting;
            today.setText(todo == 0 ? "All caught up. Nothing needs your attention right now."
                    : todo + (todo == 1 ? " item needs" : " items need") + " your attention.");
        }
    }

    private void setNumber(int viewId, int value) {
        TextView tv = findViewById(viewId);
        if (tv != null) tv.setText(String.valueOf(value));
    }


    private void setChipText(int chipId, String label, int count) {
        Chip c = findViewById(chipId);
        if (c != null) c.setText(label + " (" + count + ")");
    }

    private void resolveAccommodation(AccommodationRequest r, String newStatus) {
        EditText note = new EditText(this);
        note.setHint(AccommodationRequest.STATUS_ARRANGED.equals(newStatus)
                ? "Note for the patient (e.g. Use the north entrance; a wheelchair will be waiting)"
                : "Reason (shown to the patient)");
        note.setPadding(48, 32, 48, 32);
        new android.app.AlertDialog.Builder(this)
                .setTitle(AccommodationRequest.STATUS_ARRANGED.equals(newStatus) ? "Mark as arranged" : "Can't arrange")
                .setView(note)
                .setPositiveButton("Save", (d, w) -> {
                    String n = note.getText().toString().trim();
                    long now = System.currentTimeMillis();
                    Map<String, Object> u = new HashMap<>();
                    String base1 = "/accommodation_requests/" + r.getId() + "/";
                    String base2 = "/users/" + r.getUserId() + "/accommodation_requests/" + r.getId() + "/";
                    for (String base : new String[]{base1, base2}) {
                        u.put(base + "status", newStatus);
                        u.put(base + "adminNote", n);
                        u.put(base + "updatedAt", now);
                    }
                    Map<String, Object> notif = new HashMap<>();
                    notif.put("recipientId", r.getUserId());
                    notif.put("type", "accommodation");
                    notif.put("accommodationId", r.getId());
                    notif.put("title", AccommodationRequest.STATUS_ARRANGED.equals(newStatus)
                            ? "Accommodation arranged" : "Accommodation update");
                    notif.put("body", r.getType() + (AccommodationRequest.STATUS_ARRANGED.equals(newStatus)
                            ? " has been arranged." : " couldn't be arranged.") + (n.isEmpty() ? "" : " " + n));
                    notif.put("status", "pending");
                    notif.put("timestamp", now);
                    u.put("/notifications/" + FirebaseHelper.getNotificationsRef().push().getKey(), notif);
                    FirebaseHelper.getRootRef().updateChildren(u)
                            .addOnCompleteListener(t -> {
                                toast(t.isSuccessful() ? "Patient updated." : "Could not save.");
                                if (t.isSuccessful()) {
                                    boolean ok = AccommodationRequest.STATUS_ARRANGED.equals(newStatus);
                                    AdminLog.log(adminId(), ok ? AdminLog.REQUEST_ARRANGED : AdminLog.REQUEST_DECLINED,
                                            (ok ? "Arranged " : "Couldn’t arrange ") + safe(r.getType(), "accommodation").toLowerCase()
                                                    + " for " + safe(r.getPatientName(), r.getUserId()));
                                }
                            });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private TextView infoRow(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setBackgroundResource(R.drawable.bg_admin_row);
        tv.setGravity(android.view.Gravity.CENTER);
        int pad = dp(18);
        tv.setPadding(pad, pad, pad, pad);
        tv.setTextSize(13);
        tv.setTextColor(0xFF667085);
        return tv;
    }

    /** Colours a rounded status pill (keeps the bg_admin_pill shape instead of a flat rectangle). */
    private void stylePill(TextView pill, int textColor, int fillColor) {
        pill.setTextColor(textColor);
        pill.setBackgroundTintList(android.content.res.ColorStateList.valueOf(fillColor));
    }

    /** "PENDING" -> "Pending" so badges read calmly instead of shouting. */
    private String titleCase(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.substring(0, 1).toUpperCase(java.util.Locale.US) + s.substring(1).toLowerCase(java.util.Locale.US);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String safe(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private String adminId() {
        String id = new UserSession(this).getUserId();
        return id == null || id.isEmpty() ? "admin" : id;
    }

    /** Which switch in My profile covers this notification (all default to on). */
    private boolean adminWantsAlert(DataSnapshot n) {
        String key;
        String title = n.child("title").getValue(String.class);
        if (n.hasChild("accommodationId")) key = AdminProfileActivity.SETTING_REQUESTS;
        else if (n.hasChild("taskId")) key = AdminProfileActivity.SETTING_TASKS;
        else if (title != null && title.toLowerCase(java.util.Locale.US).contains("checked in")) key = AdminProfileActivity.SETTING_CHECKINS;
        else key = AdminProfileActivity.SETTING_CONFIRMATIONS;
        Boolean on = adminSettings.get(key);
        return on == null || on;
    }

    /** A tapped notification says which tab to show ("requests" or "offers"). */
    private void openTabFromIntent(Intent intent) {
        if (intent == null || !intent.hasExtra(EXTRA_OPEN_TAB)) return;
        String tab = intent.getStringExtra(EXTRA_OPEN_TAB);
        firstRequestsLoad = false; // don't let the first data load switch tabs again
        if ("requests".equals(tab)) showTab(R.id.tabRequests);
        else { showTab(R.id.tabOffers); selectOfferFilter(F_UPCOMING); }
        intent.removeExtra(EXTRA_OPEN_TAB);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openTabFromIntent(intent);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (doctorsListener != null) FirebaseHelper.getDoctorsRef().removeEventListener(doctorsListener);
        if (offersListener != null) FirebaseHelper.getAllOffersRef().removeEventListener(offersListener);
        if (notificationsListener != null && adminNotificationsQuery != null) adminNotificationsQuery.removeEventListener(notificationsListener);
        if (adminSettingsRef != null && adminSettingsListener != null) adminSettingsRef.removeEventListener(adminSettingsListener);
        if (accommodationsListener != null) FirebaseHelper.getAllAccommodationsRef().removeEventListener(accommodationsListener);
    }
}
