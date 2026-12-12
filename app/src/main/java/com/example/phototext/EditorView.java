package com.example.phototext;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.*;
import java.util.*;
import java.util.function.Consumer;

public class EditorView extends View {
    static class Word {
        final Rect box; final String text;
        Word(Rect box, String text) { this.box = box; this.text = text; }
    }
    private static class State {
        final Bitmap bmp; final List<Word> words;
        State(Bitmap b, List<Word> w) { bmp = b; words = w; }
    }

    private Bitmap image;
    private List<Word> words = new ArrayList<>();
    private final Deque<State> history = new ArrayDeque<>();
    private final Matrix matrix = new Matrix();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private boolean scanning, comparing, replacing;
    boolean drawing;
    private Bitmap original, sticker;
    private float sx, sy, ss = 1, lastX, lastY;
    private final ScaleGestureDetector zoom;
    private final GestureDetector gestures;

    EditorView(Context c, Consumer<Word> onTap) {
        super(c);
        zoom = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                if (sticker != null) ss *= d.getScaleFactor();
                else matrix.postScale(d.getScaleFactor(), d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                invalidate();
                return true;
            }
        });
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (sticker != null) { sx -= dx / imageScale(); sy -= dy / imageScale(); }
                else matrix.postTranslate(-dx, -dy);
                invalidate();
                return true;
            }
            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (scanning || image == null || sticker != null) return true;
                Matrix inv = new Matrix();
                matrix.invert(inv);
                float[] p = {e.getX(), e.getY()};
                inv.mapPoints(p);
                for (Word w : words)
                    if (w.box.contains((int) p[0], (int) p[1])) { onTap.accept(w); break; }
                return true;
            }
        });
    }

    Bitmap getImage() { return image; }
    boolean isCurrent(Bitmap b) { return image == b; }
    void setScanning(boolean s) { scanning = s; invalidate(); }
    void setWords(List<Word> w) { words = w; setScanning(false); }

    void setImage(Bitmap b) {
        image = b;
        words = new ArrayList<>();
        history.clear();
        original = b.copy(Bitmap.Config.ARGB_8888, false);
        sticker = null;
        fit();
    }

    private void fit() {
        if (image == null) return;
        matrix.setRectToRect(new RectF(0, 0, image.getWidth(), image.getHeight()),
            new RectF(0, 0, getWidth(), getHeight()), Matrix.ScaleToFit.CENTER);
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { fit(); }

    private float imageScale() { float[] v = new float[9]; matrix.getValues(v); return v[Matrix.MSCALE_X]; }
    void compare(boolean on) { comparing = on; invalidate(); }

    private void push() {
        history.push(new State(image.copy(Bitmap.Config.ARGB_8888, true), new ArrayList<>(words)));
        if (history.size() > 6) history.removeLast();
    }

    void addSticker(Bitmap b, float scale) {
        commit();
        sticker = b;
        ss = scale;
        replacing = false;
        sx = (image.getWidth() - b.getWidth() * scale) / 2;
        sy = (image.getHeight() - b.getHeight() * scale) / 2;
        invalidate();
    }

    private Matrix stickerMatrix() {
        Matrix m = new Matrix();
        m.setScale(ss, ss);
        m.postTranslate(sx, sy);
        return m;
    }

    void commit() {
        if (sticker == null) return;
        if (!replacing) push();
        new Canvas(image).drawBitmap(sticker, stickerMatrix(), paint);
        sticker = null;
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (drawing && image != null && !scanning) {
            Matrix inv = new Matrix();
            matrix.invert(inv);
            float[] p = {e.getX(), e.getY()};
            inv.mapPoints(p);
            if (e.getAction() == MotionEvent.ACTION_DOWN) push();
            else {
                Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
                pen.setColor(Color.BLUE);
                pen.setStrokeCap(Paint.Cap.ROUND);
                pen.setStrokeWidth(Math.max(3, image.getWidth() / 200f));
                new Canvas(image).drawLine(lastX, lastY, p[0], p[1], pen);
                invalidate();
            }
            lastX = p[0];
            lastY = p[1];
            return true;
        }
        zoom.onTouchEvent(e);
        if (!zoom.isInProgress()) gestures.onTouchEvent(e);
        return true;
    }

    void undo() {
        if (sticker != null) {
            sticker = null;
            invalidate();
            if (!replacing) return;
        }
        State s = history.poll();
        if (s == null || scanning) return;
        image = s.bmp;
        words = s.words;
        invalidate();
    }

    private static int lum(int c) { return Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c); }

    // Paper colour just outside the box: the brighter pixels of a thin band, so ink is ignored
    private int paper(int x, int from, int to) {
        List<Integer> px = new ArrayList<>();
        for (int y = from; y <= to; y++)
            px.add(image.getPixel(x, Math.max(0, Math.min(image.getHeight() - 1, y))));
        px.sort(Comparator.comparingInt(EditorView::lum));
        return px.get(px.size() * 3 / 4);
    }

    void putText(Word w, String text, Typeface face, Integer color) {
        commit();
        if (w == null) {
            if (text.trim().isEmpty()) return;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTypeface(face);
            p.setColor(color);
            p.setTextSize(Math.max(24, image.getWidth() / 20f));
            addSticker(textBitmap(text, p), 1);
            return;
        }
        push();

        Rect r = new Rect(w.box);
        int pad = Math.max(2, r.height() / 8);
        r.inset(-pad, -pad);
        if (!r.intersect(0, 0, image.getWidth(), image.getHeight())) return;

        List<Integer> inside = new ArrayList<>();
        for (int y = r.top; y < r.bottom; y += 2)
            for (int x = r.left; x < r.right; x += 2) inside.add(image.getPixel(x, y));
        inside.sort(Comparator.comparingInt(EditorView::lum));
        int ink = inside.isEmpty() ? Color.BLACK : inside.get(inside.size() / 10);

        int n = r.width();
        int[] top = new int[n], bottom = new int[n];
        for (int i = 0; i < n; i++) {
            top[i] = paper(r.left + i, r.top - pad, r.top);
            bottom[i] = paper(r.left + i, r.bottom, r.bottom + pad);
        }
        top = smooth(top, pad * 2);
        bottom = smooth(bottom, pad * 2);
        for (int i = 0; i < n; i++)
            for (int y = r.top; y < r.bottom; y++) {
                float t = (y - r.top) / (float) r.height();
                image.setPixel(r.left + i, y, Color.rgb(
                    (int) (Color.red(top[i]) * (1 - t) + Color.red(bottom[i]) * t),
                    (int) (Color.green(top[i]) * (1 - t) + Color.green(bottom[i]) * t),
                    (int) (Color.blue(top[i]) * (1 - t) + Color.blue(bottom[i]) * t)));
            }

        words.remove(w);
        if (!text.isEmpty()) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(color == null ? ink : color);
            p.setTypeface(face);
            p.setTextSize(100);
            Rect b = new Rect();
            p.getTextBounds(w.text, 0, w.text.length(), b);
            p.setTextSize(100f * w.box.height() / Math.max(1, b.height()));
            float stretch = w.box.width() / Math.max(1f, p.measureText(w.text));
            p.setTextScaleX(Math.max(0.75f, Math.min(1.3f, stretch)));
            p.getTextBounds(w.text, 0, w.text.length(), b);
            sticker = textBitmap(text, p);
            ss = 1;
            sx = w.box.left;
            sy = w.box.top - b.top + p.getFontMetrics().ascent;
            replacing = true;
        }
        invalidate();
    }

    private static Bitmap textBitmap(String text, Paint p) {
        Paint.FontMetrics f = p.getFontMetrics();
        Bitmap out = Bitmap.createBitmap((int) p.measureText(text) + 4,
            (int) (f.descent - f.ascent) + 2, Bitmap.Config.ARGB_8888);
        new Canvas(out).drawText(text, 0, -f.ascent, p);
        return out;
    }

    private static int[] smooth(int[] a, int k) {
        int[] out = new int[a.length];
        for (int i = 0; i < a.length; i++) {
            int r = 0, g = 0, b = 0, c = 0;
            for (int j = Math.max(0, i - k); j <= Math.min(a.length - 1, i + k); j++, c++) {
                r += Color.red(a[j]); g += Color.green(a[j]); b += Color.blue(a[j]);
            }
            out[i] = Color.rgb(r / c, g / c, b / c);
        }
        return out;
    }

    @Override protected void onDraw(Canvas canvas) {
        if (image == null) {
            paint.setColor(Color.LTGRAY);
            paint.setTextSize(48);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("Select a photo to start", getWidth() / 2f, getHeight() / 2f, paint);
            return;
        }
        if (comparing) { canvas.drawBitmap(original, matrix, paint); return; }
        canvas.drawBitmap(image, matrix, paint);
        if (sticker != null) {
            Matrix m = stickerMatrix();
            m.postConcat(matrix);
            canvas.drawBitmap(sticker, m, paint);
        }
        RectF r = new RectF();
        paint.setColor(0x332196F3);
        for (Word w : words) {
            r.set(w.box);
            matrix.mapRect(r);
            canvas.drawRoundRect(r, 6, 6, paint);
        }
        if (scanning) {
            r.set(0, 0, image.getWidth(), image.getHeight());
            matrix.mapRect(r);
            float t = (SystemClock.uptimeMillis() % 1600) / 1600f;
            float y = r.top + r.height() * t;
            paint.setShader(new LinearGradient(0, y - 120, 0, y, 0x0000E5FF, 0xAA00E5FF, Shader.TileMode.CLAMP));
            paint.setColor(Color.BLACK);
            canvas.drawRect(r.left, Math.max(r.top, y - 120), r.right, y, paint);
            paint.setShader(null);
            postInvalidateOnAnimation();
        }
    }
}
