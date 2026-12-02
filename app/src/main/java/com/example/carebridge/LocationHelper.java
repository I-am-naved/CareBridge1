package com.example.carebridge;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.libraries.places.api.Places;
import com.google.android.libraries.places.api.model.CircularBounds;
import com.google.android.libraries.places.api.model.Place;
import com.google.android.libraries.places.api.net.PlacesClient;
import com.google.android.libraries.places.api.net.SearchNearbyRequest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Location utilities shared by the assistant and the appointment screens:
 * current position, address → coordinates, distance / travel estimates,
 * places to stay near an appointment, and Google Maps intents.
 */
public final class LocationHelper {

    public interface LocationCallback { void onResult(@Nullable Location location); }
    public interface GeocodeCallback { void onResult(@Nullable LatLng latLng); }
    public interface PlacesCallback { void onResult(@NonNull List<NearbyPlace> places, @Nullable String error); }

    /** Straight-line distance plus rough travel-time estimates. */
    public static class TravelInfo {
        public final double distanceKm;
        public final int driveMinutes;
        public final int transitMinutes;
        public final int walkMinutes;

        TravelInfo(double distanceKm) {
            this.distanceKm = distanceKm;
            double roadKm = distanceKm * 1.3;                       // roads aren't straight lines
            this.driveMinutes = (int) Math.max(2, Math.round(roadKm / 40.0 * 60 + 3)); // ~40 km/h in town + parking
            this.transitMinutes = (int) Math.max(5, Math.round(roadKm / 20.0 * 60 + 8));
            this.walkMinutes = (int) Math.max(1, Math.round(roadKm / 4.8 * 60));
        }

        public String distanceText() {
            if (distanceKm < 1) return Math.round(distanceKm * 1000 / 10.0) * 10 + " metres";
            return String.format(Locale.US, "%.1f km", distanceKm);
        }

        public String summary() {
            StringBuilder sb = new StringBuilder("about " + distanceText() + " away. ");
            sb.append("That's roughly ").append(minutes(driveMinutes)).append(" by car");
            if (distanceKm <= 3) sb.append(" or ").append(minutes(walkMinutes)).append(" walking");
            else sb.append(" or ").append(minutes(transitMinutes)).append(" by bus");
            sb.append(".");
            return sb.toString();
        }

        static String minutes(int m) {
            if (m < 60) return m + " minute" + (m == 1 ? "" : "s");
            int h = m / 60, r = m % 60;
            return h + " hour" + (h == 1 ? "" : "s") + (r > 0 ? " " + r + " minutes" : "");
        }
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, LatLng> GEOCODE_CACHE = new HashMap<>();

    private LocationHelper() { }

    public static boolean hasLocationPermission(Context c) {
        return ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Current location, or the last known one; gives up after 6 seconds. */
    public static void getCurrentLocation(@NonNull Context context, @NonNull LocationCallback cb) {
        if (!hasLocationPermission(context)) { cb.onResult(null); return; }
        AtomicBoolean done = new AtomicBoolean(false);
        FusedLocationProviderClient client = LocationServices.getFusedLocationProviderClient(context);
        CancellationTokenSource cts = new CancellationTokenSource();
        MAIN.postDelayed(() -> {
            if (done.compareAndSet(false, true)) {
                cts.cancel();
                lastKnown(client, cb);
            }
        }, 6000);
        try {
            client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.getToken())
                    .addOnSuccessListener(loc -> {
                        if (!done.compareAndSet(false, true)) return;
                        if (loc != null) cb.onResult(loc);
                        else lastKnown(client, cb);
                    })
                    .addOnFailureListener(e -> {
                        if (done.compareAndSet(false, true)) lastKnown(client, cb);
                    });
        } catch (SecurityException e) {
            if (done.compareAndSet(false, true)) cb.onResult(null);
        }
    }

    private static void lastKnown(FusedLocationProviderClient client, LocationCallback cb) {
        try {
            client.getLastLocation()
                    .addOnSuccessListener(cb::onResult)
                    .addOnFailureListener(e -> cb.onResult(null));
        } catch (SecurityException e) {
            cb.onResult(null);
        }
    }

