package org.biologer.biologer.helpers;

import android.content.Context;

import org.biologer.biologer.R;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates weather and timed-count parameters against the server's accepted rules.
 * <p>
 * Rules (from the API):
 * <ul>
 *   <li>wind_direction — nullable, must be one of: N, NE, E, SE, S, SW, W, NW (case-sensitive uppercase)</li>
 *   <li>wind_speed — nullable, integer, 0–12 (Beaufort scale)</li>
 *   <li>temperature — nullable, numeric, no range limit</li>
 *   <li>humidity — nullable, integer, 0–100</li>
 *   <li>cloud_cover — nullable, integer, 0–100</li>
 *   <li>atmospheric_pressure — nullable, numeric, min 0</li>
 *   <li>count_duration — nullable, integer, min 0</li>
 * </ul>
 */
public class WeatherValidator {

    /** The 8 valid compass directions accepted by the server. */
    private static final Set<String> VALID_WIND_DIRECTIONS = new LinkedHashSet<>(Arrays.asList(
            "N", "NE", "E", "SE", "S", "SW", "W", "NW"
    ));

    private static final int WIND_SPEED_MIN = 0;
    private static final int WIND_SPEED_MAX = 12;
    private static final int PERCENTAGE_MIN = 0;
    private static final int PERCENTAGE_MAX = 100;
    private static final int PRESSURE_MIN = 0;
    private static final int DURATION_MIN = 0;
    /** Realistic Earth surface temperature range in °C (record low: -89.2, record high: 56.7). */
    private static final double TEMPERATURE_MIN = -90.0;
    private static final double TEMPERATURE_MAX = 60.0;

    /**
     * Validates a single wind direction string.
     *
     * @param direction the value to check (may be null)
     * @return null if valid, or a localized error message string
     */
    public static String validateWindDirection(String direction) {
        if (direction == null || direction.trim().isEmpty()) {
            return null; // nullable — empty is OK
        }
        if (!VALID_WIND_DIRECTIONS.contains(direction)) {
            return "Wind direction must be one of: N, NE, E, SE, S, SW, W, NW";
        }
        return null;
    }

    /**
     * Validates wind speed (Beaufort scale).
     *
     * @param speed the value to check (may be null)
     * @return null if valid, or an error message string
     */
    public static String validateWindSpeed(Integer speed) {
        if (speed == null) return null;
        if (speed < WIND_SPEED_MIN || speed > WIND_SPEED_MAX) {
            return "Wind speed must be between 0 and 12 (Beaufort scale)";
        }
        return null;
    }

    /**
     * Validates humidity percentage.
     *
     * @param humidity the value to check (may be null)
     * @return null if valid, or an error message string
     */
    public static String validateHumidity(Integer humidity) {
        if (humidity == null) return null;
        if (humidity < PERCENTAGE_MIN || humidity > PERCENTAGE_MAX) {
            return "Humidity must be between 0 and 100%";
        }
        return null;
    }

    /**
     * Validates cloud cover percentage.
     *
     * @param cloudCover the value to check (may be null)
     * @return null if valid, or an error message string
     */
    public static String validateCloudCover(Integer cloudCover) {
        if (cloudCover == null) return null;
        if (cloudCover < PERCENTAGE_MIN || cloudCover > PERCENTAGE_MAX) {
            return "Cloud cover must be between 0 and 100%";
        }
        return null;
    }

    /**
     * Validates temperature against realistic Earth surface values.
     *
     * @param temperature the value to check (may be null)
     * @return null if valid, or an error message string
     */
    public static String validateTemperature(Double temperature) {
        if (temperature == null) return null;
        if (temperature < TEMPERATURE_MIN || temperature > TEMPERATURE_MAX) {
            return "Temperature must be between -90°C and 60°C";
        }
        return null;
    }

    /**
     * Validates atmospheric pressure.
     *
     * @param pressure the value to check (may be null)
     * @return null if valid, or an error message string
     */
    public static String validateAtmosphericPressure(Integer pressure) {
        if (pressure == null) return null;
        if (pressure < PRESSURE_MIN) {
            return "Atmospheric pressure must be 0 or greater";
        }
        return null;
    }

    /**
     * Validates count duration in minutes.
     *
     * @param duration the value to check (may be null)
     * @return null if valid, or an error message string
     */
    public static String validateCountDuration(Integer duration) {
        if (duration == null) return null;
        if (duration < DURATION_MIN) {
            return "Count duration must be 0 or greater";
        }
        return null;
    }

