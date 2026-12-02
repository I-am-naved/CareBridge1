package com.example.carebridge;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.maps.model.LatLng;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.database.DataSnapshot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Loads the signed-in patient's appointments, offers, tasks, journey and accommodation
 * requests from Firebase, adds their location and travel estimates, and turns it all into
 * a clean "care snapshot" for the AI agent.
 *
 * Dates are worked out on the phone (Firebase stores them as free text and the record's
 * {@code timestamp} is the booking time, not the visit time). The agent receives today's
 * date, a pre-computed next appointment, distance/travel time, and a short guide to the app.
 */
public class AssistantContextBuilder {

    public interface Callback {
        void onReady(@NonNull Snapshot snapshot);
    }

    /** Short guide to the app so the assistant can explain how to do things. */
    public static final String APP_GUIDE =
            "HOW THE CAREBRIDGE APP WORKS (use this to help the patient find their way):\n"
          + "- Home screen: shows the next appointment and big buttons for Appointments, Care Tasks, My Journey, Healthcare Map, Voice Assistant and Profile. The bottom bar has Home, Appointments, Map and Profile.\n"
          + "- Appointments: 'New offers' lists times the care team offered; pick a time from the dropdown and tap Confirm to book. 'My appointments' lists booked visits with Check in, View on map and Directions buttons, plus 'Need an accommodation?'.\n"
          + "- Check in: on the day of the visit, open Appointments and tap Check in; the clinic is told you've arrived.\n"
          + "- Care Tasks: things to do before a visit (e.g. bring documents, fasting). Tick a task to mark it done; some tasks go to the provider for review first. The To do / Completed tabs switch lists.\n"
          + "- My Journey: a timeline of visits, completed tasks and care instructions. You can add your own activity there.\n"
          + "- Healthcare Map: hospitals, clinics, pharmacies and labs near you, with distance, phone number and directions. You can search a city and change the search radius.\n"
          + "- Accommodations: patients can ask for wheelchair access, an interpreter, sign language, transport help, hearing or vision support, a quiet waiting area, a support person, or extra time. The assistant or the Appointments screen sends the request to the care team, who mark it Arranged. Status shows in the request window.\n"
          + "- Places to stay: the assistant can list hotels near an appointment with distance.\n"
          + "- Profile: name, email, profile photo, and Log out.\n"
          + "- Voice Assistant: tap the mic or type; answers are read aloud; the speaker button turns voice on or off.\n"
          + "- Forgot password: on the login screen, type your email and tap 'Forgot password'.\n";

    /** A parsed appointment, sorted by real visit time. */
    public static class Visit {
        public final Appointment appointment;
        public final long at;          // -1 when the date couldn't be read
        public final boolean hasTime;

        Visit(Appointment appointment) {
            this.appointment = appointment;
            this.at = AppointmentDateUtils.parse(appointment);
            this.hasTime = AppointmentDateUtils.hasClockTime(appointment);
        }

        /** Date-only visits count as upcoming for the whole day. */
        long comparableEnd() {
            return hasTime ? at : at + 86_399_999L;
        }

        String friendlyWhen() {
            if (at <= 0) {
                String d = safe(appointment.getDate(), "an unknown date");
                String t = safe(appointment.getTime(), "");
                return t.isEmpty() ? d : d + " at " + t;
            }
            return AppointmentDateUtils.formatFriendly(at, hasTime);
        }
    }

    /** Everything the assistant needs, already computed. */
    public static class Snapshot {
        public final long now = System.currentTimeMillis();
        public String patientName = "";
        public String userId = "";
        public final List<Visit> upcoming = new ArrayList<>();
        public final List<Visit> past = new ArrayList<>();
        public final List<Visit> undated = new ArrayList<>();
        public final List<AppointmentOffer> pendingOffers = new ArrayList<>();
        public final List<CareTask> openTasks = new ArrayList<>();
        public final List<CareTask> completedTasks = new ArrayList<>();
        public final List<JourneyItem> journey = new ArrayList<>();
        public final List<AccommodationRequest> accommodations = new ArrayList<>();
        @Nullable public ProfileInfo profileInfo;
        public boolean loadedOk = true;

