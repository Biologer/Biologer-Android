package org.biologer.biologer;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import org.biologer.biologer.helpers.SecureTokenStorage;

public class SettingsManager {

    private static volatile SharedPreferences sharedPreferences;

    public enum KEY {
        ACCESS_TOKEN, REFRESH_TOKEN, TOKEN_EXPIRE_TIMESTAMP, MAIL_CONFIRMED, ENTRY_OPEN, DATABASE_NAME,
        GOOGLE_MAP_TYPE, MAP_UTM_OVERLAY, MAP_KML_FILE,
        TAXA_LAST_PAGE_FETCHED, TAXA_UPDATED_AT, SKIP_TAXA_UPDATE_FOR_THIS_TIMESTAMP, LAST_INTERNET_CHECK,
        OBSERVATION_TYPES_UPDATED_AT, OBSERVATIONS_UPDATED_AT, TIME_COUNTS_UPDATED_AT,
        FIRST_RUN, PREVIOUS_LOCATION_LONG, PREVIOUS_LOCATION_LAT,
        DISPLAY_LOCATION_NAME_INFO, FCM_TOKEN, NOTIFICATION_UPDATED_AT,
        NOTIFICATION_SYNC_RESUME_PAGE, NOTIFICATION_SYNC_BASE_TIMESTAMP, NOTIFICATION_SYNC_PENDING_MAX_UPDATED_AT,
        SHOW_UPDATE_INFO_5_2
    }

    public static void init(Context context) {
        if (sharedPreferences == null && context != null) {
            sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        }
    }

    private static SharedPreferences getPrefs() {
        if (sharedPreferences == null) {
            synchronized (SettingsManager.class) {
                if (sharedPreferences == null) {
                    sharedPreferences = PreferenceManager.getDefaultSharedPreferences(App.get());
                }
            }
        }
        return sharedPreferences;
    }

    public static void deleteAccessToken() {
        getPrefs().edit().remove(KEY.ACCESS_TOKEN.toString()).apply();
    }

    public static void setAccessToken(String token) {
        SecureTokenStorage.putEncrypted(getPrefs(), KEY.ACCESS_TOKEN.toString(), token);
    }

    public static String getAccessToken() {
        return SecureTokenStorage.getDecrypted(getPrefs(), KEY.ACCESS_TOKEN.toString());
    }

    public static void setRefreshToken(String token) {
        SecureTokenStorage.putEncrypted(getPrefs(), KEY.REFRESH_TOKEN.toString(), token);
    }

