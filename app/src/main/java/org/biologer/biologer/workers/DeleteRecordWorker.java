package org.biologer.biologer.workers;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.BackoffPolicy;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.biologer.biologer.App;
import org.biologer.biologer.SettingsManager;
import org.biologer.biologer.helpers.ObjectBoxHelper;
import org.biologer.biologer.network.RetrofitClient;
import org.biologer.biologer.sql.EntryDb;
import org.biologer.biologer.sql.EntryDb_;
import org.biologer.biologer.sql.TimedCountDb;
import org.biologer.biologer.sql.TimedCountDb_;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import io.objectbox.query.Query;
import retrofit2.Response;

/**
 * Deletes a single observation or timed count (and its local copy) on the server,
 * with persistence and retries. Replaces the old fire-and-forget Retrofit call in
 * the UI: the record is marked pendingDelete before this worker is enqueued, so
 * the deletion survives app restarts and network failures, and upload workers skip
 * pendingDelete records (no upload/delete race for the same record).
 */
public class DeleteRecordWorker extends Worker {
    private static final String TAG = "Biologer.DeleteRecord";

    public static final String KEY_RECORD_TYPE = "record_type";
    public static final String KEY_RECORD_ID = "record_id";
    public static final String TYPE_ENTRY = "entry";
    public static final String TYPE_TIMED_COUNT = "timed_count";

    public DeleteRecordWorker(
            @NonNull Context context,
            @NonNull WorkerParameters params
    ) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        String recordType = getInputData().getString(KEY_RECORD_TYPE);
        long recordId = getInputData().getLong(KEY_RECORD_ID, -1);

        if (recordType == null || recordId == -1) {
            Log.e(TAG, "Invalid input data for delete worker.");
            return Result.success();
        }

        try {
            if (TYPE_TIMED_COUNT.equals(recordType)) {
                TimedCountDb timedCount = ObjectBoxHelper.getTimeCountById(recordId);
                if (timedCount == null) {
                    // Already removed locally.
                    return Result.success();
                }
                if (timedCount.getServerId() == null) {
                    // Never reached the server, remove locally only.
                    ObjectBoxHelper.removeObservationsForTimedCountId(recordId);
                    ObjectBoxHelper.removeTimedCountById(recordId);
                    return Result.success();
                }
                Response<Void> response = RetrofitClient
                        .getService(SettingsManager.getDatabaseName())
                        .deleteTimedCountObservation(timedCount.getServerId())
                        .execute();
                return handleDeleteResponse(response, () -> {
                    ObjectBoxHelper.removeObservationsForTimedCountId(recordId);
                    ObjectBoxHelper.removeTimedCountById(recordId);
                });
            } else if (TYPE_ENTRY.equals(recordType)) {
                EntryDb entry = ObjectBoxHelper.getObservationById(recordId);
                if (entry == null) {
                    // Already removed locally.
                    return Result.success();
                }
                if (entry.getServerId() == null) {
                    // Never reached the server, remove locally only.
                    ObjectBoxHelper.removeObservationById(recordId);
                    return Result.success();
                }
                Response<Void> response = RetrofitClient
                        .getService(SettingsManager.getDatabaseName())
                        .deleteFieldObservation(entry.getServerId())
                        .execute();
                return handleDeleteResponse(response, () ->
                        ObjectBoxHelper.removeObservationById(recordId));
            } else {
                Log.e(TAG, "Unknown record type: " + recordType);
                return Result.failure();
            }
        } catch (IOException e) {
            // Connection lost — retry with backoff.
            Log.e(TAG, "Network connection lost during delete of " + recordType + " " + recordId, e);
            return Result.retry();
        } catch (Exception e) {
            Log.e(TAG, "Delete failed for " + recordType + " " + recordId, e);
            return Result.failure(new Data.Builder()
                    .putInt("error_code", 0)
                    .putString("error_message", e.toString())
                    .build());
        }
    }

    /**
     * A delete is considered final when the server confirms it (2xx) or when the
     * record is not there / not ours anymore (403/404) — in all those cases the
     * local copy is removed. Transient failures (429, 5xx, network) are retried.
     */
    private Result handleDeleteResponse(Response<Void> response, Runnable deleteLocally) {
        int code = response.code();

        if (response.isSuccessful() || code == 403 || code == 404) {
            deleteLocally.run();
            Log.d(TAG, "Record deleted locally after server response " + code + ".");
            return Result.success();
        }

        if (code == 429 || (code >= 500 && code <= 599)) {
            return Result.retry();
        }

        Log.e(TAG, "Server rejected the delete with code " + code + ".");
        return Result.failure(new Data.Builder()
                .putInt("error_code", code)
                .putString("error_message", !response.message().isEmpty()
                        ? response.message()
                        : "Delete rejected by server!")
                .build());
    }

    /**
     * Enqueues a deletion for a single record. The unique work name makes this
     * idempotent: enqueueing the same record twice while a delete is queued or
     * running is a no-op.
     */
    public static void enqueue(Context context, String recordType, long recordId) {
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(DeleteRecordWorker.class)
                .setInputData(new Data.Builder()
                        .putString(KEY_RECORD_TYPE, recordType)
                        .putLong(KEY_RECORD_ID, recordId)
                        .build())
                .addTag("DELETE_WORK")
                .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL,
                        60,
                        TimeUnit.SECONDS)
                .build();

        WorkManager.getInstance(context)
                .enqueueUniqueWork(
                        "delete_" + recordType + "_" + recordId,
                        ExistingWorkPolicy.KEEP,
                        request);
    }

    /**
     * Re-enqueues deletions for all records marked pendingDelete whose delete
     * worker is not queued anymore (e.g. after the app was killed, or after a
     * worker failed permanently). Safe to call repeatedly.
     */
    public static void enqueueForPendingDeletes(Context context) {
        try (Query<EntryDb> query = App.get().getBoxStore().boxFor(EntryDb.class)
                .query(EntryDb_.pendingDelete.equal(true))
                .build()) {
            for (EntryDb entry : query.find()) {
                enqueue(context, TYPE_ENTRY, entry.getId());
            }
        } catch (Exception e) {
            Log.e(TAG, "Error re-enqueuing pending observation deletes.", e);
        }

        try (Query<TimedCountDb> query = App.get().getBoxStore().boxFor(TimedCountDb.class)
                .query(TimedCountDb_.pendingDelete.equal(true))
                .build()) {
            for (TimedCountDb timedCount : query.find()) {
                enqueue(context, TYPE_TIMED_COUNT, timedCount.getId());
            }
        } catch (Exception e) {
            Log.e(TAG, "Error re-enqueuing pending timed count deletes.", e);
        }
    }
}