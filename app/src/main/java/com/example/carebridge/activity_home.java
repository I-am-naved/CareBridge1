package com.example.carebridge;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.ValueEventListener;

import java.util.HashSet;
import java.util.Set;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class activity_home extends Activity {

    private UserSession userSession;
    private TextView upcomingTitle;
    private TextView upcomingSubtitle;
    private com.google.firebase.database.DatabaseReference appointmentsRef;
    private ValueEventListener appointmentsListener;
    private com.google.firebase.database.DatabaseReference tasksRef;
    private ValueEventListener tasksCountListener;
    private float textScaleAtStart;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppSettings.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);
        textScaleAtStart = AppSettings.textScale(this);

        userSession = new UserSession(this);

        TextView welcomeTitle = findViewById(R.id.welcomeTitle);
        TextView greetingText = findViewById(R.id.greetingText);
        android.view.View profileIcon = findViewById(R.id.profileIcon);
        upcomingTitle = findViewById(R.id.upcomingTitle);
        upcomingSubtitle = findViewById(R.id.upcomingSubtitle);
        
        if (greetingText != null) {
            java.util.Calendar c = java.util.Calendar.getInstance();
            int timeOfDay = c.get(java.util.Calendar.HOUR_OF_DAY);

            if (timeOfDay >= 0 && timeOfDay < 12) {
                greetingText.setText("Good Morning,");
            } else if (timeOfDay >= 12 && timeOfDay < 16) {
                greetingText.setText("Good Afternoon,");
            } else if (timeOfDay >= 16 && timeOfDay < 21) {
                greetingText.setText("Good Evening,");
            } else {
                greetingText.setText("Good Night,");
            }
        }

        if (userSession.isLoggedIn()) {
            String name = userSession.getFullName();
            if (name.isEmpty()) {
                name = userSession.getUserId();
            }

            if (!name.isEmpty()) {
                if (welcomeTitle != null) {
                    String first = name.trim().split("\\s+")[0];
                    if (first.length() > 1 && first.equals(first.toUpperCase())) {
                        first = first.charAt(0) + first.substring(1).toLowerCase(Locale.getDefault());
                    }
                    welcomeTitle.setText(first + " 👋");
                }
            }

            String userId = userSession.getUserId();

            // Request notification permission on Android 13+ (API 33+)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 101);
                }
            }

            // Seed sample data in Firebase if new user
            FirebaseHelper.seedDefaultDataIfEmpty(userId);

            // Listen to real-time appointments and offers from Firebase
            listenToAppointments(userId);
            listenToOffers(userId);
            listenToTaskCount(userId);
        }

        Button viewJourneyButton = findViewById(R.id.viewJourneyButton);

        LinearLayout cardAppointments = findViewById(R.id.cardAppointments);
        LinearLayout cardCareTasks = findViewById(R.id.cardCareTasks);
        LinearLayout cardCareProgress = findViewById(R.id.cardCareProgress);
        LinearLayout cardHealthcareMap = findViewById(R.id.cardHealthcareMap);
        LinearLayout cardVoiceAssistant = findViewById(R.id.cardVoiceAssistant);
        LinearLayout cardProfile = findViewById(R.id.cardProfile);
        LinearLayout upcomingContainer = findViewById(R.id.upcomingAppointmentsContainer);

        // 1. View My Journey (Row 2, Left)
        if (viewJourneyButton != null) {
            viewJourneyButton.setOnClickListener(view -> openJourney());
        }
        if (cardCareProgress != null) {
            cardCareProgress.setOnClickListener(view -> openJourney());
        }

        // 2. View & Manage Appointments (Row 1, Left)
        if (cardAppointments != null) {
            cardAppointments.setOnClickListener(view -> openAppointmentsDialog());
        }
        if (upcomingContainer != null) {
            upcomingContainer.setOnClickListener(view -> openAppointmentsDialog());
        }

        // 3. View & Manage Care Tasks (Row 1, Right)
        if (cardCareTasks != null) {
            cardCareTasks.setOnClickListener(view -> openTasksDialog());
        }

        // 4. Healthcare Map (Row 2, Right)
        if (cardHealthcareMap != null) {
            cardHealthcareMap.setOnClickListener(view -> {
                Intent intent = new Intent(this, NearbyServicesActivity.class);
                startActivity(intent);
            });
        }
        
        // 5. Voice Assistant (Row 3, Left)
        if (cardVoiceAssistant != null) {
            cardVoiceAssistant.setOnClickListener(view -> {
                Intent intent = new Intent(this, VoiceAssistantActivity.class);
                startActivity(intent);
            });
        }

        // Accommodations tile
        LinearLayout cardAccommodations = findViewById(R.id.cardAskProvider);
        if (cardAccommodations != null) {
            cardAccommodations.setOnClickListener(v -> {
                if (!userSession.isLoggedIn()) return;
                new AccommodationDialog(this, userSession.getUserId(), userSession.getFullName(),
                        null, null, null).show();
            });
        }
        LinearLayout navAssistant = findViewById(R.id.navAssistant);
        if (navAssistant != null) {
            navAssistant.setOnClickListener(v -> startActivity(new Intent(this, VoiceAssistantActivity.class)));
        }

        // 6. User Profile (Row 3, Right)
        if (profileIcon != null) {
            profileIcon.setOnClickListener(view -> openProfile());
        }
        if (cardProfile != null) {
            cardProfile.setOnClickListener(view -> openProfile());
        }

        // Bottom Navigation Bar
        LinearLayout navHome = findViewById(R.id.navHome);
        LinearLayout navAppointments = findViewById(R.id.navAppointments);
        LinearLayout navMap = findViewById(R.id.navMap);
        LinearLayout navProfile = findViewById(R.id.navProfile);

        if (navHome != null) navHome.setOnClickListener(v -> {}); // Already on Home
        if (navAppointments != null) navAppointments.setOnClickListener(v -> openAppointmentsDialog());
        if (navMap != null) navMap.setOnClickListener(v -> {
            Intent intent = new Intent(this, NearbyServicesActivity.class);
            startActivity(intent);
        });
        if (navProfile != null) navProfile.setOnClickListener(v -> openProfile());

        // If opened from a local notification, take the patient to appointment offers.
        handleNotificationIntent(getIntent());
    }

    private void listenToAppointments(String userId) {
        appointmentsRef = FirebaseHelper.getAppointmentsRef(userId);
        appointmentsListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                Appointment nextAppointment = null;
                long bestTime = Long.MAX_VALUE;
                long now = System.currentTimeMillis();

                for (DataSnapshot child : snapshot.getChildren()) {
                    Appointment appointment = child.getValue(Appointment.class);
                    if (appointment == null) continue;
                    String status = appointment.getStatus() == null ? "CONFIRMED" : appointment.getStatus();
                    if (!"CONFIRMED".equalsIgnoreCase(status) && !"SCHEDULED".equalsIgnoreCase(status)) continue;

                    long appointmentTime = parseAppointmentDateTime(appointment);
                    if (appointmentTime > 0) {
                        if (appointmentTime >= now && appointmentTime < bestTime) {
                            bestTime = appointmentTime;
                            nextAppointment = appointment;
                        }
                    } else if (nextAppointment == null || appointment.getTimestamp() > nextAppointment.getTimestamp()) {
                        // Fallback for legacy records whose date format cannot be parsed.
                        nextAppointment = appointment;
                    }
                }

                if (nextAppointment != null) {
                    if (upcomingTitle != null) {
                        upcomingTitle.setText(safe(nextAppointment.getProviderName(), "Upcoming appointment")
                                + (nextAppointment.getDepartment() == null || nextAppointment.getDepartment().isEmpty()
                                    ? "" : " · " + nextAppointment.getDepartment()));
                    }
                    if (upcomingSubtitle != null) {
                        long at = parseAppointmentDateTime(nextAppointment);
                        String dt = at > 0
                                ? AppointmentDateUtils.formatFriendly(at, AppointmentDateUtils.hasClockTime(nextAppointment))
                                    + " (" + AppointmentDateUtils.relativeDay(at, System.currentTimeMillis()) + ")"
                                : safe(nextAppointment.getDate(), "Date not set") +
                                    (nextAppointment.getTime() == null || nextAppointment.getTime().isEmpty()
                                        ? "" : " at " + nextAppointment.getTime());
                        String where = safe(nextAppointment.getLocation(), "Location not provided");
                        if (nextAppointment.getAddress() != null && !nextAppointment.getAddress().trim().isEmpty()) {
                            where += ", " + nextAppointment.getAddress();
                        }
                        upcomingSubtitle.setText("📅 " + dt + "\n📍 " + where);
                    }
                } else {
                    if (upcomingTitle != null) upcomingTitle.setText("No upcoming appointments");
                    if (upcomingSubtitle != null) upcomingSubtitle.setText("When your care team sends an appointment offer, it will show up here. Tap to open Appointments.");
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {
                if (upcomingTitle != null) upcomingTitle.setText("Unable to load appointments");
                if (upcomingSubtitle != null) upcomingSubtitle.setText(error.getMessage());
            }
        };
        appointmentsRef.addValueEventListener(appointmentsListener);
    }

    private long parseAppointmentDateTime(Appointment appointment) {
        return AppointmentDateUtils.parse(appointment);
    }

    private String safe(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }


    private void openJourney() {
        Intent intent = new Intent(this, activity_journey.class);
        startActivity(intent);
    }

    private void openAppointmentsDialog() {
        android.util.Log.d("CareBridge", "openAppointmentsDialog called");
        if (!userSession.isLoggedIn()) {
            Toast.makeText(this, "Please log in first.", Toast.LENGTH_SHORT).show();
            return;
        }
        AppointmentsDialog dialog = new AppointmentsDialog(this, userSession.getUserId());
        dialog.show();
    }

    private void openTasksDialog() {
        if (!userSession.isLoggedIn()) {
            Toast.makeText(this, "Please log in first.", Toast.LENGTH_SHORT).show();
            return;
        }
        TasksDialog dialog = new TasksDialog(this, userSession.getUserId());
        dialog.show();
    }

    private void openProfile() {
        Intent intent = new Intent(this, activity_profile.class);
        startActivity(intent);
    }

    private void openAddActivityDialog() {
        if (!userSession.isLoggedIn()) {
            Toast.makeText(this, "Please log in first.", Toast.LENGTH_SHORT).show();
            return;
        }
        AddActivityDialog dialog = new AddActivityDialog(this, userSession.getUserId());
        dialog.show();
    }

    private final Set<String> knownOfferIds = new HashSet<>();
    private boolean initialOffersLoaded = false;
    private ValueEventListener offersListener;
    private ValueEventListener notificationsListener;
    private com.google.firebase.database.Query myNotificationsQuery;

    private void listenToOffers(String userId) {
        offersListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (isFinishing()) return;

                Set<String> currentIds = new HashSet<>();
                for (DataSnapshot child : snapshot.getChildren()) {
                    AppointmentOffer offer = child.getValue(AppointmentOffer.class);
                    if (offer == null) continue;
                    String offerId = offer.getId() != null ? offer.getId() : child.getKey();
                    if (offerId == null) continue;
                    currentIds.add(offerId);

                    String status = offer.getStatus() == null ? "PENDING" : offer.getStatus();
                    boolean pending = "PENDING".equalsIgnoreCase(status) || "AVAILABLE".equalsIgnoreCase(status);
                    // A new offer is announced ONCE, through the /notifications entry the admin
                    // writes (handled below). Showing it here as well gave the patient two
                    // notifications for every offer.
                }

                knownOfferIds.clear();
                knownOfferIds.addAll(currentIds);
                initialOffersLoaded = true;

                int pendingCount = 0;
                for (DataSnapshot child : snapshot.getChildren()) {
                    String st = child.child("status").getValue(String.class);
                    if (st == null || "PENDING".equalsIgnoreCase(st) || "AVAILABLE".equalsIgnoreCase(st)) pendingCount++;
                }
                TextView apptSub = findViewById(R.id.appointmentsSubtitle);
                if (apptSub != null) {
                    apptSub.setText(pendingCount > 0
                            ? pendingCount + " new offer" + (pendingCount == 1 ? "" : "s") + " to review"
                            : "Offers & visits");
                    apptSub.setTextColor(pendingCount > 0 ? 0xFFB54708 : 0xFF64748B);
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {
                Toast.makeText(activity_home.this,
                        "Unable to check appointment offers: " + error.getMessage(),
                        Toast.LENGTH_SHORT).show();
            }
        };
        FirebaseHelper.getOffersRef(userId).addValueEventListener(offersListener);
        
        // Simulating the backend push notification delivery for testing purposes:
        // We listen to /notifications/ where recipientId == userId and status == "pending"
        notificationsListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (isFinishing()) return;
                for (DataSnapshot child : snapshot.getChildren()) {
                    String recipientId = child.child("recipientId").getValue(String.class);
                    String status = child.child("status").getValue(String.class);
                    if (FirebaseHelper.sanitizeFirebaseKey(userId).equals(recipientId) && "pending".equals(status)) {
                        // We found a pending notification for this user
                        String title = child.child("title").getValue(String.class);
                        String body = child.child("body").getValue(String.class);
                        String offerId = child.child("offerId").getValue(String.class);
                        String taskId = child.child("taskId").getValue(String.class);
                        String type = child.child("type").getValue(String.class);
                        String accommodationId = child.child("accommodationId").getValue(String.class);

                        // Respect Notification Settings, but still mark it delivered.
                        if (!AppSettings.isEnabled(activity_home.this,
                                AppSettings.keyForNotification(type, offerId, taskId, accommodationId))) {
                            child.getRef().child("status").setValue("delivered");
                            continue;
                        }
                        
                        Intent intent = new Intent(activity_home.this, activity_home.class);
                        if (offerId != null) intent.putExtra("offerId", offerId);
                        if (taskId != null) intent.putExtra("taskId", taskId);
                        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);

                        NotificationHelper.showNotification(
                                activity_home.this,
                                title != null ? title : "CareBridge",
                                body != null ? body : "You have a new update.",
                                intent
                        );
                        
                        // Mark as delivered so it doesn't pop again
                        child.getRef().child("status").setValue("delivered");
                    }
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {}
        };
        // In a real app with a backend, the backend would read this node and send the FCM push.
        // For testing without a backend, we read it locally.
        myNotificationsQuery = FirebaseHelper.getNotificationsRef().orderByChild("recipientId")
                .equalTo(FirebaseHelper.sanitizeFirebaseKey(userId));
        myNotificationsQuery.addValueEventListener(notificationsListener);
    }

    private void showOfferNotification(String offerId, String providerName) {
        Intent intent = new Intent(this, activity_home.class);
        intent.putExtra("offerId", offerId);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);

        String provider = providerName == null || providerName.trim().isEmpty()
                ? "your healthcare provider" : providerName;
        NotificationHelper.showNotification(
                this,
                "New appointment offer",
                "An appointment offer from " + provider + " is ready to review.",
                intent
        );
    }

    private void handleNotificationIntent(Intent intent) {
        if (intent != null) {
            if (intent.hasExtra("taskId")) {
                openTasksDialog();
                intent.removeExtra("taskId");
            } else if (intent.hasExtra("offerId")) {
                openAppointmentsDialog();
                intent.removeExtra("offerId");
            }
        }
    }

    private void listenToTaskCount(String userId) {
        tasksRef = FirebaseHelper.getTasksRef(userId);
        tasksCountListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                int open = 0;
                for (DataSnapshot c : snapshot.getChildren()) {
                    String st = c.child("status").getValue(String.class);
                    if (st == null || !"COMPLETED".equalsIgnoreCase(st)) open++;
                }
                TextView sub = findViewById(R.id.tasksSubtitle);
                if (sub != null) {
                    sub.setText(open == 0 ? "All done ✓" : open + " to do");
                    sub.setTextColor(open == 0 ? 0xFF067647 : 0xFFB54708);
                }
            }
            @Override public void onCancelled(@NonNull DatabaseError error) { }
        };
        tasksRef.addValueEventListener(tasksCountListener);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Text size changed in Profile → redraw this screen with the new size.
        if (Math.abs(AppSettings.textScale(this) - textScaleAtStart) > 0.01f) {
            recreate();
            return;
        }
        android.widget.ImageView avatar = findViewById(R.id.profileIcon);
        if (avatar != null && userSession != null && userSession.isLoggedIn()) {
            int pad = Math.round(14 * getResources().getDisplayMetrics().density);
            AppSettings.loadPhotoInto(userSession.getUserId(), avatar, pad);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNotificationIntent(intent);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (offersListener != null && userSession != null && userSession.getUserId() != null) {
            FirebaseHelper.getOffersRef(userSession.getUserId()).removeEventListener(offersListener);
        }
        if (notificationsListener != null && myNotificationsQuery != null) {
            myNotificationsQuery.removeEventListener(notificationsListener);
        }
        if (appointmentsRef != null && appointmentsListener != null) {
            appointmentsRef.removeEventListener(appointmentsListener);
        }
        if (tasksRef != null && tasksCountListener != null) {
            tasksRef.removeEventListener(tasksCountListener);
        }
    }

}
