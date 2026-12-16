package org.biologer.biologer.helpers;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;

import org.biologer.biologer.SettingsManager;
import org.biologer.biologer.network.InternetConnection;
import org.biologer.biologer.network.RetrofitClient;
import org.biologer.biologer.network.json.ElevationResponse;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class ElevationHelper {

    private static final String TAG = "Biologer.ElevationHelper";

    public interface ElevationCallback {
        void onSuccess(Long elevation);
        void onFailure(Throwable t);
    }

    /**
     * Checks if an elevation string value is invalid (null, empty, or <= 0).
     */
    public static boolean isElevationInvalid(String elevation) {
        if (elevation == null || elevation.trim().isEmpty()) {
            return true;
        }
        try {
            return Double.parseDouble(elevation.trim()) <= 0;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    /**
     * Checks if a Double elevation value is invalid (null or <= 0).
     */
    public static boolean isElevationInvalid(Double elevation) {
        return elevation == null || elevation <= 0;
    }

    /**
     * Fetches elevation from the online API asynchronously.
     * @param context Context to check internet connectivity.
     * @param latitude Latitude coordinate.
     * @param longitude Longitude coordinate.
     * @param callback Callback to receive result or error.
     * @return Call<ElevationResponse> object if request was started, or null if offline/invalid URL.
     */
    public static Call<ElevationResponse> fetchElevation(Context context, double latitude, double longitude, ElevationCallback callback) {
        if (!InternetConnection.isConnected(context)) {
            Log.d(TAG, "No internet connection, skipping elevation fetch.");
            if (callback != null) callback.onFailure(new Exception("No internet connection"));
            return null;
        }

        String databaseUrl = SettingsManager.getDatabaseName();
        if (databaseUrl == null || databaseUrl.trim().isEmpty()) {
            Log.w(TAG, "Database URL is null or empty, skipping elevation fetch.");
            if (callback != null) callback.onFailure(new Exception("Empty database URL"));
            return null;
        }

        Call<ElevationResponse> call = RetrofitClient
                .getService(databaseUrl)
                .getElevation(latitude, longitude);

        Log.d(TAG, "Requesting altitude for Latitude: " + latitude + "; Longitude: " + longitude);
        call.enqueue(new Callback<>() {
            @Override
            public void onResponse(@NonNull Call<ElevationResponse> call, @NonNull Response<ElevationResponse> response) {
                if (response.body() != null) {
                    Long elev = response.body().getElevation();
                    Log.d(TAG, "Elevation for point (" + latitude + ", " + longitude + ") is " + elev);
                    if (callback != null) {
                        callback.onSuccess(elev);
                    }
                } else {
                    if (callback != null) {
                        callback.onFailure(new Exception("Response body is null"));
                    }
                }
            }

            @Override
            public void onFailure(@NonNull Call<ElevationResponse> call, @NonNull Throwable t) {
                Log.w(TAG, "Failed to fetch elevation: " + t.getMessage());
                if (callback != null) {
                    callback.onFailure(t);
                }
            }
        });

        return call;
    }
}