        // Location & travel (filled by enrichWithTravel)
        @Nullable public Double userLat, userLng;
        @Nullable public String userArea;
        @Nullable public LatLng nextLatLng;
        @Nullable public LocationHelper.TravelInfo nextTravel;
        @Nullable public String travelNote;   // why distance is missing, if it is

        // Places to stay (filled only when asked)
        public final List<NearbyPlace> lodging = new ArrayList<>();

        @Nullable
        public Visit next() {
            if (!upcoming.isEmpty()) return upcoming.get(0);
            return undated.isEmpty() ? null : undated.get(0);
        }

        /** Structured JSON sent to n8n as body.context */
        public JSONObject toJson() {
            JSONObject root = new JSONObject();
            try {
                TimeZone tz = TimeZone.getDefault();
                root.put("today", AppointmentDateUtils.formatLongDate(now));
                root.put("currentDateTime", AppointmentDateUtils.formatIso(now));
                root.put("currentTimeFriendly", AppointmentDateUtils.formatFriendly(now, true));
                root.put("timeZone", tz.getID());
                root.put("patientName", patientName);
                root.put("dataLoaded", loadedOk);
                if (profileInfo != null) {
                    JSONObject p = new JSONObject();
                    if (profileInfo.getPreferredLanguage() != null) p.put("preferredLanguage", profileInfo.getPreferredLanguage());
                    p.put("accessibilityNeeds", new JSONArray(profileInfo.getAccessibilityNeeds()));
                    root.put("patientProfile", p);
                }

                if (userLat != null && userLng != null) {
                    JSONObject loc = new JSONObject();
                    loc.put("latitude", userLat);
                    loc.put("longitude", userLng);
                    if (userArea != null) loc.put("area", userArea);
                    root.put("patientLocation", loc);
                }

                Visit next = next();
                if (next == null) {
                    root.put("nextAppointment", JSONObject.NULL);
                } else {
                    JSONObject n = visitJson(next, now);
                    if (nextTravel != null) {
                        JSONObject t = new JSONObject();
                        t.put("distanceKm", Math.round(nextTravel.distanceKm * 10) / 10.0);
                        t.put("distanceText", nextTravel.distanceText());
                        t.put("driveMinutes", nextTravel.driveMinutes);
                        t.put("busMinutes", nextTravel.transitMinutes);
                        t.put("walkMinutes", nextTravel.walkMinutes);
                        t.put("summary", nextTravel.summary());
                        n.put("travelFromPatient", t);
                    } else if (travelNote != null) {
                        n.put("travelFromPatient", travelNote);
                    }
                    root.put("nextAppointment", n);
                }

                JSONArray up = new JSONArray();
                for (Visit v : upcoming) up.put(visitJson(v, now));
                root.put("upcomingAppointments", up);

                JSONArray pastArr = new JSONArray();
                for (int i = 0; i < Math.min(5, past.size()); i++) pastArr.put(visitJson(past.get(i), now));
                root.put("recentPastAppointments", pastArr);

                JSONArray offers = new JSONArray();
                for (AppointmentOffer o : pendingOffers) {
                    JSONObject j = new JSONObject();
                    j.put("provider", safe(o.getProviderName(), ""));
                    j.put("department", safe(o.getDepartment(), ""));
                    j.put("location", safe(o.getLocation(), ""));
                    j.put("availableSlots", new JSONArray(o.getAvailableSlots() == null
                            ? new ArrayList<String>() : o.getAvailableSlots()));
                    offers.put(j);
                }
                root.put("appointmentOffersAwaitingConfirmation", offers);

                root.put("openTasks", tasksJson(openTasks));
                root.put("completedTasksCount", completedTasks.size());

                JSONArray journeyArr = new JSONArray();
                for (JourneyItem j : journey) {
                    JSONObject o = new JSONObject();
                    o.put("title", safe(j.getTitle(), ""));
                    o.put("category", safe(j.getCategory(), ""));
                    o.put("description", safe(j.getDescription(), ""));
                    o.put("date", safe(j.getDate(), ""));
                    o.put("status", safe(j.getStatus(), ""));
                    if (j.getReason() != null) o.put("reason", j.getReason());
                    journeyArr.put(o);
                }
                root.put("careJourney", journeyArr);

                JSONArray acc = new JSONArray();
                for (AccommodationRequest r : accommodations) {
                    JSONObject o = new JSONObject();
                    o.put("type", safe(r.getType(), ""));
                    o.put("details", safe(r.getDetails(), ""));
                    o.put("status", safe(r.getStatus(), AccommodationRequest.STATUS_PENDING));
                    o.put("forVisit", safe(r.getAppointmentSummary(), "General"));
                    if (r.getAdminNote() != null) o.put("careTeamNote", r.getAdminNote());
                    acc.put(o);
                }
                root.put("accommodationRequests", acc);
                root.put("accommodationTypesAvailable", new JSONArray(java.util.Arrays.asList(AccommodationRequest.TYPES)));

                if (!lodging.isEmpty()) {
                    JSONArray l = new JSONArray();
                    for (NearbyPlace p : lodging) {
                        JSONObject o = new JSONObject();
                        o.put("name", p.getName());
                        o.put("address", p.getAddress());
                        o.put("distanceFromAppointmentKm", Math.round(p.getDistanceKm() * 10) / 10.0);
                        if (p.getRating() > 0) o.put("rating", p.getRating());
                        if (p.getPhoneNumber() != null && !p.getPhoneNumber().isEmpty()) o.put("phone", p.getPhoneNumber());
                        l.put(o);
                    }
                    root.put("placesToStayNearNextAppointment", l);
                }
            } catch (JSONException ignored) { }
            return root;
        }

