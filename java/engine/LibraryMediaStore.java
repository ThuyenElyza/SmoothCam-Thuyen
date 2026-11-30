package com.smoothcam.liquidglass.engine;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class LibraryMediaStore {
    public static class MediaItem {
        public final Uri uri;
        public final String displayName;
        public final boolean isVideo;
        public final long dateTakenMs;
        public final long sizeBytes;

        public MediaItem(Uri uri, String displayName, boolean isVideo, long dateTakenMs, long sizeBytes) {
            this.uri = uri;
            this.displayName = displayName;
            this.isVideo = isVideo;
            this.dateTakenMs = dateTakenMs;
            this.sizeBytes = sizeBytes;
        }
    }

    public static Uri savePhoto(Context context, Bitmap source, boolean withLiquidGlassWatermark, String metaText) {
        Bitmap output = withLiquidGlassWatermark ? applyLiquidGlassWatermark(source, metaText) : source;
        String fileName = "SMOOTHCAM_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";

        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/SmoothCam");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }

        ContentResolver resolver = context.getContentResolver();
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return null;

        try (OutputStream out = resolver.openOutputStream(uri)) {
            if (out != null) {
                output.compress(Bitmap.CompressFormat.JPEG, 96, out);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                resolver.update(uri, values, null, null);
            }
            return uri;
        } catch (Exception e) {
            return null;
        }
    }

    public static Uri saveVideoFile(Context context, File tempFile, String prefix) {
        if (tempFile == null || !tempFile.exists()) return null;
        String fileName = prefix + "_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/SmoothCam");
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
        }

        ContentResolver resolver = context.getContentResolver();
        Uri uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return null;

        try (OutputStream out = resolver.openOutputStream(uri);
             FileInputStream in = new FileInputStream(tempFile)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) {
                if (out != null) out.write(buf, 0, len);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear();
                values.put(MediaStore.Video.Media.IS_PENDING, 0);
                resolver.update(uri, values, null, null);
            }
            return uri;
        } catch (Exception e) {
            return null;
        }
    }

    public static List<MediaItem> querySmoothCamMedia(Context context) {
        List<MediaItem> items = new ArrayList<>();
        ContentResolver resolver = context.getContentResolver();

        String[] imgCols = {MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.SIZE};
        try (Cursor c = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, imgCols,
                MediaStore.Images.Media.DISPLAY_NAME + " LIKE ?", new String[]{"SMOOTHCAM_%"},
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    Uri uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
                    items.add(new MediaItem(uri, c.getString(1), false, c.getLong(2) * 1000L, c.getLong(3)));
                }
            }
        } catch (Exception ignored) {
        }

        String[] vidCols = {MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.SIZE};
        try (Cursor c = resolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, vidCols,
                MediaStore.Video.Media.DISPLAY_NAME + " LIKE ?", new String[]{"SC_%"},
                MediaStore.Video.Media.DATE_ADDED + " DESC")) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                    items.add(new MediaItem(uri, c.getString(1), true, c.getLong(2) * 1000L, c.getLong(3)));
                }
            }
        } catch (Exception ignored) {
        }

        items.sort((a, b) -> Long.compare(b.dateTakenMs, a.dateTakenMs));
        return items;
    }

    private static Bitmap applyLiquidGlassWatermark(Bitmap src, String metaText) {
        int barH = Math.max(96, src.getHeight() / 12);
        Bitmap result = Bitmap.createBitmap(src.getWidth(), src.getHeight() + barH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        canvas.drawColor(Color.parseColor("#0B111A"));
        canvas.drawBitmap(src, 0f, 0f, null);

        Paint glassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        glassPaint.setColor(Color.parseColor("#26E2ECF5"));
        RectF barRect = new RectF(24f, src.getHeight() + 12f, src.getWidth() - 24f, result.getHeight() - 12f);
        canvas.drawRoundRect(barRect, 24f, 24f, glassPaint);

        Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(2f);
        borderPaint.setColor(Color.parseColor("#5522D3EE"));
        canvas.drawRoundRect(barRect, 24f, 24f, borderPaint);

        Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        titlePaint.setColor(Color.WHITE);
        titlePaint.setTextSize(barH * 0.30f);
        titlePaint.setFakeBoldText(true);
        canvas.drawText("SMOOTHCAM • iOS 26 LIQUID GLASS", 52f, src.getHeight() + barH * 0.56f, titlePaint);

        Paint metaPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        metaPaint.setColor(Color.parseColor("#22D3EE"));
        metaPaint.setTextSize(barH * 0.24f);
        metaPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(metaText, src.getWidth() - 52f, src.getHeight() + barH * 0.56f, metaPaint);

        return result;
    }
}
