package org.biologer.biologer.helpers;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;

import androidx.exifinterface.media.ExifInterface;

import org.biologer.biologer.SettingsManager;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

public class PhotoUtils {

    private static final String TAG = "Biologer.PhotoUtils";
    private static final int MAX_DIMENSION = 1024;
    private static final int JPEG_QUALITY = 80;

    /**
     * Resizes, rotates and saves the image to app's private storage,
     * preserving EXIF metadata.
     */
    public static Uri resizeAndSave(Context context, Uri inputUri) throws IOException {
        ExifInterface sourceExif = getExifData(context, inputUri);
        int rotation = (sourceExif != null) ? getExifImageRotation(sourceExif) : 0;

        Bitmap bitmap = decodeDownsampledBitmap(context, inputUri);
        if (bitmap == null) {
            Log.e(TAG, "Failed to decode bitmap.");
            return null;
        }

        Bitmap result;
        if (Math.max(bitmap.getWidth(), bitmap.getHeight()) > MAX_DIMENSION) {
            result = resizeBitmap(bitmap);
            result = rotateBitmap(result, rotation);
        } else {
            result = rotateBitmap(bitmap, rotation);
        }

        Uri savedUri = saveBitmap(context, result);

        if (sourceExif != null && savedUri != null) {
            copyExifToFile(context, savedUri, sourceExif);
        }

        return savedUri;
    }

    private static Bitmap decodeDownsampledBitmap(Context context, Uri uri) throws IOException {
        try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) return null;
            FileDescriptor fd = pfd.getFileDescriptor();

            // get dimensions
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFileDescriptor(fd, null, options);

            options.inSampleSize = getInSampleSize(options);
            options.inJustDecodeBounds = false;

