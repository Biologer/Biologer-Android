package org.biologer.biologer.helpers;

import android.content.Context;
import android.util.Log;

import androidx.preference.PreferenceManager;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

import org.biologer.biologer.network.InternetConnection;
import org.biologer.biologer.workers.UploadWorker;

public class NetworkServicesHelper {

    private static final String TAG = "Biologer.NetHelper";

    // Policy values stored under the "auto_download" preference key:
    //   "wifi" - sync automatically, but only on Wi-Fi networks,
    //   "all"  - sync automatically on any network,
    //   "ask"  - ask the user before each automatic sync,
    //   "none" - manual only; never sync without an explicit user action.
    public static String getNetworkPolicy(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getString("auto_download", "wifi");
    }

    public static boolean shouldDownload(Context context) {

        String how_to_use_network = getNetworkPolicy(context);

        // Manual only: never download or upload without an explicit user action.
        if ("none".equals(how_to_use_network)) {
            Log.d(TAG, "Network policy is manual only. Transfers happen only on user request.");
            return false;
        }

        String network_type = InternetConnection.networkType(context);

        if (network_type == null) {
            return true;
        }

        if ("all".equals(how_to_use_network) || ("wifi".equals(how_to_use_network) && "wifi".equals(network_type))) {
            return true;
        } else {
            Log.d(TAG, "Should ask user whether to download new taxonomic database (if there is one).");
            return false;
        }
    }

    /**
     * Enqueues the master upload worker as unique pending work. If there is
     * nothing to upload, nothing is enqueued. The network constraint is
     * declarative: when it is not satisfied (e.g. Wi-Fi-only policy while the
     * device is on mobile data), WorkManager defers the request until the
     * network becomes available, even across app restarts.
     *
     * @param context         any application context
     * @param requiredNetwork network constraint for the upload
     */
    public static void enqueueMasterUpload(Context context, NetworkType requiredNetwork) {
        if (ObjectBoxHelper.getUnsyncedUploadCount() <= 0) {
            Log.d(TAG, "No entries to upload to the online database.");
            return;
        }
        Log.d(TAG, "Enqueuing master upload with network constraint: " + requiredNetwork);
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(UploadWorker.class)
                .addTag("MASTER_UPLOAD_WORK")
                .setConstraints(
                        new Constraints.Builder()
                                .setRequiredNetworkType(requiredNetwork)
                                .build()
                )
                .build();
        WorkManager.getInstance(context).enqueueUniqueWork(
                "MASTER_UPLOAD",
                ExistingWorkPolicy.KEEP,
                request
        );
    }
}
