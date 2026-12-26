package com.better.heybox.liquidglass.os3;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.NinePatch;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.fonts.Font;
import android.graphics.text.MeasuredText;

import com.better.heybox.liquidglass.LiquidGlassLog;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;

/**
 * OS3 胶囊取样软件回放 Canvas：
 * - Bitmap.Config.HARDWARE 位图转换为受单图/总字节预算约束的软件副本；
 * - 优先正常绘制，仅将硬件不兼容（如 HARDWARE BitmapShader/ComposeShader）引发的单次
 *   绘制异常隔离并跳过该次绘制，保留其余内容，避免整帧退回实色。
 */
public final class Os3BackdropCanvas extends Canvas {

    private static final long MAX_SINGLE_BITMAP_BYTES = 2L * 1024L * 1024L;
    private static final long MAX_TOTAL_CACHE_BYTES = 4L * 1024L * 1024L;

    private static final class CacheEntry {
        final WeakReference<Bitmap> key;
        final Bitmap copy;
        final long bytes;
        long lastUse;
        long lastFrame;

        CacheEntry(Bitmap bitmap, Bitmap copy, long bytes,
                   long lastUse, long lastFrame) {
            this.key = new WeakReference<>(bitmap);
            this.copy = copy;
            this.bytes = bytes;
            this.lastUse = lastUse;
            this.lastFrame = lastFrame;
        }
    }

    private final WeakHashMap<Bitmap, CacheEntry> mHardwareCopies =
            new WeakHashMap<>();
    private final ArrayList<CacheEntry> mCacheOrder = new ArrayList<>();
    private long mCacheBytes;
    private long mCacheClock;
    private long mFrameGeneration;
    private long mCopyCount;

    public Os3BackdropCanvas(Bitmap bitmap) {
        super(bitmap);
    }

    /** 每次取样开始前调用：重置当前帧代次，保护本帧已用缓存并允许淘汰旧帧条目。 */
    public void beginFrame() {
        mFrameGeneration++;
    }

    public long getCopyCount() {
        return mCopyCount;
    }