        /** Same data as readable text for the agent's system prompt (body.contextText). */
        public String toText() {
            StringBuilder sb = new StringBuilder();
            sb.append("Today is ").append(AppointmentDateUtils.formatFriendly(now, true))
                    .append(" (time zone ").append(TimeZone.getDefault().getID()).append(").\n");
            if (!patientName.isEmpty()) sb.append("Patient: ").append(patientName).append(".\n");
            if (profileInfo != null && !profileInfo.summaryForAssistant().isEmpty()) {
                sb.append("From the patient's profile: ").append(profileInfo.summaryForAssistant())
                        .append(" If they ask for an accommodation, mention their saved needs.\n");
            }
            if (userArea != null) sb.append("Patient's current area: ").append(userArea).append(".\n");

            Visit next = next();
            if (next != null) {
                sb.append("NEXT APPOINTMENT: ").append(describe(next, now)).append("\n");
                if (nextTravel != null) {
                    sb.append("DISTANCE TO NEXT APPOINTMENT: ").append(nextTravel.summary())
                            .append(" (estimates from the patient's current location)\n");
                } else if (travelNote != null) {
                    sb.append("DISTANCE TO NEXT APPOINTMENT: unknown, ").append(travelNote).append("\n");
                }
            } else {
                sb.append("NEXT APPOINTMENT: none scheduled.\n");
            }
            if (upcoming.size() > 1) {
                sb.append("Other upcoming appointments:\n");
                for (int i = 1; i < upcoming.size(); i++) {
                    sb.append("- ").append(describe(upcoming.get(i), now)).append("\n");
                }
            }
            if (!past.isEmpty()) {
                sb.append("Most recent past appointment: ").append(describe(past.get(0), now)).append("\n");
            }
            if (!pendingOffers.isEmpty()) {
                sb.append("Appointment offers waiting for the patient to pick a time (not booked yet):\n");
                for (AppointmentOffer o : pendingOffers) {
                    sb.append("- ").append(safe(o.getProviderName(), "Provider"))
                            .append(" (").append(safe(o.getDepartment(), "")).append(")");
                    if (o.getAvailableSlots() != null && !o.getAvailableSlots().isEmpty()) {
                        sb.append(", slots: ").append(android.text.TextUtils.join("; ", o.getAvailableSlots()));
                    }
                    sb.append("\n");
                }
            }
            if (openTasks.isEmpty()) {
                sb.append("Open care tasks: none.\n");
            } else {
                sb.append("Open care tasks:\n");
                for (CareTask t : openTasks) sb.append("- ").append(describe(t)).append("\n");
            }
            if (!journey.isEmpty()) {
                sb.append("Care journey / instructions (newest first):\n");
                for (int i = 0; i < Math.min(6, journey.size()); i++) {
                    JourneyItem j = journey.get(i);
                    sb.append("- ").append(safe(j.getTitle(), "Step"));
                    if (j.getDescription() != null && !j.getDescription().isEmpty())
                        sb.append(": ").append(j.getDescription());
                    if (j.getDate() != null && !j.getDate().isEmpty())
                        sb.append(" (").append(j.getDate()).append(")");
                    sb.append("\n");
                }
            }
            if (accommodations.isEmpty()) {
                sb.append("Accommodation requests: none yet.\n");
            } else {
                sb.append("Accommodation requests:\n");
                for (AccommodationRequest r : accommodations) {
                    sb.append("- ").append(r.getType()).append(": ").append(statusWords(r.getStatus()));
                    if (r.getAppointmentSummary() != null) sb.append(" (for ").append(r.getAppointmentSummary()).append(")");
                    if (r.getAdminNote() != null && !r.getAdminNote().isEmpty()) sb.append(". Care team note: ").append(r.getAdminNote());
                    sb.append("\n");
                }
            }
            if (!lodging.isEmpty()) {
                sb.append("Places to stay near the next appointment (closest first):\n");
                for (int i = 0; i < Math.min(5, lodging.size()); i++) {
                    NearbyPlace p = lodging.get(i);
                    sb.append("- ").append(p.getName()).append(", ").append(p.getAddress())
                            .append(", ").append(String.format(Locale.US, "%.1f km", p.getDistanceKm()))
                            .append(" from the clinic");
                    if (p.getRating() > 0) sb.append(", rated ").append(p.getRating());
                    sb.append("\n");
                }
            }
            sb.append("\n").append(APP_GUIDE);
            return sb.toString();
        }
    }

