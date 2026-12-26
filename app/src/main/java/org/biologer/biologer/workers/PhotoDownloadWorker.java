package org.biologer.biologer.workers;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Data;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.biologer.biologer.App;
import org.biologer.biologer.helpers.PhotoUtils;
import org.biologer.biologer.sql.EntryDb;
import org.biologer.biologer.sql.PhotoDb;
import org.biologer.biologer.sql.PhotoDb_;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.objectbox.Box;
import io.objectbox.query.Query;

public class PhotoDownloadWorker extends Worker {

    private static final String TAG = "Biologer.PhotoDownloadWorker";
    Set<Long> updatedEntryIds = new HashSet<>();

    public PhotoDownloadWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Box<PhotoDb> photoBox = App.get().getBoxStore().boxFor(PhotoDb.class);
        Log.d(TAG, "Worker started. Total photos in DB: " + photoBox.count());

        // Find all photos that have a server URL but no local path
        List<PhotoDb> pendingPhotos;
        try (Query<PhotoDb> query = photoBox.query()
                .isNull(PhotoDb_.localPath)
                .notNull(PhotoDb_.serverUrl)
                .build()) {
            pendingPhotos = query.find();
        } catch (Exception e) {
            Log.e(TAG, "Error retrieving photos from database!", e);
            return Result.failure();
        }

        Log.d(TAG, "There are " + pendingPhotos.size() + " photos for download.");

        // Tracks transient download failures (network blips, 429, server 5xx).
        // If any occur we retry the whole batch instead of reporting success,
        // so photos are not silently left without a local file. Photos whose
        // download failed permanently (401/403/404) are skipped: retrying them
        // is pointless, and once the issue is resolved (e.g. a fresh token)
        // they still have no localPath and will be picked up by a later run.
        boolean downloadFailure = false;
        int permanentFailures = 0;

        for (PhotoDb photo : pendingPhotos) {

            if (isStopped()) {
                Log.d(TAG, "Worker stopped by WorkManager. Remaining photos: " + (pendingPhotos.size() - pendingPhotos.indexOf(photo)));
                return Result.retry();
            }

            try {
                String savedPath = PhotoUtils.downloadPhotoFile(getApplicationContext(), photo.getServerUrl());

                if (savedPath != null) {
                    long photoId = photo.id;
                    App.get().getBoxStore().runInTx(() -> {
                        // 1. Fetch a FRESH instance directly from the Box by ID
                        PhotoDb photoDb = photoBox.get(photoId);

                        if (photoDb != null) {
                            // 2. Apply the path to the FRESH object
                            photoDb.setLocalPath(savedPath);

                            // 3. Re-establish the relation to be safe
                            long observationId = photoDb.entry.getTargetId();
                            if (observationId != 0) {
                                EntryDb entry = App.get().getBoxStore().boxFor(EntryDb.class).get(observationId);
                                if (entry != null) {
                                    photoDb.entry.setTarget(entry);
                                    Log.d(TAG, "Photo " + photoId + " linked to entryId: " + photoDb.entry.getTargetId());
                                    updatedEntryIds.add(observationId);
                                }
                            }

                            // 4. Put the FRESH object back
                            photoBox.put(photoDb);

                            // 5. Verify IMMEDIATELY while still in the transaction
                            Log.d(TAG, "VERIFICATION (Inside TX): Photo " + photoId + " path is: " + photoDb.getLocalPath());
                        }
                    });
                }
            } catch (PhotoUtils.PhotoDownloadException e) {
                // Fine-grained handling: code 0 (network/IO error), 429 (rate
                // limited) and 5xx (server errors) are transient — retry the
                // batch. Other codes (401/403/404 and other 4xx) are permanent
                // — skip the photo and report at the end.
                if (e.code == 0 || e.code == 429 || (e.code >= 500 && e.code <= 599)) {
                    Log.w(TAG, "Transient photo download failure (code " + e.code
                            + "), will retry: " + photo.getServerUrl());
                    downloadFailure = true;
                } else {
                    Log.e(TAG, "Permanent photo download failure (code " + e.code
                            + "), skipping: " + photo.getServerUrl());
                    permanentFailures++;
                }
            } catch (Exception e) {
                // Unexpected error (e.g. DB transaction failure) — treat as
                // transient so the batch is retried rather than lost.
                Log.e(TAG, "Failed to download " + photo.getServerUrl(), e);
                downloadFailure = true;
            }
        }

        if (downloadFailure) {
            Log.w(TAG, "One or more photos failed transiently. Retrying the batch.");
            return Result.retry();
        }

        if (permanentFailures > 0) {
            Log.e(TAG, permanentFailures + " photos failed permanently (auth or missing on server).");
            return Result.failure(new Data.Builder()
                    .putInt("error_code", 403)
                    .putString("error_message",
                            permanentFailures + " photo(s) could not be downloaded (auth or missing on server).")
                    .build());
        }

        // Prepare data to return
        long[] idsArray = new long[updatedEntryIds.size()];
        int i = 0;
        for (Long id : updatedEntryIds) {
            idsArray[i++] = id;
        }

        Data output = new Data.Builder()
                .putLongArray("updatedPhotoForObservationIds", idsArray)
                .build();

        return Result.success(output);
    }
}
