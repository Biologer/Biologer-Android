package org.biologer.biologer.workers;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.biologer.biologer.App;
import org.biologer.biologer.SettingsManager;
import org.biologer.biologer.network.RetrofitClient;
import org.biologer.biologer.network.json.UnreadNotification;
import org.biologer.biologer.network.json.UnreadNotificationMeta;
import org.biologer.biologer.network.json.UnreadNotificationsResponse;
import org.biologer.biologer.sql.UnreadNotificationsDb;
import org.biologer.biologer.sql.UnreadNotificationsDb_;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import io.objectbox.Box;
import io.objectbox.query.Query;
import retrofit2.Response;

public class NotificationSyncWorker extends Worker {
    public static final String KEY_UPDATED_AFTER = "updated_after";
    public static final String SYNC_TAG = "notification_sync_tag";
    public static final String PERIODIC_SYNC_NAME = "notification_sync_periodic";
    public static final String ACTION_NOTIFICATIONS_UPDATED = "org.biologer.biologer.NOTIFICATIONS_UPDATED";
    private static final String TAG = "Biologer.NotyUpdate";
    private static final int DEFAULT_PER_PAGE = 100;
    private static final long PAGE_DELAY_MS = 200L;
    private static final long DEFAULT_RETRY_AFTER_MS = 60_000L;
    private static final long MIN_RETRY_AFTER_MS = 5_000L;
    private static final long MAX_RETRY_AFTER_MS = 120_000L;
    private static final long SERVER_LOOP_DELAY_MS = 5_000L;
    private static final int MAX_IN_WORKER_RETRIES = 3;
    private static final long RETRY_BACKOFF_SECONDS = 60L;

    private int page = 1;

    /**
     * Get the timestamp of last notification from the server response field
     * "max_updated_at". Persisted only when the sync completes.
     */
    private Long serverMaxUpdatedAt;

    public NotificationSyncWorker(@NonNull Context context, @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
    }

    /**
     * Runs on WorkManager's background executor, so blocking network calls are fine
     * here. Pagination is an explicit loop with persisted resume state: if the
     * server rate-limits (HTTP 429) or the worker is retried/stopped mid-sync, the
     * next attempt resumes at the last unfinished page instead of restarting from
     * page 1.
     */
    @NonNull
    @Override
    public Result doWork() {
        long storedTimestamp = Long.parseLong(SettingsManager.getNotificationsUpdatedAt());
        long triggerTimestamp = getInputData().getLong(KEY_UPDATED_AFTER, 0L);
        // A trigger of 0 means "reconcile" (app start, periodic sync, opening the
        // notifications screen) and must never be skipped. Otherwise skip only stale
        // triggers.
        if (triggerTimestamp > 0 && storedTimestamp >= triggerTimestamp) {
            Log.i(TAG, "Worker skipped — trigger timestamp " + triggerTimestamp
                    + " is not newer than already synced timestamp " + storedTimestamp + ".");
            return Result.success();
        }

        String databaseName = SettingsManager.getDatabaseName();
        if (databaseName == null) {
            Log.e(TAG, "The database URL is empty! The notifications will not be updated.");
            return Result.failure();
        }

        // Restore resume state only if it belongs to the same watermark window.
        long resumeBaseTimestamp = SettingsManager.getNotificationSyncBaseTimestamp();
        int resumePage = SettingsManager.getNotificationSyncResumePage();
        if (resumeBaseTimestamp == storedTimestamp && resumePage > 1) {
            page = resumePage;
            serverMaxUpdatedAt = SettingsManager.getNotificationSyncPendingMaxUpdatedAt();
            Log.i(TAG, "Resuming notification sync from page " + page
                    + " for watermark " + storedTimestamp + ".");
        } else {
            page = 1;
            serverMaxUpdatedAt = null;
            SettingsManager.clearNotificationSyncResumeState();
        }

        int consecutiveTransientRetries = 0;
        while (true) {
            if (isStopped()) {
                Log.w(TAG, "Worker stopped while downloading page " + page + ". Preserving resume state.");
                SettingsManager.setNotificationSyncResumeState(storedTimestamp, page, serverMaxUpdatedAt);
                return Result.retry();
            }

            try {
                Response<UnreadNotificationsResponse> response = RetrofitClient
                        .getService(databaseName)
                        .getUnreadNotifications(page, DEFAULT_PER_PAGE, storedTimestamp)
                        .execute();

                if (response.isSuccessful() && response.body() != null) {
                    consecutiveTransientRetries = 0;
                    if (saveNotificationsAndGetNext(response.body())) {
                        // Last page reached — the sync is complete
                        Log.i(TAG, "All notifications successfully updated from server.");
                        persistServerWatermark();
                        SettingsManager.clearNotificationSyncResumeState();
                        sendUpdateBroadcast();
                        return Result.success();
                    }
                    page++;
                    SettingsManager.setNotificationSyncResumeState(storedTimestamp, page, serverMaxUpdatedAt);
                    Log.d(TAG, "Downloading notifications from page " + page);
                    if (interruptedWhileSleeping(PAGE_DELAY_MS)) {
                        Log.w(TAG, "Worker stopped while pacing before page " + page + ". Preserving resume state.");
                        return Result.retry();
                    }
                } else if (response.code() == 429 || response.code() == 508) {
                    SettingsManager.setNotificationSyncResumeState(storedTimestamp, page, serverMaxUpdatedAt);
                    long delayMs = response.code() == 429
                            ? parseRetryAfterMs(response)
                            : SERVER_LOOP_DELAY_MS;
                    String reason = response.code() == 429
                            ? "Rate limit hit (HTTP 429)"
                            : "Server detected a loop (HTTP 508)";

                    if (consecutiveTransientRetries < MAX_IN_WORKER_RETRIES) {
                        consecutiveTransientRetries++;
                        Log.w(TAG, reason + " on page " + page + ", waiting " + (delayMs / 1000)
                                + "s before in-worker retry " + consecutiveTransientRetries
                                + "/" + MAX_IN_WORKER_RETRIES + ".");
                        if (interruptedWhileSleeping(delayMs)) {
                            Log.w(TAG, "Worker stopped while waiting to retry page " + page + ".");
                            return Result.retry();
                        }
                    } else {
                        Log.w(TAG, reason + " on page " + page
                                + ", triggering WorkManager retry to resume from this page.");
                        return Result.retry();
                    }
                } else {
                    Log.e(TAG, "Unexpected response code: " + response.code());
                    return Result.failure();
                }
            } catch (IOException e) {
                // Transient network failure (timeout, dropped connection) - retry
                Log.e(TAG, "Application could not get data from a server: " + e.getLocalizedMessage()
                        + ". Scheduling a retry from page " + page + ".");
                SettingsManager.setNotificationSyncResumeState(storedTimestamp, page, serverMaxUpdatedAt);
                return Result.retry();
            }
        }
    }

