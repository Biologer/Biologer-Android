package org.biologer.biologer.workers;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Data;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.biologer.biologer.SettingsManager;
import org.biologer.biologer.helpers.ObjectBoxHelper;
import org.biologer.biologer.helpers.WeatherValidator;
import org.biologer.biologer.network.RetrofitClient;
import org.biologer.biologer.network.json.APITimedCounts;
import org.biologer.biologer.network.json.APITimedCountsResponse;
import org.biologer.biologer.sql.TimedCountDb;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import retrofit2.Response;

public class TimeCountsUploadWorker extends Worker {
    private static final String TAG = "Biologer.UploadTC";

    public TimeCountsUploadWorker(
            @NonNull Context context,
            @NonNull WorkerParameters params
    ) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        long timedCountId = getInputData().getLong("timed_count_id", -1);
        if (timedCountId == -1) {
            return Result.success();
        }

        try {
            TimedCountDb timedCount = ObjectBoxHelper.getTimeCountById(timedCountId);
            if (timedCount == null) return Result.success();

            // Capture the edited observations before uploading (lost-update protection)
            long uploadedEditVersion = timedCount.getEditVersion();

            // Records marked for deletion are handled by DeleteRecordWorker.
            if (timedCount.isPendingDelete()) {
                Log.i(TAG, "TimedCount " + timedCountId + " is marked for deletion, skipping upload.");
                return Result.success();
            }

            // Idempotency guard: nothing to do if the record is already synced
            // and hasn't been modified locally since. This also makes it safe to
            // enqueue the same record more than once (e.g. overlapping triggers).
            if (timedCount.isUploaded() && !timedCount.isModified()) {
                Log.i(TAG, "TimedCount " + timedCountId + " already uploaded and not modified locally!");
                return Result.success();
            }

            APITimedCounts api = new APITimedCounts();
            api.getFromTimedCountDatabase(timedCount);
            Log.d(TAG, "TIME COUNT API start time: " + api.getStartTime());

            // Pre-upload validation: check weather parameters before sending
            Map<String, String> validationErrors = WeatherValidator.validateAll(
                    api.getWindDirection(),
                    api.getWindSpeed(),
                    api.getHumidityPercentage(),
                    api.getCloudCoverPercentage(),
                    api.getAtmosphericPressureHPa(),
                    api.getCountDurationMinutes(),
                    api.getTemperatureCelsius()
            );
            if (!validationErrors.isEmpty()) {
                String errorMsg = formatValidationErrors(validationErrors);
                Log.e(TAG, "Pre-upload validation failed for timed count " + timedCountId + ": " + errorMsg);
                Data errorData = new Data.Builder()
                        .putInt("error_code", 422)
                        .putString("error_message", errorMsg)
                        .putBoolean("is_validation_error", true)
                        .build();
                return Result.failure(errorData);
            }

            Response<APITimedCountsResponse> response;
            // The server ID is the authoritative marker of "exists on the server".
            // Do not also require the uploaded flag here: if the two ever diverge
            // (migration, partial write), requiring both would create a duplicate.
            if (timedCount.getServerId() != null) {
                Log.d(TAG, "Time count exists on server, should update.");
                response = RetrofitClient.getService(SettingsManager.getDatabaseName())
                        .updateTimedCount(timedCount.getServerId(), api)
                        .execute();
            } else {
                Log.d(TAG, "New time count, should upload.");
                response = RetrofitClient.getService(SettingsManager.getDatabaseName())
                        .uploadTimedCount(api)
                        .execute();
            }

            int code = response.code();
            if (code == 429 || (code >= 500 && code <= 599)) {
                return Result.retry();
            }

            if (response.isSuccessful() && response.body() != null) {
                Long newServerId = response.body().getData() != null
                        ? response.body().getData().getId()
                        : null;

                if (newServerId == null) {
                    // Server accepted the request but returned no ID. Do NOT mark
                    // the record as uploaded, otherwise the next edit would take
                    // the create path and produce a duplicate on the server.
                    Log.e(TAG, "Server returned no ID for timed count " + timedCountId);
                    return Result.failure(new Data.Builder()
                            .putInt("error_code", 0)
                            .putString("error_message", "Server returned no timed count ID!")
                            .build());
                }

                // Lost-update protection
                TimedCountDb fresh = ObjectBoxHelper.getTimeCountById(timedCountId);
                if (fresh == null) {
                    // Record was deleted locally while the upload was in flight.
                    Log.i(TAG, "TimedCount " + timedCountId + " was removed during upload, skipping sync write.");
                    return Result.success();
                }
                if (fresh.isPendingDelete()) {
                    // Marked for deletion during the upload; DeleteRecordWorker handles it.
                    Log.i(TAG, "TimedCount " + timedCountId + " was marked for deletion during upload, skipping sync write.");
                    return Result.success();
                }

                fresh.setServerId(newServerId);
                fresh.setUploaded(true);
                if (fresh.getEditVersion() == uploadedEditVersion) {
                    // No local edit happened during the upload: safe to mark synced.
                    fresh.setModified(false);
                } else {
                    // The record was edited during the upload. Keep modified=true and
                    // the fresh (edited) field values so the next sync re-uploads the
                    // new data — the edit is not lost.
                    Log.i(TAG, "TimedCount " + timedCountId
                            + " was edited during upload; keeping modified=true for the next sync.");
                }

                long localId = ObjectBoxHelper.setTimedCount(fresh);

                Log.d(TAG, "TimedCount " + timedCountId
                        + " (returned local ID " + localId +
                        ") synchronised. Server ID: " + newServerId);
                Data output = new Data.Builder()
                        .putLong("uploadedTimeCountId", timedCountId)
                        .build();
                return Result.success(output);
            }

            // Server returned a non-success response — try to parse validation errors
            String errorBody = parseServerValidationError(response);
            if (errorBody == null || errorBody.isEmpty()) {
                errorBody = !response.message().isEmpty()
                        ? response.message()
                        : "Unknown error!";
            }

            Data errorData = new Data.Builder()
                    .putInt("error_code", code)
                    .putString("error_message", errorBody)
                    .putBoolean("is_validation_error", code == 422)
                    .build();
            Log.e(TAG, "Error (" + code + "): " + errorBody);
            return Result.failure(errorData);

        } catch (IOException e) {
            // Connection lost (Retry)
            Log.e(TAG, "Network connection lost during time count upload", e);
            return Result.retry();
        } catch (Exception e) {
            // Other error
            Log.e(TAG, "Upload failed for entry " + timedCountId + ": " + e);
            Data errorData = new Data.Builder()
                    .putInt("error_code", 0)
                    .putString("error_message", e.toString())
                    .build();
            return Result.failure(errorData);
        }
    }

    /**
     * Attempts to parse the server's validation error response body.
     * Expected format:
     * <pre>
     * {"message":"...","errors":{"wind_direction":["msg1"],"wind_speed":["msg2"]}}
     * </pre>
     *
     * @return a human-readable error string, or null if parsing failed
     */
    private String parseServerValidationError(Response<APITimedCountsResponse> response) {
        try {
            // Retrofit doesn't give us the raw body on error responses directly,
            // but we can use errorBody() which returns a ResponseBody
            okhttp3.ResponseBody errorResponse = response.errorBody();
            if (errorResponse == null) return null;

            String rawJson = errorResponse.string();
            Log.d(TAG, "Server error body: " + rawJson);

            ObjectMapper mapper = new ObjectMapper();
            Map<String, Object> errorMap = mapper.readValue(rawJson,
                    new TypeReference<>() {
                    });

            @SuppressWarnings("unchecked")
            Map<String, List<String>> errors = (Map<String, List<String>>) errorMap.get("errors");

            Map<String, String> parsedErrors = WeatherValidator.parseServerErrors(errors);
            if (!parsedErrors.isEmpty()) {
                return formatValidationErrors(parsedErrors);
            }

            // Fallback to the top-level "message" field
            Object message = errorMap.get("message");
            if (message instanceof String) {
                return (String) message;
            }

        } catch (Exception e) {
            Log.w(TAG, "Could not parse server error body", e);
        }
        return null;
    }

    /**
     * Formats a map of field→error into a readable string.
     * Example: "wind_direction: The selected wind direction is invalid.; wind_speed: The wind speed may not be greater than 12."
     */
    private String formatValidationErrors(Map<String, String> errors) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : errors.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(entry.getKey()).append(": ").append(entry.getValue());
        }
        return sb.toString();
    }
}