    // ---------------------------------------------------------------------------------------

    public static void load(@NonNull String userId, @NonNull String patientName, @NonNull Callback cb) {
        Task<DataSnapshot> appts = FirebaseHelper.getAppointmentsRef(userId).get();
        Task<DataSnapshot> offers = FirebaseHelper.getOffersRef(userId).get();
        Task<DataSnapshot> tasks = FirebaseHelper.getTasksRef(userId).get();
        Task<DataSnapshot> journey = FirebaseHelper.getJourneyRef(userId).get();
        Task<DataSnapshot> acc = FirebaseHelper.getUserAccommodationsRef(userId).get();
        Task<DataSnapshot> info = FirebaseHelper.getUserRef(userId).child("info").get();

        Tasks.whenAllComplete(appts, offers, tasks, journey, acc, info).addOnCompleteListener(done -> {
            Snapshot s = new Snapshot();
            s.patientName = patientName;
            s.userId = userId;
            s.loadedOk = appts.isSuccessful();

            if (appts.isSuccessful() && appts.getResult() != null) {
                for (DataSnapshot c : appts.getResult().getChildren()) {
                    Appointment a = safeGet(c, Appointment.class);
                    if (a == null) continue;
                    if (a.getId() == null) a.setId(c.getKey());
                    String status = a.getStatus() == null ? "CONFIRMED" : a.getStatus();
                    if (status.equalsIgnoreCase("CANCELLED") || status.equalsIgnoreCase("CANCELED")) continue;
                    Visit v = new Visit(a);
                    if (v.at <= 0) s.undated.add(v);
                    else if (v.comparableEnd() >= s.now && !status.equalsIgnoreCase("COMPLETED")) s.upcoming.add(v);
                    else s.past.add(v);
                }
                Collections.sort(s.upcoming, (x, y) -> Long.compare(x.at, y.at));
                Collections.sort(s.past, (x, y) -> Long.compare(y.at, x.at));
            }

            if (offers.isSuccessful() && offers.getResult() != null) {
                for (DataSnapshot c : offers.getResult().getChildren()) {
                    AppointmentOffer o = safeGet(c, AppointmentOffer.class);
                    if (o != null && "PENDING".equalsIgnoreCase(o.getStatus())) s.pendingOffers.add(o);
                }
            }

            if (tasks.isSuccessful() && tasks.getResult() != null) {
                for (DataSnapshot c : tasks.getResult().getChildren()) {
                    CareTask t = safeGet(c, CareTask.class);
                    if (t == null) continue;
                    if ("COMPLETED".equalsIgnoreCase(t.getStatus())) s.completedTasks.add(t);
                    else s.openTasks.add(t);
                }
                Collections.sort(s.openTasks, (x, y) -> {
                    long a = AppointmentDateUtils.parse(x.getDueDate(), null);
                    long b = AppointmentDateUtils.parse(y.getDueDate(), null);
                    if (a <= 0) a = Long.MAX_VALUE;
                    if (b <= 0) b = Long.MAX_VALUE;
                    return Long.compare(a, b);
                });
            }

            if (journey.isSuccessful() && journey.getResult() != null) {
                for (DataSnapshot c : journey.getResult().getChildren()) {
                    JourneyItem j = safeGet(c, JourneyItem.class);
                    if (j != null) s.journey.add(j);
                }
                Collections.sort(s.journey, (x, y) -> Long.compare(y.getTimestamp(), x.getTimestamp()));
            }

            if (acc.isSuccessful() && acc.getResult() != null) {
                for (DataSnapshot c : acc.getResult().getChildren()) {
                    AccommodationRequest r = safeGet(c, AccommodationRequest.class);
                    if (r != null) s.accommodations.add(r);
                }
                Collections.sort(s.accommodations, (x, y) -> Long.compare(y.getCreatedAt(), x.getCreatedAt()));
            }

            if (info.isSuccessful() && info.getResult() != null) {
                s.profileInfo = safeGet(info.getResult(), ProfileInfo.class);
            }

            cb.onReady(s);
        });
    }

