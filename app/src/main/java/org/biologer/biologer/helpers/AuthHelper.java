package org.biologer.biologer.helpers;

import android.content.Context;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;

import org.biologer.biologer.BuildConfig;
import org.biologer.biologer.R;
import org.biologer.biologer.SettingsManager;
import org.biologer.biologer.network.InternetConnection;
import org.biologer.biologer.network.RetrofitClient;
import org.biologer.biologer.network.json.RefreshTokenResponse;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class AuthHelper {

    private static final String TAG = "Biologer.AuthHelper";

    private final Context context;

    public interface RefreshCallbacks {
        void onSuccess();   // token refreshed
        void onExpired();   // 401 or no refresh token -> must re-login
        void onError();     // network error or non-401 server error
    }

    public AuthHelper(Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * Returns the OAuth client credentials for the given database URL as
     * {client_id, client_secret}, or null if the URL is unknown. Shared by the
     * proactive refresh ({@link #refreshToken}) and the reactive one
     * ({@link org.biologer.biologer.network.TokenRefreshAuthenticator}).
     */
    public static String[] getClientCredentials(String databaseUrl) {
        switch (databaseUrl) {
            case "https://biologer.rs":
                return new String[]{"2", BuildConfig.BiologerRS_Key};
            case "https://biologer.hr":
                return new String[]{"2", BuildConfig.BiologerHR_Key};
            case "https://biologer.ba":
                return new String[]{"2", BuildConfig.BiologerBA_Key};
            case "https://biologer.me":
                return new String[]{"2", BuildConfig.BiologerME_Key};
            case "https://dev.biologer.rs":
                return new String[]{"6", BuildConfig.BiologerDEV_Key};
            default:
                return null;
        }
    }

    /**
     * Refreshes access and refresh tokens.
     * @param databaseUrl Current database URL (e.g. biologer.rs, .hr, .ba, .me, or dev.biologer.rs)
     * @param warnUser Whether to notify the user on failure
     * @param cb Tri-state callbacks
     */
    public void refreshToken(String databaseUrl, boolean warnUser, RefreshCallbacks cb) {
        String refreshToken = SettingsManager.getRefreshToken();
        if (refreshToken == null || refreshToken.isEmpty()) {
            Log.w(TAG, "No refresh token available.");
            cb.onExpired();
            return;
        }

        String[] credentials = getClientCredentials(databaseUrl);
        if (credentials == null) {
            Log.e(TAG, "Unknown database URL: " + databaseUrl);
            if (warnUser) {
                Toast.makeText(context, R.string.database_url_empty, Toast.LENGTH_LONG).show();
            }
            cb.onError();
            return;
        }
        String clientId = credentials[0];
        String apiKey = credentials[1];

        if (!InternetConnection.isConnected(context)) {
            if (warnUser) {
                Toast.makeText(context, R.string.no_internet_connection, Toast.LENGTH_LONG).show();
            }
            cb.onError();
            return;
        }

        Log.d(TAG, "Refreshing token for " + databaseUrl + " (client_id=" + clientId + ")");

        Call<RefreshTokenResponse> call = RetrofitClient
                .getService(databaseUrl)
                .refresh("refresh_token", clientId, apiKey, refreshToken, "*");

        call.enqueue(new Callback<>() {
            @Override
            public void onResponse(@NonNull Call<RefreshTokenResponse> call,
                                   @NonNull Response<RefreshTokenResponse> response) {
                if (response.code() == 401) {
                    Log.w(TAG, "Refresh token expired/invalid (401).");
                    if (warnUser) {
                        Toast.makeText(context, R.string.both_login_and_refresh_tokens_expired, Toast.LENGTH_LONG).show();
                    }
                    cb.onExpired();
                    return;
                }

                if (response.isSuccessful() && response.body() != null) {
                    RefreshTokenResponse body = response.body();
                    if (body.getAccessToken() == null || body.getAccessToken().isEmpty()) {
                        Log.e(TAG, "Refresh response contained no access token.");
                        if (warnUser) {
                            Toast.makeText(context, R.string.refresh_token_failed, Toast.LENGTH_LONG).show();
                        }
                        cb.onError();
                        return;
                    }
                    SettingsManager.setAccessToken(body.getAccessToken());
                    // Keep the old refresh token if the server did not send a new one.
                    if (body.getRefreshToken() != null && !body.getRefreshToken().isEmpty()) {
                        SettingsManager.setRefreshToken(body.getRefreshToken());
                    }
                    long expireAt = (System.currentTimeMillis() / 1000) + body.getExpiresIn();
                    SettingsManager.setTokenExpire(String.valueOf(expireAt));
                    Log.d(TAG, "Token refreshed. Expires at: " + expireAt);
                    cb.onSuccess();
                } else {
                    Log.e(TAG, "Failed to refresh token. Code: " + response.code());
                    if (warnUser) {
                        Toast.makeText(context, R.string.refresh_token_failed, Toast.LENGTH_LONG).show();
                    }
                    cb.onError();
                }
            }

            @Override
            public void onFailure(@NonNull Call<RefreshTokenResponse> call, @NonNull Throwable t) {
                Log.e(TAG, "Token refresh failed: " + t.getMessage());
                if (warnUser) {
                    Toast.makeText(context, R.string.refresh_token_failed, Toast.LENGTH_LONG).show();
                }
                cb.onError();
            }
        });
    }
}