    /** Address text → coordinates, off the main thread. Results are cached. */
    public static void geocode(@NonNull Context context, @Nullable String address, @NonNull GeocodeCallback cb) {
        if (address == null || address.trim().isEmpty() || !Geocoder.isPresent()) { cb.onResult(null); return; }
        String key = address.trim().toLowerCase(Locale.US);
        synchronized (GEOCODE_CACHE) {
            if (GEOCODE_CACHE.containsKey(key)) { cb.onResult(GEOCODE_CACHE.get(key)); return; }
        }
        Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            LatLng result = null;
            try {
                List<Address> list = new Geocoder(app, Locale.getDefault()).getFromLocationName(address, 1);
                if (list != null && !list.isEmpty()) {
                    result = new LatLng(list.get(0).getLatitude(), list.get(0).getLongitude());
                }
            } catch (Exception ignored) { }
            LatLng finalResult = result;
            synchronized (GEOCODE_CACHE) { GEOCODE_CACHE.put(key, finalResult); }
            MAIN.post(() -> cb.onResult(finalResult));
        });
    }

    /** Coordinates → "Kamloops" style area name (best effort, off the main thread). */
    public static void areaName(@NonNull Context context, double lat, double lng, @NonNull java.util.function.Consumer<String> cb) {
        Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            String name = null;
            try {
                List<Address> list = new Geocoder(app, Locale.getDefault()).getFromLocation(lat, lng, 1);
                if (list != null && !list.isEmpty()) {
                    Address a = list.get(0);
                    name = a.getLocality() != null ? a.getLocality() : a.getSubAdminArea();
                }
            } catch (Exception ignored) { }
            String finalName = name;
            MAIN.post(() -> cb.accept(finalName));
        });
    }

    public static TravelInfo travel(double fromLat, double fromLng, double toLat, double toLng) {
        float[] out = new float[1];
        Location.distanceBetween(fromLat, fromLng, toLat, toLng, out);
        return new TravelInfo(out[0] / 1000.0);
    }

    // -------------------------------------------------------------------------------------
    // Places to stay

    public static void findPlacesToStay(@NonNull Context context, @NonNull LatLng near, @NonNull PlacesCallback cb) {
        String key = mapsApiKey(context);
        if (key == null || key.trim().isEmpty()) {
            cb.onResult(new ArrayList<>(), "The Google Maps key is missing.");
            return;
        }
        try {
            if (!Places.isInitialized()) Places.initializeWithNewPlacesApiEnabled(context.getApplicationContext(), key);
            PlacesClient client = Places.createClient(context.getApplicationContext());
            List<Place.Field> fields = Arrays.asList(Place.Field.ID, Place.Field.DISPLAY_NAME,
                    Place.Field.FORMATTED_ADDRESS, Place.Field.LOCATION, Place.Field.RATING,
                    Place.Field.INTERNATIONAL_PHONE_NUMBER, Place.Field.WEBSITE_URI);
            SearchNearbyRequest req = SearchNearbyRequest.builder(CircularBounds.newInstance(near, 5000), fields)
                    .setIncludedTypes(Arrays.asList("lodging"))
                    .setMaxResultCount(8)
                    .setRankPreference(SearchNearbyRequest.RankPreference.DISTANCE)
                    .build();
            client.searchNearby(req).addOnSuccessListener(resp -> {
                List<NearbyPlace> out = new ArrayList<>();
                for (Place p : resp.getPlaces()) {
                    if (p.getLocation() == null || p.getDisplayName() == null) continue;
                    float[] d = new float[1];
                    Location.distanceBetween(near.latitude, near.longitude, p.getLocation().latitude, p.getLocation().longitude, d);
                    out.add(new NearbyPlace(p.getId() == null ? "" : p.getId(), p.getDisplayName(),
                            p.getFormattedAddress() == null ? "" : p.getFormattedAddress(), "lodging",
                            p.getLocation().latitude, p.getLocation().longitude, d[0] / 1000.0,
                            p.getInternationalPhoneNumber() == null ? "" : p.getInternationalPhoneNumber(),
                            "", p.getWebsiteUri() == null ? "" : p.getWebsiteUri().toString(),
                            p.getRating() == null ? 0.0 : p.getRating()));
                }
                Collections.sort(out, Comparator.comparingDouble(NearbyPlace::getDistanceKm));
                cb.onResult(out, null);
            }).addOnFailureListener(e -> cb.onResult(new ArrayList<>(), e.getMessage()));
        } catch (Exception e) {
            cb.onResult(new ArrayList<>(), e.getMessage());
        }
    }

    @Nullable
    public static String mapsApiKey(Context context) {
        try {
            ApplicationInfo info = context.getPackageManager()
                    .getApplicationInfo(context.getPackageName(), PackageManager.GET_META_DATA);
            return info.metaData == null ? null : info.metaData.getString("com.google.android.geo.API_KEY");
        } catch (Exception e) {
            return null;
        }
    }

    // -------------------------------------------------------------------------------------
    // Google Maps intents

    public static void openDirections(@NonNull Context context, @Nullable String address, @Nullable LatLng latLng) {
        String dest = latLng != null ? latLng.latitude + "," + latLng.longitude : address;
        if (dest == null || dest.trim().isEmpty()) return;
        Intent nav = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(dest)));
        nav.setPackage("com.google.android.apps.maps");
        try {
            context.startActivity(nav);
        } catch (Exception e) {
            context.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(dest))));
        }
    }

    public static void openMapSearch(@NonNull Context context, @NonNull String query) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query)));
        try {
            context.startActivity(i);
        } catch (Exception e) {
            context.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(query))));
        }
    }

    public static void openPlace(@NonNull Context context, @NonNull NearbyPlace place) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + place.getLatitude() + "," + place.getLongitude()
                + "?q=" + Uri.encode(place.getName() + ", " + place.getAddress())));
        try {
            context.startActivity(i);
        } catch (Exception e) {
            openMapSearch(context, place.getName() + " " + place.getAddress());
        }
    }
}