    /**
     * Adds the patient's location and the distance / travel time to the next appointment.
     * Always calls {@code done} (on the main thread), even when location isn't available.
     */
    public static void enrichWithTravel(@NonNull Context context, @NonNull Snapshot s, @NonNull Runnable done) {
        Visit next = s.next();
        if (!LocationHelper.hasLocationPermission(context)) {
            s.travelNote = "the patient hasn't allowed location access, so distance can't be worked out";
            done.run();
            return;
        }
        LocationHelper.getCurrentLocation(context, loc -> {
            if (loc == null) {
                s.travelNote = "the phone's location is turned off or unavailable";
                done.run();
                return;
            }
            s.userLat = loc.getLatitude();
            s.userLng = loc.getLongitude();
            LocationHelper.areaName(context, loc.getLatitude(), loc.getLongitude(), area -> {
                s.userArea = area;
                if (next == null) { done.run(); return; }
                geocodeVisit(context, next.appointment, area, s.userLat, s.userLng, latLng -> {
                    if (latLng == null) {
                        s.travelNote = "the clinic address (\"" + safe(next.appointment.mapAddress(), "not set")
                                + "\") couldn't be found on the map";
                    } else {
                        s.nextLatLng = latLng;
                        s.nextTravel = LocationHelper.travel(s.userLat, s.userLng, latLng.latitude, latLng.longitude);
                    }
                    done.run();
                });
            });
        });
    }

    /**
     * Finds an appointment on the map. Tries the street address, then the location label
     * plus the patient's city. Rejects results more than 300 km away, which usually means the
     * geocoder matched a different place with the same name.
     */
    public static void geocodeVisit(Context context, Appointment a, @Nullable String userArea,
                                    @Nullable Double userLat, @Nullable Double userLng,
                                    LocationHelper.GeocodeCallback cb) {
        List<String> candidates = new ArrayList<>();
        if (a.getAddress() != null && !a.getAddress().trim().isEmpty()) candidates.add(a.getAddress());
        String label = a.getLocation();
        if (label != null && !label.trim().isEmpty()) {
            String cleaned = label.replaceAll("(?i),?\\s*(suite|room|unit|ste\\.?|rm\\.?)\\s*[\\w-]+", "").trim();
            if (userArea != null) candidates.add(cleaned + ", " + userArea);
            candidates.add(label);
        }
        tryGeocode(context, candidates, 0, userLat, userLng, cb);
    }

