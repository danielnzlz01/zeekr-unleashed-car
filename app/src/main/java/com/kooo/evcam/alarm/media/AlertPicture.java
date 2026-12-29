/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * Portions Copyright (C) 2026 Fab (Fabbbrrr) - https://github.com/Fabbbrrr
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.alarm.media;

import android.graphics.Bitmap;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.zeekr.FisheyeCorrector;

import java.io.ByteArrayOutputStream;

public final class AlertPicture {

    public static final int COLUMNS = 2;
    public static final int ROWS = 2;

    private static final String TAG = "AlertPicture";

    private AlertPicture() {
    }

    public static Bitmap straighten(Bitmap grid, boolean straighten, float fovDegrees,
                                    String projection) {
        if (!straighten || grid == null || grid.isRecycled()) {
            return grid;
        }
        try {
            return FisheyeCorrector.correctGrid(grid, COLUMNS, ROWS, fovDegrees, projection);
        } catch (RuntimeException | OutOfMemoryError e) {
            AppLog.w(TAG, "straighten failed, sending the picture as it is: " + e);
            return grid;
        }
    }

    /**
     * 从 2×2 四宫格里切出单独一路画面（0=前 左上，1=后 右上，2=左 左下，3=右 右下；与 {@code LaneCycle} 一致）。
     */
    public static Bitmap cropQuadrant(Bitmap grid, int cellIndex) {
        if (grid == null || grid.isRecycled() || cellIndex < 0 || cellIndex >= COLUMNS * ROWS) {
            return null;
        }
        int cellWidth = grid.getWidth() / COLUMNS;
        int cellHeight = grid.getHeight() / ROWS;
        if (cellWidth <= 0 || cellHeight <= 0) {
            return null;
        }
        int col = cellIndex % COLUMNS;
        int row = cellIndex / COLUMNS;
        try {
            return Bitmap.createBitmap(grid, col * cellWidth, row * cellHeight, cellWidth, cellHeight);
        } catch (RuntimeException | OutOfMemoryError e) {
            AppLog.w(TAG, "cropQuadrant failed for cell " + cellIndex + ": " + e);
            return null;
        }
    }

    /**
     * 掰直单独一路单格画面（1×1）。
     */
    public static Bitmap straightenSingle(Bitmap tile, boolean straighten, float fovDegrees,
                                          String projection) {
        if (!straighten || tile == null || tile.isRecycled()) {
            return tile;
        }
        try {
            return FisheyeCorrector.correctGrid(tile, 1, 1, fovDegrees, projection);
        } catch (RuntimeException | OutOfMemoryError e) {
            AppLog.w(TAG, "straightenSingle failed, sending the tile as it is: " + e);
            return tile;
        }
    }

    /**
     * 按更高初始画质压进预算（用于主动抓拍 / 增强的 Standard 与 High 档位，优先保留车牌细节）。
     */
    public static byte[] jpegUnderWithMaxQuality(Bitmap bitmap, int maxBytes, int topQuality) {
        if (bitmap == null || bitmap.isRecycled()) {
            return null;
        }
        int budget = maxBytes > 0 ? maxBytes : PictureBudget.ALERT_BYTES;
        int[] highSteps = topQuality >= 90 ? new int[]{topQuality, 85, 78}
                : topQuality > 70 ? new int[]{topQuality, 76}
                : new int[0];
        for (int q : highSteps) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, bytes);
            byte[] encoded = bytes.toByteArray();
            if (PictureBudget.fits(encoded.length, budget)) {
                return encoded;
            }
        }
        return jpegUnder(bitmap, budget);
    }

    /**
     * 压进预算：先降画质，再缩小，到 {@code maxBytes} 以内就停（{@link PictureBudget}）。
     *
     * @return 压好的 JPEG；哪一档都压不进去时返回 {@code null}（不发超预算的图）
     *
     * Compress into the budget: quality first, then size, stopping once it fits ({@link PictureBudget}).
     *
     * @return the JPEG, or {@code null} when no step fits (an over-budget picture is never sent)
     */
    public static byte[] jpegUnder(Bitmap bitmap, int maxBytes) {
        if (bitmap == null || bitmap.isRecycled()) {
            return null;
        }
        int budget = maxBytes > 0 ? maxBytes : PictureBudget.ALERT_BYTES;
        for (int step = 0; step < PictureBudget.steps(); step++) {
            float[] plan = PictureBudget.step(step);
            if (plan == null) {
                break;
            }
            float scale = plan[0];
            int quality = (int) plan[1];
            Bitmap source = bitmap;
            Bitmap scaled = null;
            if (PictureBudget.shrinks(scale)) {
                int width = Math.max(1, Math.round(bitmap.getWidth() * scale));
                int height = Math.max(1, Math.round(bitmap.getHeight() * scale));
                scaled = Bitmap.createScaledBitmap(bitmap, width, height, true);
                source = scaled;
            }
            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                source.compress(Bitmap.CompressFormat.JPEG, quality, bytes);
                byte[] encoded = bytes.toByteArray();
                if (PictureBudget.fits(encoded.length, budget)) {
                    return encoded;
                }
            } finally {
                if (scaled != null && scaled != bitmap && !scaled.isRecycled()) {
                    scaled.recycle();
                }
            }
        }
        return null;
    }

    public static Bitmap stamped(Bitmap source, String text) {
        if (source == null || source.isRecycled()) {
            return null;
        }
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }
        try {
            Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(out);
            canvas.drawBitmap(source, 0f, 0f, null);
            if (text == null || text.isEmpty()) {
                return out;
            }
            float margin = width * 0.02f;
            float size = height * 0.035f;
            android.graphics.Paint paint = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            paint.setTextSize(size);
            float baseline = height - margin;
            float offset = Math.max(1f, size * 0.08f);
            android.graphics.Paint shadow = new android.graphics.Paint(paint);
            shadow.setColor(android.graphics.Color.argb(220, 0, 0, 0));
            canvas.drawText(text, margin + offset, baseline + offset, shadow);
            paint.setColor(android.graphics.Color.WHITE);
            canvas.drawText(text, margin, baseline, paint);
            return out;
        } catch (RuntimeException | OutOfMemoryError e) {
            AppLog.w(TAG, "could not stamp the moment onto the picture: " + e);
            return null;
        }
    }
}