            return BitmapFactory.decodeFileDescriptor(fd, null, options);
        }
    }

    private static int getInSampleSize(BitmapFactory.Options options) {
        int inSampleSize = 1;
        int larger = Math.max(options.outHeight, options.outWidth);
        if (larger > PhotoUtils.MAX_DIMENSION) {
            final int halfSide = larger / 2;
            while ((halfSide / inSampleSize) >= PhotoUtils.MAX_DIMENSION) {
                inSampleSize *= 2;
            }
        }
        Log.d(TAG, "inSampleSize chosen: " + inSampleSize);
        return inSampleSize;
    }

    private static Bitmap resizeBitmap(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();

        if (width >= height) {
            float ratio = (float) height / width;
            width = PhotoUtils.MAX_DIMENSION;
            height = Math.round(PhotoUtils.MAX_DIMENSION * ratio);
        } else {
            float ratio = (float) width / height;
            height = PhotoUtils.MAX_DIMENSION;
            width = Math.round(PhotoUtils.MAX_DIMENSION * ratio);
        }
        return Bitmap.createScaledBitmap(bitmap, width, height, true);
    }

    private static Bitmap rotateBitmap(Bitmap bitmap, int degree) {
        if (degree == 0) return bitmap;
        Matrix matrix = new Matrix();
        matrix.postRotate(degree);
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
    }

    public static Uri saveBitmap(Context context, Bitmap bitmap) throws IOException {
        String filename = getImageFileName() + ".jpg";
        FileOutputStream fos = context.openFileOutput(filename, Context.MODE_PRIVATE);
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos);
        fos.flush();
        fos.close();

        File file = new File(context.getFilesDir(), filename);
        Uri uri = Uri.fromFile(file);
        Log.i(TAG, "Saved resized bitmap: " + uri);
        return uri;
    }

    private static String getImageFileName() {
        String uuid = UUID.randomUUID().toString().replaceAll("-", "");
        String timeStamp = new SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(new Date());
        return timeStamp + "_" + uuid;
    }

    private static ExifInterface getExifData(Context context, Uri uri) throws IOException {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is != null) {
                return new ExifInterface(is);
            }
        }
        return null;
    }

    private static int getExifImageRotation(ExifInterface exif) {
        int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        return switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90 -> 90;
            case ExifInterface.ORIENTATION_ROTATE_180 -> 180;
            case ExifInterface.ORIENTATION_ROTATE_270 -> 270;
            default -> 0;
        };
    }

    private static void copyExifToFile(Context context, Uri outputUri, ExifInterface source) throws IOException {
        try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(outputUri, "rw")) {
            if (pfd == null) return;
            ExifInterface dest = new ExifInterface(pfd.getFileDescriptor());
            for (String tag : EXIF_TAGS) {
                String val = source.getAttribute(tag);
                if (val != null) dest.setAttribute(tag, val);
            }
            // reset orientation, since we rotated bitmap
            dest.setAttribute(ExifInterface.TAG_ORIENTATION,
                    String.valueOf(ExifInterface.ORIENTATION_NORMAL));
            dest.saveAttributes();
        }
    }

    private static final String[] EXIF_TAGS = {
            ExifInterface.TAG_APERTURE_VALUE,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_PROCESSING_METHOD,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_ISO_SPEED,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_COLOR_SPACE,
            ExifInterface.TAG_ARTIST
    };

    // ---- Location and date extraction from picked photos ----
    //
    // The system photo picker (PickVisualMedia) strips GPS location data from
    // picked photos for privacy reasons (Google issue 243294058, marked as
    // won't fix), so the EXIF tags are often missing even when the original
    // photo contains them. As a workaround we (1) require the
    // ACCESS_MEDIA_LOCATION permission and (2) fall back to a MediaStore
    // query, which returns the unredacted location when the permission is
    // granted. This is the same approach used by other affected apps.

    /**
     * Extracts GPS coordinates from EXIF data.
     * Returns a two-element array {latitude, longitude}, or null when the
     * photo has no (readable) GPS tags - e.g. when the system photo picker
     * has redacted the location.
     */
    public static double[] getGpsCoordinates(ExifInterface exif) {
        if (exif == null) {
            return null;
        }
        String latRef = exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE_REF);
        String lngRef = exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF);
        String latRational = exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE);
        String lngRational = exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE);
        if (latRational == null || lngRational == null
                || latRef == null || lngRef == null) {
            return null;
        }
        try {
            double latitude = convertGpsRatio(latRational);
            if ("S".equalsIgnoreCase(latRef.trim())) {
                latitude = -latitude;
            }
            double longitude = convertGpsRatio(lngRational);
            if ("W".equalsIgnoreCase(lngRef.trim())) {
                longitude = -longitude;
            }
            return new double[]{latitude, longitude};
        } catch (Exception e) {
            Log.e(TAG, "Could not parse GPS coordinates from EXIF data: " + e.getMessage());
            return null;
        }
    }

    private static double convertGpsRatio(String ratio) {
        String[] parts = ratio.split(",");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Invalid GPS ratio: " + ratio);
        }
        double degrees = convertGpsRational(parts[0]);
        double minutes = convertGpsRational(parts[1]);
        double seconds = convertGpsRational(parts[2]);
        return degrees + (minutes / 60.0) + (seconds / 3600.0);
    }

    private static double convertGpsRational(String rational) {
        String[] parts = rational.split("/");
        if (parts.length == 2) {
            double denominator = Double.parseDouble(parts[1]);
            if (denominator != 0) {
                return Double.parseDouble(parts[0]) / denominator;
            }
        }
        return Double.parseDouble(rational);
    }

    /**
     * Extracts the date and time the photo was taken from EXIF data.
     * TAG_DATETIME_ORIGINAL is preferred over TAG_DATETIME.
     * Returns null when the photo has no readable date/time.
     */
    public static Calendar getPhotoDateTime(ExifInterface exif) {
        if (exif == null) {
            return null;
        }
        String dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
        if (dateTime == null || dateTime.isEmpty()) {
            dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME);
        }
        if (dateTime == null || dateTime.isEmpty()) {
            return null;
        }
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US);
            Date date = format.parse(dateTime);
            if (date == null) {
                return null;
            }
            Calendar calendar = Calendar.getInstance();
            calendar.setTime(date);
            return calendar;
        } catch (Exception e) {
            Log.e(TAG, "Could not parse EXIF date/time: " + e.getMessage());
            return null;
        }
    }

    /**
     * Fallback for the system photo picker's GPS stripping regression (Google
     * issue 243294058): queries MediaStore for the location and capture time
     * of the picked image. The values are only returned when the app holds
     * the ACCESS_MEDIA_LOCATION permission; otherwise the columns are null.
     */
    public static MediaStoreData getMediaStoreData(Context context, Uri uri) {
        String[] projection = {
                MediaStore.Images.ImageColumns.LATITUDE,
                MediaStore.Images.ImageColumns.LONGITUDE,
                MediaStore.Images.ImageColumns.DATE_TAKEN
        };
        try (Cursor cursor = context.getContentResolver().query(uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                Double latitude = cursor.isNull(0) ? null : cursor.getDouble(0);
                Double longitude = cursor.isNull(1) ? null : cursor.getDouble(1);
                long dateTaken = cursor.isNull(2) ? 0L : cursor.getLong(2);
                return new MediaStoreData(latitude, longitude, dateTaken);
            }
        } catch (Exception e) {
            Log.e(TAG, "MediaStore query for picked photo failed: " + e.getMessage());
        }
        return null;
    }

    /** Holds the unredacted location and capture time read from MediaStore. */
    public static class MediaStoreData {
        public final Double latitude;
        public final Double longitude;
        public final long dateTakenMillis;

        public MediaStoreData(Double latitude, Double longitude, long dateTakenMillis) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.dateTakenMillis = dateTakenMillis;
        }
    }

    /**
     * Downloads a file from a URL directly to the app's internal storage.
     *
     * @param context   Application context
     * @param urlString The remote image URL
     * @return The absolute path to the saved file, or null if it fails.
     * @throws PhotoDownloadException carrying the HTTP status code when the
     *         server responded with an error (401/403/404 are permanent;
     *         429/5xx are transient), so callers can retry selectively.
     */
    public static String downloadPhotoFile(Context context, String urlString)
            throws PhotoDownloadException {
        InputStream input = null;
        FileOutputStream fos = null;
        HttpURLConnection connection = null;

        try {
            URL url = new URL(urlString);
            connection = (HttpURLConnection) url.openConnection();
            String token = SettingsManager.getAccessToken();
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Accept", "application/json");
            connection.setConnectTimeout(15000);
            connection.connect();

            int responseCode = connection.getResponseCode();
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw new PhotoDownloadException(responseCode,
                        "Server returned HTTP " + responseCode + " for " + urlString);
            }

            String contentType = connection.getContentType();
            Log.i(TAG, "Photo content type: " + contentType);
            if (contentType != null && contentType.contains("text/html")) {
                // A 200 response with an HTML body means the server intercepted
                // the request (e.g. an auth wall). Retrying is pointless.
                Log.e(TAG, "Error: Server returned HTML instead of an image. Check Auth!");
                throw new PhotoDownloadException(
                        HttpURLConnection.HTTP_UNAUTHORIZED,
                        "Server returned HTML instead of an image (check auth).");
            }

            String filename = getImageFileName() + ".jpg";
            fos = context.openFileOutput(filename, Context.MODE_PRIVATE);

            input = connection.getInputStream();
            byte[] data = new byte[4096];
            int count;
            while ((count = input.read(data)) != -1) {
                fos.write(data, 0, count);
            }

            fos.flush();
            fos.close();

            File file = new File(context.getFilesDir(), filename);
            Log.i(TAG, "Downloaded and saved server photo: " + file.getAbsolutePath());

            return file.getAbsolutePath();

        } catch (PhotoDownloadException e) {
            // Re-throw: the caller decides whether to retry based on the code.
            throw e;
        } catch (Exception e) {
            // Network/IO failures (timeouts, no connection, mid-transfer drops)
            // are transient — signal retry with code 0.
            Log.e(TAG, "Error downloading from " + urlString, e);
            throw new PhotoDownloadException(0,
                    "Network error downloading " + urlString + ": " + e.getMessage());
        } finally {
            try {
                if (fos != null) fos.close();
                if (input != null) input.close();
                if (connection != null) connection.disconnect();
            } catch (IOException ignored) {}
        }
    }

    /**
     * Signals a failed photo download. A code of 0 means a transient network/IO
     * error; 429 and 5xx are transient HTTP errors; 401/403/404 (and other 4xx)
     * are permanent and should not be retried.
     */
    public static class PhotoDownloadException extends Exception {
        public final int code;

        public PhotoDownloadException(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