    private static void tryGeocode(Context context, List<String> candidates, int i,
                                   @Nullable Double userLat, @Nullable Double userLng,
                                   LocationHelper.GeocodeCallback cb) {
        if (i >= candidates.size()) { cb.onResult(null); return; }
        LocationHelper.geocode(context, candidates.get(i), latLng -> {
            boolean plausible = latLng != null && (userLat == null || userLng == null
                    || LocationHelper.travel(userLat, userLng, latLng.latitude, latLng.longitude).distanceKm < 300);
            if (plausible) cb.onResult(latLng);
            else tryGeocode(context, candidates, i + 1, userLat, userLng, cb);
        });
    }

    // ---------------------------------------------------------------------------------------
    // What the question is about. Used to show action buttons and for offline answers.

    public enum Topic { NEXT_APPOINTMENT, WHERE, DISTANCE, ACCOMMODATION, LODGING, TASKS, JOURNEY,
        NEARBY, OFFERS, APP_HELP, DATE, CHECK_IN, OTHER }

    public static Topic topicOf(String question) {
        String q = question == null ? "" : question.toLowerCase(Locale.US);
        if (containsAny(q, "hotel", "motel", "place to stay", "places to stay", "stay overnight", "lodging", "airbnb", "somewhere to sleep", "where can i stay"))
            return Topic.LODGING;
        if (containsAny(q, "accommodat", "wheelchair", "interpreter", "translator", "sign language", "walker",
                "hearing aid", "deaf", "blind", "quiet room", "support person", "caregiver", "disab", "mobility", "need a ride", "transport"))
            return Topic.ACCOMMODATION;
        if (containsAny(q, "how far", "distance", "how long will it take", "how long does it take", "how long to get", "travel time", "km away", "miles", "drive there", "get there"))
            return Topic.DISTANCE;
        if (containsAny(q, "check in", "check-in", "checkin", "i'm here", "i am here", "arrived"))
            return Topic.CHECK_IN;
        if (containsAny(q, "where is", "where's", "where do i go", "address", "location", "directions", "map"))
            return q.contains("pharmac") || q.contains("hospital") || q.contains("clinic near") || q.contains("lab")
                    ? Topic.NEARBY : Topic.WHERE;
        if (containsAny(q, "pharmac", "hospital near", "clinic near", "nearby", "near me", "lab near", "urgent care", "emergency room"))
            return Topic.NEARBY;
        if (containsAny(q, "offer", "book", "schedule an", "pick a time", "choose a time", "reschedul"))
            return Topic.OFFERS;
        if (containsAny(q, "task", "to do", "todo", "checklist", "prepare", "bring", "before my"))
            return Topic.TASKS;
        if (containsAny(q, "journey", "instruction", "care plan", "history", "timeline"))
            return Topic.JOURNEY;
        if (containsAny(q, "appointment", "visit", "doctor", "when is", "next"))
            return Topic.NEXT_APPOINTMENT;
        if (containsAny(q, "how do i", "how can i", "how to", "where can i find", "what can you do", "help me use", "use this app", "what does this app"))
            return Topic.APP_HELP;
        if (containsAny(q, "today", "what day", "what time", "date"))
            return Topic.DATE;
        return Topic.OTHER;
    }

    private static boolean containsAny(String q, String... words) {
        for (String w : words) if (q.contains(w)) return true;
        return false;
    }

    // ---------------------------------------------------------------------------------------
    // Offline / fallback answers. Used when n8n can't be reached so the patient still gets help.

