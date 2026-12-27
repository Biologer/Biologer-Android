package org.biologer.biologer.workers;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.BackoffPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.biologer.biologer.helpers.ObjectBoxHelper;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Replenish check for the upload pipeline. It is enqueued as a unique work by
 * {@link UploadWorker} and polls (retrying every 30 seconds, via its backoff
 * criteria) until every upload chain has reached a terminal state — including
 * failures. Once all chains are done, it checks whether any records are still
 * unsynced — e.g. records that were added or edited while the chains were
 * running, which the original trigger missed — and if so re-enqueues the master
 * upload.
 * <p>
 * The number of replenish rounds is capped ({@link #MAX_REPLENISH_ATTEMPTS}) so
 * permanently failing records (e.g. validation errors) cannot cause an endless
 * upload loop, and the polling itself is capped ({@link #MAX_POLL_ATTEMPTS}).
 * The user can always trigger an upload manually.
 */
public class UploadSyncCheckWorker extends Worker {
    private static final String TAG = "Biologer.UploadCheck";
    private static final int MAX_REPLENISH_ATTEMPTS = 2;
    private static final int MAX_POLL_ATTEMPTS = 60;

    public UploadSyncCheckWorker(
            @NonNull Context context,
            @NonNull WorkerParameters params
    ) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        int replenishAttempt = getInputData().getInt("replenish_attempt", 0);

        // Wait until no other upload chain is running (or backing off). The last
        // poll to see everything finished performs the replenish check.
        try {
            List<WorkInfo> workInfos = WorkManager.getInstance(getApplicationContext())
                    .getWorkInfosByTag("UPLOAD_WORK")
                    .get();
            for (WorkInfo workInfo : workInfos) {
                if (!workInfo.getState().isFinished()) {
                    if (getRunAttemptCount() < MAX_POLL_ATTEMPTS) {
                        // Retry after the backoff delay and poll again.
                        return Result.retry();
                    }
                    Log.w(TAG, "Upload workers still running after " + getRunAttemptCount()
                            + " poll attempts, giving up the replenish check.");
                    return Result.success();
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Could not inspect upload workers, skipping replenish check.", e);
            return Result.success();
        }

        // Use the upload-only count, while records pending deletion will be handled by
        // DeleteRecordWorker
        long unsyncedCount = ObjectBoxHelper.getUnsyncedUploadCount();
        if (unsyncedCount > 0 && replenishAttempt < MAX_REPLENISH_ATTEMPTS) {
            Log.d(TAG, unsyncedCount + " records still unsynced. Re-enqueuing upload (replenish attempt "
                    + (replenishAttempt + 1) + ").");

            OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(UploadWorker.class)
                    .addTag("MASTER_UPLOAD_WORK")
                    .setInputData(new androidx.work.Data.Builder()
                            .putInt("replenish_attempt", replenishAttempt + 1)
                            .build())
                    .setConstraints(new androidx.work.Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build())
                    .setBackoffCriteria(
                            BackoffPolicy.EXPONENTIAL,
                            60,
                            TimeUnit.SECONDS)
                    .build();

            WorkManager.getInstance(getApplicationContext())
                    .enqueueUniqueWork("MASTER_UPLOAD", ExistingWorkPolicy.REPLACE, request);
        } else if (unsyncedCount > 0) {
            Log.w(TAG, unsyncedCount + " records still unsynced, but the replenish attempts are exhausted. "
                    + "Trigger a manual upload to retry them.");
        }

        return Result.success();
    }
}