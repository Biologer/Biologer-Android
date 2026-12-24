package org.biologer.biologer.workers;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Data;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.biologer.biologer.App;
import org.biologer.biologer.SettingsManager;
import org.biologer.biologer.helpers.ObjectBoxHelper;
import org.biologer.biologer.network.RetrofitClient;
import org.biologer.biologer.network.json.APIEntry;
import org.biologer.biologer.network.json.APIEntryPhotos;
import org.biologer.biologer.network.json.APIEntryResponse;
import org.biologer.biologer.network.json.FieldObservationDataActivity;
import org.biologer.biologer.network.json.UploadFileResponse;
import org.biologer.biologer.sql.EntryDb;
import org.biologer.biologer.sql.ObservationActivityDb;
import org.biologer.biologer.sql.PhotoDb;
import org.biologer.biologer.sql.TimedCountDb;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import retrofit2.Response;

public class ObservationUploadWorker extends Worker {

    private static final String TAG = "Biologer.UploadObs";

    public ObservationUploadWorker(
            @NonNull Context context,
            @NonNull WorkerParameters params
    ) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        long entryId = getInputData().getLong("observation_id", -1);
        EntryDb entry = ObjectBoxHelper.getObservationById(entryId);

        if (entry == null) {
            return Result.success();
        }

        if (entry.isUploaded() && !entry.isModified()) {
            Log.i(TAG, "Entry " + entryId + " already uploaded and not modified locally!");
            return Result.success();
        }

        // Records marked for deletion are handled by DeleteRecordWorker.
        if (entry.isPendingDelete()) {
            Log.i(TAG, "Entry " + entryId + " is marked for deletion, skipping upload.");
            return Result.success();
        }

        // Verify the timed count this observation belongs to is in a sendable
        // state: it must exist locally, must not be pending deletion, and must
        // already have a server ID (otherwise the observation would be orphaned
        // on the server without its timed count).
        Long timedCountId = entry.getTimeCountId();
        if (timedCountId != null) {
            TimedCountDb timedCount = ObjectBoxHelper.getTimeCountById(timedCountId);
            if (timedCount == null) {
                Log.e(TAG, "Entry " + entryId + " references timed count " + timedCountId
                        + " which is missing locally.");
                return Result.failure(new Data.Builder()
                        .putInt("error_code", 404)
                        .putString("error_message", "Timed count is missing locally!")
                        .build());
            }
            if (timedCount.isPendingDelete()) {
                Log.i(TAG, "Timed count of entry " + entryId
                        + " is marked for deletion, skipping upload.");
                return Result.success();
            }
            if (timedCount.getServerId() == null) {
                // The timed count has not been uploaded yet. Retry in the hope
                // that a later sync will upload it first.
                if (getRunAttemptCount() < 3) {
                    Log.w(TAG, "Timed count of entry " + entryId
                            + " has no server ID yet, retrying.");
                    return Result.retry();
                }
                Log.e(TAG, "Timed count of entry " + entryId
                        + " still has no server ID after retries.");
                return Result.failure(new Data.Builder()
                        .putInt("error_code", 0)
                        .putString("error_message", "Timed count is not uploaded yet!")
                        .build());
            }
        }

