package org.biologer.biologer.network;

import android.util.Log;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.biologer.biologer.BuildConfig;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.logging.HttpLoggingInterceptor;
import retrofit2.Retrofit;
import retrofit2.converter.jackson.JacksonConverterFactory;

public class RetrofitWeatherClient {

    private static final String TAG = "Biologer.RWeatherClient";
    private static final String BASE_URL = "https://api.openweathermap.org/data/2.5/";
    private static volatile RetrofitWeatherService weatherService = null;

    public static synchronized RetrofitWeatherService getClient() {
        if (weatherService == null) {
            try {
                Log.d(TAG, "Attempting to build Retrofit client...");

                ObjectMapper mapper = new ObjectMapper();
                mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                mapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);

                OkHttpClient.Builder clientBuilder = new OkHttpClient.Builder()
                        .readTimeout(15, TimeUnit.SECONDS)
                        .connectTimeout(10, TimeUnit.SECONDS)
                        .writeTimeout(15, TimeUnit.SECONDS);

                if (BuildConfig.DEBUG) {
                    HttpLoggingInterceptor logging = new HttpLoggingInterceptor();
                    logging.setLevel(HttpLoggingInterceptor.Level.BODY);
                    clientBuilder.addInterceptor(logging);
                }

                Retrofit retrofit = new Retrofit.Builder()
                        .baseUrl(BASE_URL)
                        .client(clientBuilder.build())
                        .addConverterFactory(JacksonConverterFactory.create(mapper))
                        .build();

                weatherService = retrofit.create(RetrofitWeatherService.class);
                Log.d(TAG, "Retrofit client successfully built.");

            } catch (Exception e) {
                Log.e(TAG, "Failed to build Retrofit client.", e);
            }
        }
        return weatherService;
    }
}