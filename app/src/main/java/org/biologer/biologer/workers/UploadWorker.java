package org.biologer.biologer.workers;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.BackoffPolicy;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkContinuation;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.biologer.biologer.App;
import org.biologer.biologer.sql.EntryDb;
import org.biologer.biologer.sql.EntryDb_;
import org.biologer.biologer.sql.TimedCountDb;
import org.biologer.biologer.sql.TimedCountDb_;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import io.objectbox.query.Query;

/**
 * Master upload worker. It enqueues per-record upload chains instead of one big
 * chain, so that:
 * <ul>
 *     <li>a timed count and its species observations are uploaded in order
 *     (the observations can only be sent after the timed count received its
 *     server ID from the server),</li>
 *     <li>a failing timed count no longer cancels the upload of observations
 *     belonging to other timed counts or standalone observations,</li>
 *     <li>records added or modified while a chain is running are picked up by a
 *     replenish check ({@link UploadSyncCheckWorker}) once all chains finished.</li>
 * </ul>
 */
public class UploadWorker extends Worker {
    private static final String TAG = "Biologer.MasterUpload";
    private static final long STAGGER_DELAY_MS = 800L;
    private static final int CHECK_POLL_INTERVAL_SECONDS = 30;

    public UploadWorker(
            @NonNull Context context,
            @NonNull WorkerParameters params
    ) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        WorkManager workManager = WorkManager.getInstance(getApplicationContext());
        int replenishAttempt = getInputData().getInt("replenish_attempt", 0);

        // Re-enqueue deletions that are still pending (e.g. the app was killed
        // while a delete worker was retrying). Unique work names make this safe
        // to call repeatedly.
        DeleteRecordWorker.enqueueForPendingDeletes(getApplicationContext());

        // 1. Get the timed counts pending sync (excluding records marked for deletion)
        List<TimedCountDb> pendingTimedCounts = new ArrayList<>();
        try (Query<TimedCountDb> queryTimedCounts = App.get().getBoxStore().boxFor(TimedCountDb.class)
                .query()
                .equal(TimedCountDb_.uploaded, false)
                .or()
                .equal(TimedCountDb_.modified, true)
                .build()) {
            for (TimedCountDb timedCount : queryTimedCounts.find()) {
                if (!timedCount.isPendingDelete()) {
                    pendingTimedCounts.add(timedCount);
                }
            }
        }

        // 2. Get the species observations pending sync (excluding records marked for deletion)
        List<EntryDb> pendingEntries = new ArrayList<>();
        try (Query<EntryDb> queryEntries = App.get().getBoxStore().boxFor(EntryDb.class)
                .query()
                .equal(EntryDb_.uploaded, false)
                .or()
                .equal(EntryDb_.modified, true)
                .build()) {
            for (EntryDb entry : queryEntries.find()) {
                if (!entry.isPendingDelete()) {
                    pendingEntries.add(entry);
                }
            }
        }

        if (pendingTimedCounts.isEmpty() && pendingEntries.isEmpty()) {
            return Result.success();
        }

        // 3. Group observations by their (local) timed count ID, so each timed
        // count's observations can be chained right after the timed count itself.
        Set<Long> pendingTimedCountIds = new HashSet<>();
        for (TimedCountDb timedCount : pendingTimedCounts) {
            pendingTimedCountIds.add(timedCount.getId());
        }

        Map<Long, List<OneTimeWorkRequest>> observationRequestsByTimedCount = new HashMap<>();
        List<OneTimeWorkRequest> standaloneRequests = new ArrayList<>();
        int standaloneIndex = 0;
        for (EntryDb entry : pendingEntries) {
            Long timedCountId = entry.getTimeCountId();
            if (timedCountId != null && pendingTimedCountIds.contains(timedCountId)) {
                // No stagger needed: these run only after the timed count upload finished.
                observationRequestsByTimedCount
                        .computeIfAbsent(timedCountId, key -> new ArrayList<>())
                        .add(buildEntryRequest(entry, 0L));
            } else {
                // Timed count already uploaded, not pending in this run, or missing.
                // Upload independently; ObservationUploadWorker resolves the timed
                // count server ID (or fails/retries with a clear error if needed).
                standaloneRequests.add(buildEntryRequest(entry, standaloneIndex * STAGGER_DELAY_MS));
                standaloneIndex++;
            }
        }

        // 4. One chain per timed count: upload the timed count first, then its
        // observations. A failing timed count only cancels its own children —
        // other chains keep running.
        int timedCountIndex = 0;
        for (TimedCountDb timedCount : pendingTimedCounts) {
            List<OneTimeWorkRequest> children = observationRequestsByTimedCount.remove(timedCount.getId());

            OneTimeWorkRequest timedCountRequest = new OneTimeWorkRequest.Builder(TimeCountsUploadWorker.class)
                    .setInputData(new Data.Builder()
                            .putLong("timed_count_id", timedCount.getId())
                            .build())
                    .addTag("UPLOAD_WORK")
                    .setInitialDelay(timedCountIndex * STAGGER_DELAY_MS, TimeUnit.MILLISECONDS)
                    .setBackoffCriteria(
                            BackoffPolicy.EXPONENTIAL,
                            60,
                            TimeUnit.SECONDS)
                    .build();
            timedCountIndex++;

            WorkContinuation continuation = workManager.beginUniqueWork(
                    "tc_upload_chain_" + timedCount.getId(),
                    ExistingWorkPolicy.KEEP,
                    timedCountRequest
            );

            if (children != null && !children.isEmpty()) {
                // then(): observations are uploaded only if the timed count upload
                // succeeded, which guarantees the server ID is available for them.
                continuation = continuation.then(children);
            }

            continuation.enqueue();
        }

        // 5. Standalone observations upload independently of the timed counts.
        if (!standaloneRequests.isEmpty()) {
            workManager.beginUniqueWork(
                            "entry_upload_chain_standalone",
                            ExistingWorkPolicy.KEEP,
                            standaloneRequests)
                    .enqueue();
        }

        // 6. Schedule the replenish check. It polls until every upload chain has
        // reached a terminal state (including failures) and then re-enqueues the
        // master upload if any records are still unsynced (e.g. records that were
        // added or edited while the chains were running).
        workManager.enqueueUniqueWork(
                "UPLOAD_SYNC_CHECK",
                ExistingWorkPolicy.REPLACE,
                buildReplenishCheckRequest(replenishAttempt));

        Log.d(TAG, "Enqueued " + pendingTimedCounts.size() + " timed count chains and "
                + standaloneRequests.size() + " standalone observations.");
        return Result.success();
    }

    private OneTimeWorkRequest buildEntryRequest(EntryDb entry, long initialDelayMs) {
        Data data = new Data.Builder()
                .putLong("observation_id", entry.getId())
                .build();
        return new OneTimeWorkRequest.Builder(ObservationUploadWorker.class)
                .setInputData(data)
                .addTag("UPLOAD_WORK")
                .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL,
                        60,
                        TimeUnit.SECONDS)
                .build();
    }

    private OneTimeWorkRequest buildReplenishCheckRequest(int replenishAttempt) {
        return new OneTimeWorkRequest.Builder(UploadSyncCheckWorker.class)
                .setInputData(new Data.Builder()
                        .putInt("replenish_attempt", replenishAttempt)
                        .build())
                .setBackoffCriteria(
                        BackoffPolicy.LINEAR,
                        CHECK_POLL_INTERVAL_SECONDS,
                        TimeUnit.SECONDS)
                .build();
    }
}