package org.biologer.biologer.network;

import android.util.Log;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.biologer.biologer.BuildConfig;
import org.biologer.biologer.SettingsManager;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.logging.HttpLoggingInterceptor;
import retrofit2.Retrofit;
import retrofit2.converter.jackson.JacksonConverterFactory;

public class RetrofitClient {

    private static final String TAG = "Biologer.RetroClient";
    private static Retrofit retrofit = null;

    private static Retrofit getClient(String base_url) {
        if (base_url == null || base_url.trim().isEmpty()) {
            Log.e(TAG, "Database URL is null or empty. Cannot build Retrofit client.");
            throw new IllegalArgumentException("Database URL cannot be null or empty for RetrofitClient.");
        } else {
            if (retrofit == null || !retrofit.baseUrl().toString().equals(base_url)) {
                ObjectMapper mapper = new ObjectMapper();
                mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                mapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);

                OkHttpClient.Builder clientBuilder = new OkHttpClient.Builder()
                        .connectTimeout(30, TimeUnit.SECONDS)
                        .readTimeout(60, TimeUnit.SECONDS)
                        .writeTimeout(60, TimeUnit.SECONDS)
                        .addInterceptor(
                                chain -> {
                                    Request request = chain.request();
                                    String accessToken = SettingsManager.getAccessToken();
                                    // Don't send the null token value
                                    if (accessToken != null && !accessToken.isEmpty()) {
                                        request = request.newBuilder()
                                                .header("Authorization", "Bearer " + accessToken)
                                                .build();
                                    }

                                    return chain.proceed(request);
                                }
                        )
                        // Reactively refresh an expired token on 401 error
                        .authenticator(new TokenRefreshAuthenticator());

                if (BuildConfig.DEBUG) {
                    HttpLoggingInterceptor logging = new HttpLoggingInterceptor();
                    logging.redactHeader("Authorization");
                    logging.setLevel(HttpLoggingInterceptor.Level.BODY);
                    clientBuilder.addInterceptor(logging);
                }

                retrofit = new Retrofit.Builder()
                        .baseUrl(base_url)
                        .client(clientBuilder.build())
                        .addConverterFactory(JacksonConverterFactory.create(mapper))
                        .build();
            }
            return retrofit;
        }
    }

    public static RetrofitService getService(String base_url) {
        retrofit = getClient(base_url);
        RetrofitService service;
        service = retrofit.create(RetrofitService.class);
        return service;
    }
}