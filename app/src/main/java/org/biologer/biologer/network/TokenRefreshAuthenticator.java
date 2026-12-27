package org.biologer.biologer.network;

import android.content.Intent;
import android.util.Log;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.biologer.biologer.App;
import org.biologer.biologer.SettingsManager;
import org.biologer.biologer.helpers.AuthHelper;
import org.biologer.biologer.network.json.RefreshTokenResponse;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Authenticator;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.Route;

/**
 * OkHttp {@link Authenticator} that reactively refreshes an expired access
 * token whenever ANY request (Retrofit call, worker, service) comes back with
 * HTTP 401.
 *
 * Why this exists: the proactive refresh in ActivityLanding runs once per app
 * launch and is asynchronous, so an access token could expire mid-session (or
 * before the refresh finished) and every request would then fail with 401 with
 * no recovery path.
 *
 * Behaviour:
 *  - Single-flight: refreshes are serialized on a static lock. A second thread
 *    that sees the access token already changed simply retries its own request.
 *  - The retried request is marked with {@link #RETRY_MARKER}; if it still
 *    gets a 401 we give up and broadcast {@link #ACTION_TOKEN_EXPIRED}.
 *  - Requests to /oauth/token (login/refresh endpoints) are never challenged:
 *    a 401 there means "credentials/refresh token invalid", which the caller
 *    (AuthHelper) handles instead.
 *  - When the refresh token itself is invalid (401) or missing, we broadcast
 *    {@link #ACTION_TOKEN_EXPIRED} so the UI can send the user to the login
 *    screen (ActivityLanding listens for it).
 */
public final class TokenRefreshAuthenticator implements Authenticator {

    private static final String TAG = "Biologer.TokenRefreshAuth";

    /** Broadcast action sent when the session can no longer be refreshed. */
    public static final String ACTION_TOKEN_EXPIRED =
            "org.biologer.biologer.action.TOKEN_EXPIRED";

    /** Marker header on the single retry, to avoid infinite 401 loops. */
    private static final String RETRY_MARKER = "X-Biologer-Auth-Retry";

    private static final Object REFRESH_LOCK = new Object();

    private static final int RESULT_OK = 1;
    private static final int RESULT_TRANSIENT_ERROR = 0;
    private static final int RESULT_RELOGIN_REQUIRED = -1;

    /**
     * Dedicated client WITHOUT the auth interceptor/authenticator, so the
     * refresh call itself can never recurse.
     */
    private static final OkHttpClient REFRESH_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build();

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Override
    public Request authenticate(Route route, Response response) {
        Request failed = response.request();

        // Never challenge the OAuth endpoints themselves: a 401 there is a
        // credentials problem for the caller (AuthHelper) to handle, and
        // retrying would just burn the refresh token.
        if (failed.url().encodedPath().endsWith("/oauth/token")) {
            return null;
        }

        // Already retried once with a fresh token — give up.
        if (failed.header(RETRY_MARKER) != null) {
            Log.w(TAG, "Request still 401 after a token refresh; giving up.");
            notifyReLoginRequired();
            return null;
        }

        String failedAuthHeader = failed.header("Authorization");

        synchronized (REFRESH_LOCK) {
            String currentToken = SettingsManager.getAccessToken();
            boolean refreshedElsewhere = currentToken != null && !currentToken.isEmpty()
                    && (failedAuthHeader == null
                        || !failedAuthHeader.equals("Bearer " + currentToken));

            if (!refreshedElsewhere) {
                int result = refreshSynchronously(failed.url());
                if (result == RESULT_RELOGIN_REQUIRED) {
                    notifyReLoginRequired();
                    return null;
                }
                if (result != RESULT_OK) {
                    // Transient failure (offline, server hiccup): let the 401
                    // propagate to the caller, which can retry later.
                    return null;
                }
            }

            String token = SettingsManager.getAccessToken();
            if (token == null || token.isEmpty()) {
                notifyReLoginRequired();
                return null;
            }

            Log.d(TAG, "Retrying 401 request with a refreshed token.");
            return failed.newBuilder()
                    .header("Authorization", "Bearer " + token)
                    .header(RETRY_MARKER, "1")
                    .build();
        }
    }

    /**
     * Performs the refresh_token grant synchronously (this runs on an OkHttp
     * worker thread) and persists the new token pair.
     */
    private static int refreshSynchronously(HttpUrl requestUrl) {
        String refreshToken = SettingsManager.getRefreshToken();
        if (refreshToken == null || refreshToken.isEmpty()) {
            Log.w(TAG, "No refresh token available.");
            return RESULT_RELOGIN_REQUIRED;
        }

        // Derive the origin (scheme://host[:port]) of the failed request; it
        // matches the database URLs used by AuthHelper.getClientCredentials.
        String origin = requestUrl.resolve("/").toString();
        if (origin.endsWith("/")) {
            origin = origin.substring(0, origin.length() - 1);
        }
        String[] credentials = AuthHelper.getClientCredentials(origin);
        if (credentials == null) {
            Log.e(TAG, "Unknown database URL: " + origin);
            return RESULT_RELOGIN_REQUIRED;
        }

        FormBody form = new FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("client_id", credentials[0])
                .add("client_secret", credentials[1])
                .add("refresh_token", refreshToken)
                .add("scope", "*")
                .build();
        Request request = new Request.Builder()
                .url(origin + "/oauth/token")
                .header("Accept", "application/json")
                .post(form)
                .build();

        try (Response response = REFRESH_CLIENT.newCall(request).execute()) {
            if (response.code() == 401) {
                Log.w(TAG, "Refresh token expired/invalid (401).");
                return RESULT_RELOGIN_REQUIRED;
            }

            String body = response.body() == null ? null : response.body().string();
            if (!response.isSuccessful() || body == null) {
                Log.e(TAG, "Token refresh failed. Code: " + response.code());
                return RESULT_TRANSIENT_ERROR;
            }

            RefreshTokenResponse parsed = MAPPER.readValue(body, RefreshTokenResponse.class);
            if (parsed.getAccessToken() == null || parsed.getAccessToken().isEmpty()) {
                Log.e(TAG, "Token refresh response contained no access token.");
                return RESULT_TRANSIENT_ERROR;
            }

            SettingsManager.setAccessToken(parsed.getAccessToken());
            if (parsed.getRefreshToken() != null && !parsed.getRefreshToken().isEmpty()) {
                SettingsManager.setRefreshToken(parsed.getRefreshToken());
            }
            long expireAt = (System.currentTimeMillis() / 1000) + parsed.getExpiresIn();
            SettingsManager.setTokenExpire(String.valueOf(expireAt));
            Log.d(TAG, "Token refreshed reactively. Expires at: " + expireAt);
            return RESULT_OK;
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Token refresh failed: " + e.getMessage());
            return RESULT_TRANSIENT_ERROR;
        }
    }

    private static void notifyReLoginRequired() {
        Log.w(TAG, "Session cannot be refreshed; broadcasting re-login request.");
        LocalBroadcastManager.getInstance(App.get())
                .sendBroadcast(new Intent(ACTION_TOKEN_EXPIRED));
    }
}