    public static void enqueueNow(Context context, long updatedAfter) {

        Data inputData = new Data.Builder()
                .putLong(KEY_UPDATED_AFTER, updatedAfter)
                .build();

        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        OneTimeWorkRequest syncRequest = new OneTimeWorkRequest.Builder(NotificationSyncWorker.class)
                .setInputData(inputData)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_BACKOFF_SECONDS, TimeUnit.SECONDS)
                .addTag(SYNC_TAG)
                .build();

        WorkManager.getInstance(context).enqueueUniqueWork(
                SYNC_TAG,
                ExistingWorkPolicy.REPLACE,
                syncRequest
        );
    }

    /**
     * Registers a periodic reconciliation sync so that a lost, delayed or blocked
     * FCM message can never permanently stall notification delivery. The periodic
     * request carries no trigger timestamp (0 = reconcile), so it is never skipped
     * by the staleness check in doWork().
     * Safe to call repeatedly (e.g. on every app start): the KEEP policy makes the
     * registration idempotent — an already scheduled periodic sync is left untouched.
     */
    public static void enqueuePeriodic(Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest periodicRequest = new PeriodicWorkRequest.Builder(
                NotificationSyncWorker.class,
                12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_BACKOFF_SECONDS, TimeUnit.SECONDS)
                .addTag(SYNC_TAG)
                .build();

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_SYNC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                periodicRequest
        );
        Log.d(TAG, "Periodic notification reconciliation sync registered (12h interval).");
    }

    /**
     * Saves one page of notifications into ObjectBox and determines whether the
     * sync is complete.
     *
     * @return true if this was the last page (or there is no more data),
     *         false if the caller should download the next page.
     */
    private boolean saveNotificationsAndGetNext(UnreadNotificationsResponse response) {
        // Capture the server-authoritative watermark (sent on the first page only)
        if (response.getMaxUpdatedAt() != null) {
            serverMaxUpdatedAt = response.getMaxUpdatedAt();
        }

        // Save if there is some data
        List<UnreadNotificationsDb> notifications = getUnreadNotificationsDbs(response);
        if (!notifications.isEmpty()) {
            App.get().getBoxStore().boxFor(UnreadNotificationsDb.class).put(notifications);
            Log.d(TAG, notifications.size() + " notifications should be saved; total "
                    + App.get().getBoxStore().boxFor(UnreadNotificationsDb.class).count() + " notifications.");
        }

        // Determine whether there are more pages to download using the server's
        // pagination metadata (it may clamp per_page below DEFAULT_PER_PAGE).
        UnreadNotificationMeta meta = response.getMeta();
        int lastPage = 0;
        if (meta != null) {
            if (meta.getLastPage() > 0) {
                lastPage = meta.getLastPage();
            } else {
                int effectivePerPage = meta.getPerPage() > 0 ? meta.getPerPage() : DEFAULT_PER_PAGE;
                lastPage = (int) Math.ceil((double) meta.getTotal() / effectivePerPage);
            }
        }

        boolean noMoreData = (response.getData() == null || response.getData().isEmpty());
        return noMoreData || (lastPage > 0 && page >= lastPage);
    }

    private long parseRetryAfterMs(Response<?> response) {
        String retryAfter = response.headers().get("retry-after");
        if (retryAfter != null) {
            try {
                long headerMs = Long.parseLong(retryAfter.trim()) * 1000L;
                return Math.max(MIN_RETRY_AFTER_MS, Math.min(headerMs, MAX_RETRY_AFTER_MS));
            } catch (NumberFormatException ignored) {
                // Fall back to default window below.
            }
        }
        return DEFAULT_RETRY_AFTER_MS;
    }

    /**
     * Sleeps for up to {@code durationMs}, waking periodically so WorkManager
     * cancellation stops the worker promptly.
     *
     * @return true if stopped or interrupted before the delay elapsed, false otherwise.
     */
    private boolean interruptedWhileSleeping(long durationMs) {
        long remainingMs = durationMs;
        while (remainingMs > 0) {
            if (isStopped()) {
                return true;
            }
            long chunkMs = Math.min(remainingMs, 1_000L);
            try {
                Thread.sleep(chunkMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return true;
            }
            remainingMs -= chunkMs;
        }
        return isStopped();
    }

    private void persistServerWatermark() {
        // The watermark is server-authoritative. Never fall back to the device
        // clock: a skewed clock could permanently stall incremental syncs.
        // If the server returned no watermark (no unread notifications), keep
        // the existing one so the next sync retries the same window cheaply.
        if (serverMaxUpdatedAt != null) {
            SettingsManager.setNotificationsUpdatedAt(String.valueOf(serverMaxUpdatedAt));
            Log.i(TAG, "Sync successful. Saved server watermark: " + serverMaxUpdatedAt);
        } else {
            Log.i(TAG, "Sync successful but server returned no watermark; keeping existing watermark "
                    + SettingsManager.getNotificationsUpdatedAt() + ".");
        }
    }

    private void sendUpdateBroadcast() {
        Intent intent = new Intent(ACTION_NOTIFICATIONS_UPDATED);
        LocalBroadcastManager.getInstance(getApplicationContext()).sendBroadcast(intent);
        Log.d(TAG, "Sent local broadcast: " + ACTION_NOTIFICATIONS_UPDATED);
    }

    @NonNull
    private static List<UnreadNotificationsDb> getUnreadNotificationsDbs(UnreadNotificationsResponse response) {
        List<UnreadNotificationsDb> notifications = new ArrayList<>();

        // Exit on empty response
        if (response.getData() == null || response.getData().isEmpty()) {
            Log.d(TAG, "Empty UnreadNotifications response from server.");
            return notifications;
        }

        // 1. Collect all server IDs from the current response batch
        List<String> currentNotificationsId = new ArrayList<>();
        for (UnreadNotification unreadNotification : response.getData()) {
            currentNotificationsId.add(unreadNotification.getId());
        }
        Box<UnreadNotificationsDb> box = App.get().getBoxStore().boxFor(UnreadNotificationsDb.class);
        Query<UnreadNotificationsDb> query = box.query(
                        UnreadNotificationsDb_.realId.oneOf(currentNotificationsId.toArray(new String[0])))
                .build();
        Set<String> existingIds = new HashSet<>(Arrays.asList(
                query.property(UnreadNotificationsDb_.realId).findStrings()
        ));
        query.close();

        // 2. Save only notifications that were not already in the ObjectBox
        for (UnreadNotification unreadNotification : response.getData()) {
            String serverId = unreadNotification.getId();

            if (!existingIds.contains(serverId)) {
                UnreadNotificationsDb notificationDb = new UnreadNotificationsDb(
                        0,
                        unreadNotification.getId(),
                        unreadNotification.getType(),
                        unreadNotification.getNotifiable_type(),
                        unreadNotification.getData().getField_observation_id(),
                        unreadNotification.getData().getCauser_name(),
                        unreadNotification.getData().getCurator_name(),
                        unreadNotification.getData().getTaxon_name(),
                        null,
                        unreadNotification.getUpdated_at(),
                        null, null, null, null,
                        null, null, null, 0);

                notifications.add(notificationDb);
                Log.d(TAG, "Saving notification with ID: " + serverId);
            } else {
                Log.d(TAG, "Skipping duplicate notification ID: " + serverId);
            }
        }

        return notifications;
    }

}