    @Override
    public void drawBitmap(Bitmap bitmap, float left, float top, Paint paint) {
        Bitmap safe = softwareBitmap(bitmap);
        if (safe == null) {
            return;
        }
        try {
            super.drawBitmap(safe, left, top, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawBitmap(Bitmap bitmap, Rect src, RectF dst, Paint paint) {
        Bitmap safe = softwareBitmap(bitmap);
        if (safe == null) {
            return;
        }
        try {
            super.drawBitmap(safe, src, dst, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawBitmap(Bitmap bitmap, Rect src, Rect dst, Paint paint) {
        Bitmap safe = softwareBitmap(bitmap);
        if (safe == null) {
            return;
        }
        try {
            super.drawBitmap(safe, src, dst, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawBitmap(Bitmap bitmap, Matrix matrix, Paint paint) {
        Bitmap safe = softwareBitmap(bitmap);
        if (safe == null) {
            return;
        }
        try {
            super.drawBitmap(safe, matrix, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawBitmap(int[] colors, int offset, int stride,
                           float x, float y, int width, int height,
                           boolean hasAlpha, Paint paint) {
        try {
            super.drawBitmap(colors, offset, stride,
                    x, y, width, height, hasAlpha, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawBitmap(int[] colors, int offset, int stride,
                           int x, int y, int width, int height,
                           boolean hasAlpha, Paint paint) {
        try {
            super.drawBitmap(colors, offset, stride,
                    x, y, width, height, hasAlpha, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawBitmapMesh(Bitmap bitmap, int meshWidth, int meshHeight,
                               float[] verts, int vertOffset, int[] colors,
                               int colorOffset, Paint paint) {
        Bitmap safe = softwareBitmap(bitmap);
        if (safe == null) {
            return;
        }
        try {
            super.drawBitmapMesh(safe, meshWidth, meshHeight, verts, vertOffset,
                    colors, colorOffset, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawRect(RectF rect, Paint paint) {
        try {
            super.drawRect(rect, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawRect(Rect rect, Paint paint) {
        try {
            super.drawRect(rect, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawRect(float left, float top, float right, float bottom,
                         Paint paint) {
        try {
            super.drawRect(left, top, right, bottom, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawRoundRect(RectF rect, float rx, float ry, Paint paint) {
        try {
            super.drawRoundRect(rect, rx, ry, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawRoundRect(float left, float top, float right, float bottom,
                              float rx, float ry, Paint paint) {
        try {
            super.drawRoundRect(left, top, right, bottom, rx, ry, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawDoubleRoundRect(RectF outer, float outerRx, float outerRy,
                                    RectF inner, float innerRx, float innerRy,
                                    Paint paint) {
        try {
            super.drawDoubleRoundRect(outer, outerRx, outerRy,
                    inner, innerRx, innerRy, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawDoubleRoundRect(RectF outer, float[] outerRadii,
                                    RectF inner, float[] innerRadii,
                                    Paint paint) {
        try {
            super.drawDoubleRoundRect(outer, outerRadii,
                    inner, innerRadii, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawPath(Path path, Paint paint) {
        try {
            super.drawPath(path, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawOval(RectF oval, Paint paint) {
        try {
            super.drawOval(oval, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawOval(float left, float top, float right, float bottom,
                         Paint paint) {
        try {
            super.drawOval(left, top, right, bottom, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawCircle(float cx, float cy, float radius, Paint paint) {
        try {
            super.drawCircle(cx, cy, radius, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawArc(RectF oval, float startAngle, float sweepAngle,
                        boolean useCenter, Paint paint) {
        try {
            super.drawArc(oval, startAngle, sweepAngle, useCenter, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawArc(float left, float top, float right, float bottom,
                        float startAngle, float sweepAngle, boolean useCenter,
                        Paint paint) {
        try {
            super.drawArc(left, top, right, bottom,
                    startAngle, sweepAngle, useCenter, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawPaint(Paint paint) {
        try {
            super.drawPaint(paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawLine(float startX, float startY, float stopX, float stopY,
                         Paint paint) {
        try {
            super.drawLine(startX, startY, stopX, stopY, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawLines(float[] pts, int offset, int count, Paint paint) {
        try {
            super.drawLines(pts, offset, count, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawLines(float[] pts, Paint paint) {
        try {
            super.drawLines(pts, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawPoint(float x, float y, Paint paint) {
        try {
            super.drawPoint(x, y, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawPoints(float[] pts, int offset, int count, Paint paint) {
        try {
            super.drawPoints(pts, offset, count, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawPoints(float[] pts, Paint paint) {
        try {
            super.drawPoints(pts, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawVertices(Canvas.VertexMode mode, int vertexCount,
                             float[] verts, int vertOffset,
                             float[] texs, int texOffset,
                             int[] colors, int colorOffset,
                             short[] indices, int indexOffset, int indexCount,
                             Paint paint) {
        try {
            super.drawVertices(mode, vertexCount, verts, vertOffset,
                    texs, texOffset, colors, colorOffset,
                    indices, indexOffset, indexCount, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawText(char[] text, int index, int count, float x, float y,
                         Paint paint) {
        try {
            super.drawText(text, index, count, x, y, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawText(String text, float x, float y, Paint paint) {
        try {
            super.drawText(text, x, y, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawText(String text, int start, int end, float x, float y,
                         Paint paint) {
        try {
            super.drawText(text, start, end, x, y, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawText(CharSequence text, int start, int end, float x,
                         float y, Paint paint) {
        try {
            super.drawText(text, start, end, x, y, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawTextOnPath(String text, Path path, float hOffset,
                               float vOffset, Paint paint) {
        try {
            super.drawTextOnPath(text, path, hOffset, vOffset, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawTextOnPath(char[] text, int index, int count, Path path,
                               float hOffset, float vOffset, Paint paint) {
        try {
            super.drawTextOnPath(text, index, count, path, hOffset, vOffset, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawTextRun(char[] text, int index, int count,
                            int contextIndex, int contextCount,
                            float x, float y, boolean isRtl, Paint paint) {
        try {
            super.drawTextRun(text, index, count, contextIndex, contextCount,
                    x, y, isRtl, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawTextRun(CharSequence text, int start, int end,
                            int contextStart, int contextEnd,
                            float x, float y, boolean isRtl, Paint paint) {
        try {
            super.drawTextRun(text, start, end, contextStart, contextEnd,
                    x, y, isRtl, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawPosText(char[] text, int index, int count, float[] pos,
                            Paint paint) {
        try {
            super.drawPosText(text, index, count, pos, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawPosText(String text, float[] pos, Paint paint) {
        try {
            super.drawPosText(text, pos, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawPatch(NinePatch patch, Rect rect, Paint paint) {
        try {
            super.drawPatch(patch, rect, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawPatch(NinePatch patch, RectF rect, Paint paint) {
        try {
            super.drawPatch(patch, rect, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawTextRun(MeasuredText text, int start, int end,
                            int contextStart, int contextEnd,
                            float x, float y, boolean isRtl, Paint paint) {
        try {
            super.drawTextRun(text, start, end, contextStart, contextEnd,
                    x, y, isRtl, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    @Override
    public void drawGlyphs(int[] glyphIds, int glyphIdOffset, float[] positions,
                           int positionOffset, int glyphCount, Font font,
                           Paint paint) {
        try {
            super.drawGlyphs(glyphIds, glyphIdOffset, positions,
                    positionOffset, glyphCount, font, paint);
        } catch (RuntimeException e) {
            ignoreHardwareIncompatible(e);
        }
    }

    private static void ignoreHardwareIncompatible(RuntimeException error) {
        if (error instanceof IllegalArgumentException) {
            String message = error.getMessage();
            if (message != null
                    && (message.contains("hardware")
                        || message.contains("Hardware")
                        || message.contains("Software rendering"))) {
                return;
            }
        }
        throw error;
    }

    private Bitmap softwareBitmap(Bitmap bitmap) {
        if (bitmap == null) {
            return null;
        }
        if (bitmap.getConfig() != Bitmap.Config.HARDWARE) {
            return bitmap;
        }
        CacheEntry entry = mHardwareCopies.get(bitmap);
        if (entry != null) {
            if (!entry.copy.isRecycled()) {
                entry.lastUse = ++mCacheClock;
                entry.lastFrame = mFrameGeneration;
                return entry.copy;
            }
            evictEntry(entry);
        }
        long bytes = bitmapBytes(bitmap);
        if (bytes <= 0 || bytes > MAX_SINGLE_BITMAP_BYTES
                || bytes > MAX_TOTAL_CACHE_BYTES) {
            return null;
        }
        if (!reserveCacheSpace(bytes)) {
            return null;
        }
        mCopyCount++;
        Bitmap copy = null;
        try {
            copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
        } catch (Throwable t) {
            LiquidGlassLog.logErr("os3 backdrop hardware bitmap copy failed", t);
        }
        if (copy == null || copy.isRecycled()
                || copy.getConfig() == Bitmap.Config.HARDWARE) {
            return null;
        }
        long copyBytes = bitmapBytes(copy);
        if (copyBytes <= 0 || copyBytes > MAX_SINGLE_BITMAP_BYTES
                || mCacheBytes + copyBytes > MAX_TOTAL_CACHE_BYTES) {
            copy.recycle();
            return null;
        }
        CacheEntry created = new CacheEntry(
                bitmap, copy, copyBytes, ++mCacheClock, mFrameGeneration);
        mHardwareCopies.put(bitmap, created);
        mCacheOrder.add(created);
        mCacheBytes += copyBytes;
        return copy;
    }

    private boolean reserveCacheSpace(long neededBytes) {
        for (int i = mCacheOrder.size() - 1; i >= 0; i--) {
            CacheEntry entry = mCacheOrder.get(i);
            if (entry.key.get() == null) {
                evictEntry(entry);
            }
        }
        while (!mCacheOrder.isEmpty()
                && mCacheBytes + neededBytes > MAX_TOTAL_CACHE_BYTES) {
            CacheEntry oldest = null;
            for (CacheEntry entry : mCacheOrder) {
                if (entry.lastFrame == mFrameGeneration) {
                    continue;
                }
                if (oldest == null || entry.lastUse < oldest.lastUse) {
                    oldest = entry;
                }
            }
            if (oldest == null) {
                break;
            }
            evictEntry(oldest);
        }
        return mCacheBytes + neededBytes <= MAX_TOTAL_CACHE_BYTES;
    }

    private static long bitmapBytes(Bitmap bitmap) {
        long width = bitmap.getWidth();
        long height = bitmap.getHeight();
        if (width <= 0 || height <= 0 || width > 65536L || height > 65536L) {
            return -1L;
        }
        return width * height * 4L;
    }

    private void evictEntry(CacheEntry entry) {
        mCacheOrder.remove(entry);
        mCacheBytes -= entry.bytes;
        if (mCacheBytes < 0L) {
            mCacheBytes = 0L;
        }
        Bitmap key = entry.key.get();
        if (key != null && mHardwareCopies.get(key) == entry) {
            mHardwareCopies.remove(key);
        }
        if (!entry.copy.isRecycled()) {
            entry.copy.recycle();
        }
    }

    public void clearHardwareCopies() {
        for (CacheEntry entry : mCacheOrder) {
            if (!entry.copy.isRecycled()) {
                entry.copy.recycle();
            }
        }
        mCacheOrder.clear();
        mHardwareCopies.clear();
        mCacheBytes = 0L;
        mCacheClock = 0L;
        mFrameGeneration = 0L;
        mCopyCount = 0L;
    }
}