        try {
            // Part 1. Upload photos
            List<APIEntryPhotos> photosForApi = new ArrayList<>();

            for (PhotoDb photoDb : entry.photos) {
                int photoLicense = (photoDb.getLicenseId() == null || photoDb.getLicenseId() == 0)
                        ? ObjectBoxHelper.getImageLicense()
                        : photoDb.getLicenseId();

                if (photoDb.getServerId() > 0) {
                    // Image uploaded, sending its ID
                    APIEntryPhotos existingPhoto = new APIEntryPhotos();
                    existingPhoto.setId(photoDb.getServerId());
                    existingPhoto.setPath(null);
                    existingPhoto.setLicense(photoLicense);
                    photosForApi.add(existingPhoto);
                    Log.d(TAG, "Image license. EntryDb=" + entry.getImageLicence()
                            + ", UserDb=" + ObjectBoxHelper.getImageLicense()
                            + ", PhotoDb=" + photoDb.getLicenseId());
                    Log.d(TAG, "Image already on server, sending ID: " + photoDb.getServerId());
                } else if (isRecentlyUploaded(photoDb)) {
                    // The file was uploaded before (uploads/photos) but the
                    // observation itself did not sync yet. Reuse the server-side
                    // path instead of uploading the file again — this avoids
                    // orphan files on the server after repeated failed attempts.
                    // The server removes uploaded files older than ~1 day, so
                    // only recent uploads can be reused.
                    APIEntryPhotos reusedPhoto = new APIEntryPhotos();
                    reusedPhoto.setPath(photoDb.getServerPath());
                    reusedPhoto.setLicense(photoLicense);
                    photosForApi.add(reusedPhoto);
                    Log.d(TAG, "Reusing already uploaded photo path: " + photoDb.getServerPath());
                } else {
                    // New image, should be uploaded first
                    APIEntryPhotos newPhoto = uploadPhotoSync(photoDb);
                    photosForApi.add(newPhoto);
                }
            }

            // Part 2. Upload observation
            APIEntry api = new APIEntry();
            api.getFromEntryDb(entry);
            api.setPhotos(photosForApi);

            Response<APIEntryResponse> response;
            if (entry.getServerId() != null && entry.getServerId() != 0) {
                // Update
                Integer userId = ObjectBoxHelper.getUserId();
                api.setObservedById(userId);
                api.setIdentifiedById(userId);
                api.setReason("User updated observation via Android app");
                Log.d(TAG, "Updating existing field observation with server ID: " + entry.getServerId());
                response = RetrofitClient.getService(SettingsManager.getDatabaseName())
                        .updateEntry(entry.getServerId(), api)
                        .execute();
            } else {
                // Create
                Log.d(TAG, "Uploading new field observation.");
                response = RetrofitClient.getService(SettingsManager.getDatabaseName())
                        .uploadEntry(api)
                        .execute();
            }

            int code = response.code();
            Log.d(TAG, "Server returned response code: " + code);
            if (code == 429 || (code >= 500 && code <= 599)) {
                return Result.retry();
            }

            if (response.isSuccessful() && response.body() != null) {
                APIEntryResponse.Data responseData = response.body().getData();
                Long serverId = responseData != null ? responseData.getId() : null;

                if (serverId == null) {
                    // Server accepted the request but returned no ID. Persist the
                    // photo state we have, but do NOT mark the entry as uploaded —
                    // otherwise the next edit would take the create path and
                    // produce a duplicate observation on the server.
                    ObjectBoxHelper.setObservation(entry);
                    Log.e(TAG, "Server returned no ID for entry " + entryId);
                    return Result.failure(new Data.Builder()
                            .putInt("error_code", 0)
                            .putString("error_message", "Server returned no observation ID!")
                            .build());
                }

                // Part 1: Update the entry itself
                entry.setServerId(serverId);
                entry.setUploaded(true);
                entry.setModified(false);

                // Part 2: Update the photos with the ID and URL 1received from the server
                List<APIEntryResponse.PhotoResponseData> photosFromServer = responseData.getPhotos();
                if (photosFromServer != null && !photosFromServer.isEmpty()) {

                    for (PhotoDb localPhoto : entry.photos) {
                        if (localPhoto.getLocalPath() == null || localPhoto.getLocalPath().isEmpty()) {
                            // Photo has not been downloaded to this device yet,
                            // nothing to match it against.
                            continue;
                        }
                        String localFileName = new File(localPhoto.getLocalPath()).getName();

                        for (APIEntryResponse.PhotoResponseData serverPhoto : photosFromServer) {
                            Log.d(TAG, "Local: " + localFileName + "; Server: " + serverPhoto.getPath());
                            if (serverPhoto.getPath() != null && serverPhoto.getPath().contains(localFileName)) {
                                localPhoto.setServerId(serverPhoto.getId());
                                localPhoto.setServerPath(serverPhoto.getPath());
                                localPhoto.setServerUrl(serverPhoto.getUrl());
                                Log.d(TAG, "Photo updated: Local " + localFileName + " now has Server ID " + serverPhoto.getId());
                                break;
                            }
                        }
                    }
                }

                // Part 3: Update activity logs from server response
                List<FieldObservationDataActivity> activityItems = responseData.getActivity();
                if (activityItems != null && !activityItems.isEmpty()) {

                    App.get().getBoxStore().runInTx(() -> {
                        // Clear existing activity from ObjectBox
                        entry.observationActivity.clear();

                        for (FieldObservationDataActivity activity : activityItems) {
                            ObservationActivityDb activityLog = FieldObservationDataActivity
                                    .getObservationActivityDb(activity);

                            activityLog.entry.setTarget(entry);
                            entry.observationActivity.add(activityLog);
                        }

                        App.get().getBoxStore().boxFor(EntryDb.class).put(entry);
                    });
                }

                ObjectBoxHelper.setObservation(entry);

                Log.d(TAG, "Entry " + entryId + " successfully synced with server ID: " + serverId);
                Data output = new Data.Builder()
                        .putLong("uploadedObservationId", entryId)
                        .build();
                return Result.success(output);
            } else {
                String errorBody = !response.message().isEmpty()
                        ? response.message()
                        : "Unknown error!";
                Log.e(TAG, "Error: " + errorBody);
                Data errorData = new Data.Builder()
                        .putInt("error_code", code)
                        .putString("error_message", errorBody)
                        .build();
                return Result.failure(errorData);
            }
        } catch (IOException e) {
            // Connection lost (Retry), consistent with TimeCountsUploadWorker:
            // retry with exponential backoff instead of giving up after a few
            // attempts, so records are not lost while the device is offline.
            Log.e(TAG, "Network connection lost during observation upload", e);
            return Result.retry();
        } catch (Exception e) {
            // Handle 429 error for photo upload and reschedule the upload worker
            if (e.getMessage() != null && e.getMessage().equals("429")) {
                return Result.retry();
            }
            // Handle missing photo
            if (e.getMessage() != null && e.getMessage().contains("Photo file missing")) {
                Data errorData = new Data.Builder()
                        .putInt("error_code", 404) // Use 404 for missing file
                        .putString("error_message", e.getMessage())
                        .build();
                return Result.failure(errorData); // This stops the chain and shows the Toast
            }
            // Other error
            Log.e(TAG, "Upload failed for entry " + entryId, e);
            Data errorData = new Data.Builder()
                    .putInt("error_code", 0)
                    .putString("error_message", e.getMessage())
                    .build();
            return Result.failure(errorData);
        }
    }

    private static final long REUSED_UPLOAD_WINDOW_MS = 24 * 60 * 60 * 1000L;

    /**
     * True when the photo file was already uploaded to the server (uploads/photos)
     * recently enough that the server still holds it (the server's uploads:clean
     * job removes uploaded files older than ~1 day). Such photos are sent by path
     * instead of being uploaded again.
     */
    private boolean isRecentlyUploaded(PhotoDb photoDb) {
        return photoDb.getServerId() == 0
                && photoDb.getServerPath() != null
                && !photoDb.getServerPath().isEmpty()
                && photoDb.getServerUploadedAt() > 0
                && (System.currentTimeMillis() - photoDb.getServerUploadedAt()) < REUSED_UPLOAD_WINDOW_MS;
    }

    private APIEntryPhotos uploadPhotoSync(PhotoDb photo) throws Exception {
        File file = new File(getApplicationContext().getFilesDir(), new File(photo.getLocalPath()).getName());
        if (!file.exists()) {
            Log.e(TAG, "There is no file at the path: " + file.getAbsolutePath());
            throw new Exception("Photo file missing: " + file.getName());
        }

        RequestBody reqFile = RequestBody.create(file, MediaType.parse("image/*"));
        MultipartBody.Part body = MultipartBody.Part.createFormData("file", file.getName(), reqFile);
        Response<UploadFileResponse> response = RetrofitClient
                .getService(SettingsManager.getDatabaseName())
                .uploadFile(body)
                .execute();

        if (response.code() == 429) {
            throw new Exception("429");
        }

        if (response.isSuccessful() && response.body() != null) {
            int license = (photo.getLicenseId() == null || photo.getLicenseId() == 0)
                    ? ObjectBoxHelper.getImageLicense()
                    : photo.getLicenseId();

            // Persist the server-side path immediately. If the observation upload
            // below fails, the next attempt can reuse this path instead of
            // uploading the file again (see isRecentlyUploaded), which avoids
            // orphan files piling up on the server.
            photo.setServerPath(response.body().getFile());
            photo.setServerUploadedAt(System.currentTimeMillis());
            App.get().getBoxStore().boxFor(PhotoDb.class).put(photo);

            APIEntryPhotos uploadedPhoto = new APIEntryPhotos();
            uploadedPhoto.setPath(response.body().getFile());
            uploadedPhoto.setLicense(license);
            return uploadedPhoto;
        } else {
            throw new Exception("Error uploading photo: " + response.code());
        }
    }
}