    /**
     * Validates all timed-count weather fields and returns a map of
     * field-name → error-message for every field that fails.
     *
     * @param windDirection     current wind direction value
     * @param windSpeed         current wind speed value
     * @param humidity          current humidity value
     * @param cloudCover        current cloud cover value
     * @param atmosphericPressure current atmospheric pressure value
     * @param countDuration     current count duration value
     * @param temperature       current temperature value
     * @return a map of field names to error messages; empty if all valid
     */
    public static Map<String, String> validateAll(
            String windDirection,
            Integer windSpeed,
            Integer humidity,
            Integer cloudCover,
            Integer atmosphericPressure,
            Integer countDuration,
            Double temperature
    ) {
        LinkedHashMap<String, String> errors = new LinkedHashMap<>();

        putIfNotNull(errors, "temperature", validateTemperature(temperature));
        putIfNotNull(errors, "wind_direction", validateWindDirection(windDirection));
        putIfNotNull(errors, "wind_speed", validateWindSpeed(windSpeed));
        putIfNotNull(errors, "humidity", validateHumidity(humidity));
        putIfNotNull(errors, "cloud_cover", validateCloudCover(cloudCover));
        putIfNotNull(errors, "atmospheric_pressure", validateAtmosphericPressure(atmosphericPressure));
        putIfNotNull(errors, "count_duration", validateCountDuration(countDuration));

        return errors;
    }

    /**
     * Validates all timed-count weather fields and returns a map of
     * field-name → localized error message for every field that fails.
     *
     * @param context             Android context for resolving string resources
     * @param windDirection       current wind direction value
     * @param windSpeed           current wind speed value
     * @param humidity            current humidity value
     * @param cloudCover          current cloud cover value
     * @param atmosphericPressure current atmospheric pressure value
     * @param countDuration       current count duration value
     * @param temperature         current temperature value
     * @return a map of field names to localized error messages; empty if all valid
     */
    public static Map<String, String> validateAllLocalized(
            Context context,
            String windDirection,
            Integer windSpeed,
            Integer humidity,
            Integer cloudCover,
            Integer atmosphericPressure,
            Integer countDuration,
            Double temperature
    ) {
        LinkedHashMap<String, String> errors = new LinkedHashMap<>();

        String err;
        err = validateTemperature(temperature);
        if (err != null) errors.put("temperature", context.getString(R.string.error_temperature_range));

        err = validateWindDirection(windDirection);
        if (err != null) errors.put("wind_direction", context.getString(R.string.error_wind_direction_invalid));

        err = validateWindSpeed(windSpeed);
        if (err != null) errors.put("wind_speed", context.getString(R.string.error_wind_speed_range));

        err = validateHumidity(humidity);
        if (err != null) errors.put("humidity", context.getString(R.string.error_humidity_range));

        err = validateCloudCover(cloudCover);
        if (err != null) errors.put("cloud_cover", context.getString(R.string.error_cloud_cover_range));

        err = validateAtmosphericPressure(atmosphericPressure);
        if (err != null) errors.put("atmospheric_pressure", context.getString(R.string.error_atmospheric_pressure_min));

        err = validateCountDuration(countDuration);
        if (err != null) errors.put("count_duration", context.getString(R.string.error_count_duration_min));

        return errors;
    }

    /**
     * Parses server validation error messages from the API error body JSON.
     * The server returns errors like:
     * <pre>
     * {"message":"...","errors":{"wind_direction":["The selected wind direction is invalid."],
     *  "wind_speed":["The wind speed may not be greater than 12."]}}
     * </pre>
     *
     * @param errorsMap the "errors" map from the parsed JSON response
     * @return a map of field names to error messages
     */
    public static Map<String, String> parseServerErrors(Map<String, List<String>> errorsMap) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        if (errorsMap == null) return result;

        for (Map.Entry<String, List<String>> entry : errorsMap.entrySet()) {
            List<String> messages = entry.getValue();
            if (messages != null && !messages.isEmpty()) {
                result.put(entry.getKey(), String.join("; ", messages));
            }
        }
        return result;
    }

    /**
     * Returns the set of valid wind direction strings.
     */
    public static Set<String> getValidWindDirections() {
        return VALID_WIND_DIRECTIONS;
    }

    private static void putIfNotNull(Map<String, String> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}