    @Nullable
    public static String localAnswer(@NonNull String question, @NonNull Snapshot s) {
        Visit next = s.next();
        String q = question.toLowerCase(Locale.US);
        switch (topicOf(question)) {
            case DISTANCE:
                if (next == null) return "You don't have an upcoming appointment, so there's nothing to measure yet.";
                if (s.nextTravel != null) {
                    return "Your appointment with " + safe(next.appointment.getProviderName(), "your provider")
                            + " at " + safe(next.appointment.getLocation(), "the clinic") + " is " + s.nextTravel.summary()
                            + " Tap Directions for turn-by-turn navigation.";
                }
                return "I couldn't work out the distance because " + safe(s.travelNote, "your location isn't available")
                        + ". Tap Directions and Google Maps will show the route.";
            case WHERE:
                if (next == null) return "You don't have an upcoming appointment right now.";
                return "Your next appointment is with " + safe(next.appointment.getProviderName(), "your provider")
                        + " at " + safe(next.appointment.mapAddress(), "a location that hasn't been added yet")
                        + ", " + next.friendlyWhen() + "."
                        + (s.nextTravel != null ? " It's " + s.nextTravel.summary() : "")
                        + " Tap Directions to open Google Maps.";
            case ACCOMMODATION: {
                String type = AccommodationRequest.guessType(question);
                StringBuilder sb = new StringBuilder();
                if (!s.accommodations.isEmpty() && (q.contains("status") || q.contains("my request") || q.contains("did they"))) {
                    AccommodationRequest r = s.accommodations.get(0);
                    return "Your latest request, " + r.getType() + ", is " + statusWords(r.getStatus()) + "."
                            + (r.getAdminNote() != null && !r.getAdminNote().isEmpty() ? " Your care team says: " + r.getAdminNote() : "");
                }
                sb.append(type != null ? "I can ask your care team to arrange " + type.toLowerCase(Locale.US) + " for you. "
                        : "I can ask your care team for support such as wheelchair access, an interpreter, transport help, or a quiet waiting area. ");
                sb.append("Tap Request accommodation below, check the details, and send it.");
                return sb.toString();
            }
            case LODGING:
                if (!s.lodging.isEmpty()) {
                    StringBuilder sb = new StringBuilder("Here are places to stay near your appointment. ");
                    for (int i = 0; i < Math.min(3, s.lodging.size()); i++) {
                        NearbyPlace p = s.lodging.get(i);
                        sb.append(p.getName()).append(", ").append(String.format(Locale.US, "%.1f km", p.getDistanceKm()))
                                .append(" from the clinic. ");
                    }
                    return sb.append("Tap a place to see it on the map.").toString().trim();
                }
                return "I'll open Google Maps with places to stay near your appointment.";
            case CHECK_IN:
                return "To check in, open Appointments, find today's visit, and tap Check in. The clinic will be told you've arrived.";
            case NEARBY:
                return "The Healthcare Map shows hospitals, clinics, pharmacies and labs near you, with distance and directions. Tap Open Healthcare Map below.";
            case OFFERS:
                if (s.pendingOffers.isEmpty()) return "You don't have any appointment offers waiting. Your care team will send new times to the Appointments screen.";
                return "You have " + s.pendingOffers.size() + " appointment offer" + (s.pendingOffers.size() == 1 ? "" : "s")
                        + " waiting. Open Appointments, pick a time from the list, and tap Confirm.";
            case TASKS:
                if (s.openTasks.isEmpty()) return "Great news, you have no open care tasks right now.";
                StringBuilder sb = new StringBuilder("You have " + s.openTasks.size() + " open task"
                        + (s.openTasks.size() == 1 ? "" : "s") + ". ");
                for (int i = 0; i < Math.min(3, s.openTasks.size()); i++) {
                    sb.append(i + 1).append(". ").append(describe(s.openTasks.get(i))).append(". ");
                }
                return sb.toString().trim();
            case JOURNEY:
                if (s.journey.isEmpty()) return "There are no care instructions in your journey yet.";
                StringBuilder jb = new StringBuilder("Here are your latest care journey steps. ");
                for (int i = 0; i < Math.min(3, s.journey.size()); i++) {
                    JourneyItem j = s.journey.get(i);
                    jb.append(safe(j.getTitle(), "Step"));
                    if (j.getDescription() != null && !j.getDescription().isEmpty()) jb.append(": ").append(j.getDescription());
                    jb.append(". ");
                }
                return jb.toString().trim();
            case NEXT_APPOINTMENT:
                if (next == null) {
                    String extra = s.pendingOffers.isEmpty() ? ""
                            : " You do have " + s.pendingOffers.size() + " appointment offer"
                            + (s.pendingOffers.size() == 1 ? "" : "s") + " waiting for you to choose a time in Appointments.";
                    return "You don't have any upcoming appointments scheduled." + extra;
                }
                return "Your next appointment is " + describe(next, s.now) + "."
                        + (s.nextTravel != null ? " It's " + s.nextTravel.summary() : "");
            case APP_HELP:
                return "I can tell you about your appointments, how far they are, your care tasks and instructions. "
                        + "I can also send accommodation requests to your care team, find places to stay, and open any part of the app. "
                        + "Just ask, for example: how do I check in, or where is my appointment.";
            case DATE:
                return "Today is " + AppointmentDateUtils.formatFriendly(s.now, true) + ".";
            default:
                return null;
        }
    }