    public static void setTokenExpire(String timestamp) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.TOKEN_EXPIRE_TIMESTAMP.toString(), timestamp);
        editor.apply();
    }

    public static String getTokenExpire() {
        return getPrefs().getString(KEY.TOKEN_EXPIRE_TIMESTAMP.toString(), null);
    }

    public static String getRefreshToken() {
        return SecureTokenStorage.getDecrypted(getPrefs(), KEY.REFRESH_TOKEN.toString());
    }

    public static boolean isMailConfirmed() {
        return getPrefs().getBoolean(KEY.MAIL_CONFIRMED.toString(), false);
    }

    public static void setMailConfirmed(boolean mailConfirmed) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putBoolean(KEY.MAIL_CONFIRMED.toString(), mailConfirmed);
        editor.apply();
    }

    public static boolean isEntryCreated() {
        return getPrefs().getBoolean(KEY.ENTRY_OPEN.toString(), false);
    }

    public static void setEntryCreated(boolean entryOpen) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putBoolean(KEY.ENTRY_OPEN.toString(), entryOpen);
        editor.apply();
    }

    public static void setDatabaseName(String databaseName) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(SettingsManager.KEY.DATABASE_NAME.toString(), databaseName);
        editor.apply();
    }

    public static String getDatabaseName() {
        return getPrefs().getString(KEY.DATABASE_NAME.toString(),null);
    }

    public static void setGoogleMapType(String google_map_type) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(SettingsManager.KEY.GOOGLE_MAP_TYPE.toString(), google_map_type);
        editor.apply();
    }

    public static String getGoogleMapType() {
        return getPrefs().getString(KEY.GOOGLE_MAP_TYPE.toString(),"NORMAL");
    }

    public static void setUtmShown(boolean showUtm) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putBoolean(KEY.MAP_UTM_OVERLAY.toString(), showUtm);
        editor.apply();
    }

    public static Boolean isUtmShown() {
        return getPrefs().getBoolean(KEY.MAP_UTM_OVERLAY.toString(), false);
    }

    public static void setKmlFile(String kmlFile) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.MAP_KML_FILE.toString(), kmlFile);
        editor.apply();
    }

    public static String getKmlFile() {
        return getPrefs().getString(KEY.MAP_KML_FILE.toString(),null);
    }

    public static void setTaxaUpdatedAt(String taxaUpdatedAt) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.TAXA_UPDATED_AT.toString(), taxaUpdatedAt);
        editor.apply();
    }

    public static String getTaxaUpdatedAt() {
        return getPrefs().getString(KEY.TAXA_UPDATED_AT.toString(),"0");
    }

    public static void setSkipTaxaDatabaseUpdate(String taxaDatabaseUpdate) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.SKIP_TAXA_UPDATE_FOR_THIS_TIMESTAMP.toString(), taxaDatabaseUpdate);
        editor.apply();
    }

    public static String getSkipTaxaDatabaseUpdate() {
        return getPrefs().getString(KEY.SKIP_TAXA_UPDATE_FOR_THIS_TIMESTAMP.toString(),"0");
    }

    public static void setNotificationsUpdatedAt(String notificationsUpdatedAt) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.NOTIFICATION_UPDATED_AT.toString(), notificationsUpdatedAt);
        editor.apply();
    }

    public static String getNotificationsUpdatedAt() {
        return getPrefs().getString(KEY.NOTIFICATION_UPDATED_AT.toString(),"0");
    }

    public static void setNotificationSyncResumeState(long baseTimestamp, int nextPage, Long pendingMaxUpdatedAt) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putLong(KEY.NOTIFICATION_SYNC_BASE_TIMESTAMP.toString(), baseTimestamp);
        editor.putInt(KEY.NOTIFICATION_SYNC_RESUME_PAGE.toString(), nextPage);
        if (pendingMaxUpdatedAt != null) {
            editor.putLong(KEY.NOTIFICATION_SYNC_PENDING_MAX_UPDATED_AT.toString(), pendingMaxUpdatedAt);
        } else {
            editor.remove(KEY.NOTIFICATION_SYNC_PENDING_MAX_UPDATED_AT.toString());
        }
        editor.apply();
    }

    public static long getNotificationSyncBaseTimestamp() {
        return getPrefs().getLong(KEY.NOTIFICATION_SYNC_BASE_TIMESTAMP.toString(), -1L);
    }

    public static int getNotificationSyncResumePage() {
        return getPrefs().getInt(KEY.NOTIFICATION_SYNC_RESUME_PAGE.toString(), 1);
    }

    public static Long getNotificationSyncPendingMaxUpdatedAt() {
        String key = KEY.NOTIFICATION_SYNC_PENDING_MAX_UPDATED_AT.toString();
        return getPrefs().contains(key) ? getPrefs().getLong(key, 0L) : null;
    }

    public static void clearNotificationSyncResumeState() {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.remove(KEY.NOTIFICATION_SYNC_BASE_TIMESTAMP.toString());
        editor.remove(KEY.NOTIFICATION_SYNC_RESUME_PAGE.toString());
        editor.remove(KEY.NOTIFICATION_SYNC_PENDING_MAX_UPDATED_AT.toString());
        editor.apply();
    }

    public static void setObservationTypesUpdated(String observation_types_updated) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.OBSERVATION_TYPES_UPDATED_AT.toString(), observation_types_updated);
        editor.apply();
    }

    public static String getObservationTypesUpdated() {
        return getPrefs().getString(KEY.OBSERVATION_TYPES_UPDATED_AT.toString(),"0");
    }

    public static void setObservationsUpdatedAt(long observations_updated_at) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putLong(KEY.OBSERVATIONS_UPDATED_AT.toString(), observations_updated_at);
        editor.apply();
    }

    public static long getObservationsUpdatedAt() {
        return getPrefs().getLong(KEY.OBSERVATIONS_UPDATED_AT.toString(),0L);
    }

    public static void setTimeCountsUpdatedAt(long tc_updated_at) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putLong(KEY.TIME_COUNTS_UPDATED_AT.toString(), tc_updated_at);
        editor.apply();
    }

    public static long getTimeCountsUpdatedAt() {
        return getPrefs().getLong(KEY.TIME_COUNTS_UPDATED_AT.toString(),0L);
    }

    public static void setTaxaLastPageFetched(String last_page) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.TAXA_LAST_PAGE_FETCHED.toString(), last_page);
        editor.apply();
    }

    public static String getTaxaLastPageFetched() {
        return getPrefs().getString(KEY.TAXA_LAST_PAGE_FETCHED.toString(),"1");
    }

    public static void setFirstRun(boolean firstRun) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putBoolean(KEY.FIRST_RUN.toString(), firstRun);
        editor.apply();
    }

    public static Boolean isFirstRun() {
        return getPrefs().getBoolean(KEY.FIRST_RUN.toString(), true);
    }

    public static void setShowUpdateInfo52(boolean updateInfo) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putBoolean(KEY.SHOW_UPDATE_INFO_5_2.toString(), updateInfo);
        editor.apply();
    }

    public static Boolean isShowUpdateInfo52() {
        return getPrefs().getBoolean(KEY.SHOW_UPDATE_INFO_5_2.toString(), true);
    }

    public static void setPreviousLocationLong(String previousLocationLong) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.PREVIOUS_LOCATION_LONG.toString(), previousLocationLong);
        editor.apply();
    }

    public static String getPreviousLocationLong() {
        return getPrefs().getString(KEY.PREVIOUS_LOCATION_LONG.toString(),null);
    }

    public static void setPreviousLocationLat(String previousLocationLong) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.PREVIOUS_LOCATION_LAT.toString(), previousLocationLong);
        editor.apply();
    }

    public static String getPreviousLocationLat() {
        return getPrefs().getString(KEY.PREVIOUS_LOCATION_LAT.toString(),null);
    }

    public static String getLastInternetCheckout() {
        return getPrefs().getString(KEY.LAST_INTERNET_CHECK.toString(),"0");
    }

    public static void setLastInternetCheckout(String s) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(KEY.LAST_INTERNET_CHECK.toString(), s);
        editor.apply();
    }

    public static boolean getDisplayLocationNameInfo() {
        return getPrefs().getBoolean(KEY.DISPLAY_LOCATION_NAME_INFO.toString(),true);
    }

    public static void setDisplayLocationNameInfo(boolean b) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putBoolean(KEY.DISPLAY_LOCATION_NAME_INFO.toString(), b);
        editor.apply();
    }

    public static void setLastFcmToken(String token) {
        SecureTokenStorage.putEncrypted(getPrefs(), KEY.FCM_TOKEN.toString(), token);
    }

    public static String getLastFcmToken() {
        return SecureTokenStorage.getDecrypted(getPrefs(), KEY.FCM_TOKEN.toString());
    }

    public static void deleteFcmToken() {
        getPrefs().edit().remove(KEY.FCM_TOKEN.toString()).apply();
    }

    public static void deleteSettings() {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.clear();
        editor.apply();
    }

    public static void deleteAccountSettings() {
        SharedPreferences.Editor editor = getPrefs().edit();

        editor.remove(KEY.DATABASE_NAME.toString());
        editor.remove(KEY.FCM_TOKEN.toString());
        editor.remove(KEY.ACCESS_TOKEN.toString());
        editor.remove(KEY.REFRESH_TOKEN.toString());
        editor.remove(KEY.TOKEN_EXPIRE_TIMESTAMP.toString());

        editor.putBoolean(KEY.MAIL_CONFIRMED.toString(), false);
        editor.putBoolean(KEY.ENTRY_OPEN.toString(), false);

        editor.remove(KEY.TAXA_UPDATED_AT.toString());
        editor.remove(KEY.TAXA_LAST_PAGE_FETCHED.toString());
        editor.remove(KEY.SKIP_TAXA_UPDATE_FOR_THIS_TIMESTAMP.toString());
        editor.remove(KEY.NOTIFICATION_UPDATED_AT.toString());
        editor.remove(KEY.NOTIFICATION_SYNC_BASE_TIMESTAMP.toString());
        editor.remove(KEY.NOTIFICATION_SYNC_RESUME_PAGE.toString());
        editor.remove(KEY.NOTIFICATION_SYNC_PENDING_MAX_UPDATED_AT.toString());

        editor.putLong(KEY.OBSERVATIONS_UPDATED_AT.toString(), 0L);
        editor.putLong(KEY.TIME_COUNTS_UPDATED_AT.toString(), 0L);

        editor.remove(KEY.OBSERVATION_TYPES_UPDATED_AT.toString());
        editor.remove(KEY.LAST_INTERNET_CHECK.toString());

        editor.apply();
    }

}
