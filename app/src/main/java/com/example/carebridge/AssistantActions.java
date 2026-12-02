package com.example.carebridge;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Adds tappable action buttons under an assistant answer, chosen from what the patient
 * asked (and the AI's intent, when n8n sends one). This is what lets the assistant
 * actually do things in the app: give directions, open screens, send accommodation
 * requests, list places to stay.
 */
public final class AssistantActions {

    private AssistantActions() { }

    enum Action { DIRECTIONS, VIEW_MAP, APPOINTMENTS, ACCOMMODATION, STAY, TASKS, JOURNEY, NEARBY_MAP }

    public static void attach(Activity activity, View bubble, String question, @Nullable String aiIntent,
                              AssistantContextBuilder.Snapshot s, UserSession session,
                              AccommodationDialog.OnSubmitted onSubmitted) {
        LinearLayout row = bubble.findViewById(R.id.actionsRow);
        LinearLayout extra = bubble.findViewById(R.id.extraList);
        if (row == null) return;

        Set<Action> actions = new LinkedHashSet<>();
        addFor(AssistantContextBuilder.topicOf(question), actions, s);
        AssistantContextBuilder.Topic fromAi = topicFromIntent(aiIntent);
        if (fromAi != null) addFor(fromAi, actions, s);

        for (Action a : actions) {
            row.addView(pill(activity, label(a), v -> run(activity, a, question, s, session, onSubmitted)));
        }

        // Places to stay: list them right in the chat.
        if (actions.contains(Action.STAY) && !s.lodging.isEmpty() && extra != null) {
            extra.setVisibility(View.VISIBLE);
            for (int i = 0; i < Math.min(5, s.lodging.size()); i++) {
                NearbyPlace p = s.lodging.get(i);
                String text = "🏨  " + p.getName() + "\n" + String.format(Locale.US, "%.1f km from your clinic", p.getDistanceKm())
                        + (p.getRating() > 0 ? String.format(Locale.US, " · ★ %.1f", p.getRating()) : "");
                TextView item = pill(activity, text, v -> LocationHelper.openPlace(activity, p));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(activity, 6);
                item.setLayoutParams(lp);
                extra.addView(item);
            }
        }
    }

    private static void addFor(AssistantContextBuilder.Topic topic, Set<Action> out, AssistantContextBuilder.Snapshot s) {
        boolean hasNext = s.next() != null;
        switch (topic) {
            case NEXT_APPOINTMENT:
            case WHERE:
            case DISTANCE:
                if (hasNext) { out.add(Action.DIRECTIONS); out.add(Action.VIEW_MAP); }
                out.add(Action.APPOINTMENTS);
                if (topic != AssistantContextBuilder.Topic.DISTANCE) out.add(Action.ACCOMMODATION);
                break;
            case CHECK_IN:
            case OFFERS:
                out.add(Action.APPOINTMENTS);
                break;
            case ACCOMMODATION:
                out.add(Action.ACCOMMODATION);
                break;
            case LODGING:
                out.add(Action.STAY);
                if (hasNext) out.add(Action.DIRECTIONS);
                break;
            case TASKS:
                out.add(Action.TASKS);
                break;
            case JOURNEY:
                out.add(Action.JOURNEY);
                break;
            case NEARBY:
                out.add(Action.NEARBY_MAP);
                break;
            case APP_HELP:
                out.add(Action.APPOINTMENTS);
                out.add(Action.TASKS);
                out.add(Action.ACCOMMODATION);
                out.add(Action.NEARBY_MAP);
                break;
            default:
                break;
        }
    }

    @Nullable
    static AssistantContextBuilder.Topic topicFromIntent(@Nullable String intent) {
        if (intent == null) return null;
        switch (intent.toUpperCase(Locale.US)) {
            case "GET_UPCOMING_APPOINTMENTS":
            case "GET_APPOINTMENT_DETAILS": return AssistantContextBuilder.Topic.NEXT_APPOINTMENT;
            case "GET_DISTANCE":
            case "GET_DIRECTIONS": return AssistantContextBuilder.Topic.DISTANCE;
            case "REQUEST_ACCOMMODATION": return AssistantContextBuilder.Topic.ACCOMMODATION;
            case "FIND_PLACES_TO_STAY": return AssistantContextBuilder.Topic.LODGING;
            case "GET_CARE_TASKS": return AssistantContextBuilder.Topic.TASKS;
            case "GET_HEALTHCARE_JOURNEY": return AssistantContextBuilder.Topic.JOURNEY;
            case "FIND_NEARBY_SERVICES": return AssistantContextBuilder.Topic.NEARBY;
            case "APP_HELP": return AssistantContextBuilder.Topic.APP_HELP;
            default: return null;
        }
    }

    private static String label(Action a) {
        switch (a) {
            case DIRECTIONS: return "🧭  Directions";
            case VIEW_MAP: return "🗺️  View on map";
            case APPOINTMENTS: return "📅  Appointments";
            case ACCOMMODATION: return "♿  Request accommodation";
            case STAY: return "🏨  Places to stay";
            case TASKS: return "📋  My tasks";
            case JOURNEY: return "🩺  My journey";
            case NEARBY_MAP: return "🏥  Healthcare map";
            default: return a.name();
        }
    }

    private static void run(Activity activity, Action a, String question, AssistantContextBuilder.Snapshot s,
                            UserSession session, AccommodationDialog.OnSubmitted onSubmitted) {
        AssistantContextBuilder.Visit next = s.next();
        switch (a) {
            case DIRECTIONS:
                if (next != null) LocationHelper.openDirections(activity, next.appointment.mapAddress(), s.nextLatLng);
                break;
            case VIEW_MAP:
                if (next != null) {
                    Intent i = new Intent(activity, AppointmentLocationActivity.class);
                    i.putExtra("clinicName", AssistantContextBuilder.safe(next.appointment.getProviderName(), "Appointment"));
                    i.putExtra("clinicAddress", AssistantContextBuilder.safe(next.appointment.mapAddress(), ""));
                    if (s.nextLatLng != null) {
                        i.putExtra("clinicLatitude", s.nextLatLng.latitude);
                        i.putExtra("clinicLongitude", s.nextLatLng.longitude);
                    }
                    activity.startActivity(i);
                }
                break;
            case APPOINTMENTS:
                new AppointmentsDialog(activity, session.getUserId()).show();
                break;
            case ACCOMMODATION:
                new AccommodationDialog(activity, session.getUserId(), session.getFullName(),
                        AccommodationRequest.guessType(question),
                        AccommodationRequest.guessType(question) != null ? question : null,
                        next == null ? null : next.appointment.getId())
                        .setOnSubmitted(onSubmitted)
                        .show();
                break;
            case STAY:
                if (next != null) {
                    String where = AssistantContextBuilder.safe(next.appointment.mapAddress(), "");
                    if (s.nextLatLng != null) where = s.nextLatLng.latitude + "," + s.nextLatLng.longitude;
                    LocationHelper.openMapSearch(activity, "hotels near " + where);
                } else {
                    LocationHelper.openMapSearch(activity, "hotels near me");
                }
                break;
            case TASKS:
                new TasksDialog(activity, session.getUserId()).show();
                break;
            case JOURNEY:
                activity.startActivity(new Intent(activity, activity_journey.class));
                break;
            case NEARBY_MAP:
                activity.startActivity(new Intent(activity, NearbyServicesActivity.class));
                break;
        }
    }

    private static TextView pill(Activity activity, String text, View.OnClickListener click) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(0xFF173B57);
        tv.setBackgroundResource(R.drawable.bg_action_pill);
        int h = dp(activity, 12), v = dp(activity, 7);
        tv.setPadding(h, v, h, v);
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(activity, 6));
        tv.setLayoutParams(lp);
        return tv;
    }

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