    // ---------------------------------------------------------------------------------------

    static String statusWords(String status) {
        if (AccommodationRequest.STATUS_ARRANGED.equals(status)) return "arranged";
        if (AccommodationRequest.STATUS_DECLINED.equals(status)) return "not possible";
        return "waiting for the care team";
    }

    static String describe(Visit v, long now) {
        Appointment a = v.appointment;
        StringBuilder sb = new StringBuilder();
        sb.append("with ").append(safe(a.getProviderName(), "your provider"));
        if (a.getDepartment() != null && !a.getDepartment().isEmpty())
            sb.append(" (").append(a.getDepartment()).append(")");
        sb.append(" on ").append(v.friendlyWhen());
        if (v.at > 0) sb.append(", ").append(AppointmentDateUtils.relativeDay(v.at, now));
        if (a.getLocation() != null && !a.getLocation().isEmpty())
            sb.append(", at ").append(a.getLocation());
        if (a.getAddress() != null && !a.getAddress().isEmpty() && !a.getAddress().equals(a.getLocation()))
            sb.append(" (").append(a.getAddress()).append(")");
        return sb.toString();
    }

    static String describe(CareTask t) {
        StringBuilder sb = new StringBuilder(safe(t.getTitle(), "Task"));
        if (t.getDueDate() != null && !t.getDueDate().isEmpty()) sb.append(", due ").append(t.getDueDate());
        if ("AWAITING_REVIEW".equalsIgnoreCase(t.getStatus())) sb.append(" (waiting for provider review)");
        return sb.toString();
    }

    private static JSONObject visitJson(Visit v, long now) throws JSONException {
        Appointment a = v.appointment;
        JSONObject o = new JSONObject();
        o.put("provider", safe(a.getProviderName(), ""));
        o.put("department", safe(a.getDepartment(), ""));
        o.put("location", safe(a.getLocation(), ""));
        if (a.getAddress() != null) o.put("address", a.getAddress());
        o.put("status", safe(a.getStatus(), "CONFIRMED"));
        o.put("when", v.friendlyWhen());
        if (v.at > 0) {
            o.put("dateIso", AppointmentDateUtils.formatIso(v.at));
            o.put("relative", AppointmentDateUtils.relativeDay(v.at, now));
        }
        if (a.getNotes() != null && !a.getNotes().isEmpty()) o.put("notes", a.getNotes());
        return o;
    }

    private static JSONArray tasksJson(List<CareTask> list) throws JSONException {
        JSONArray arr = new JSONArray();
        for (CareTask t : list) {
            JSONObject o = new JSONObject();
            o.put("title", safe(t.getTitle(), ""));
            o.put("description", safe(t.getDescription(), ""));
            o.put("dueDate", safe(t.getDueDate(), ""));
            o.put("status", safe(t.getStatus(), "PENDING"));
            if (t.getReason() != null) o.put("reason", t.getReason());
            if (t.getAssignedBy() != null) o.put("assignedBy", t.getAssignedBy());
            arr.put(o);
        }
        return arr;
    }

    @Nullable
    private static <T> T safeGet(DataSnapshot c, Class<T> type) {
        try {
            return c.getValue(type);
        } catch (Exception e) {
            return null;
        }
    }

    static String safe(String v, String fallback) {
        return v == null || v.trim().isEmpty() ? fallback : v.trim();
    }
}
