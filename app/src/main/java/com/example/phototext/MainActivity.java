package com.example.phototext;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.OutputStream;
import java.util.*;

public class MainActivity extends Activity {
    private EditorView editor;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        editor = new EditorView(this, this::editWord);
        root.addView(editor, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout top = row(root, 0);
        addButton(top, "Open", v -> pick(1));
        addButton(top, "Undo", v -> editor.undo());
        Button cmp = addButton(top, "Hold: Compare", null);
        cmp.setOnTouchListener((v, e) -> {
            editor.compare(e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE);
            return true;
        });
        addButton(top, "⬇ Download", v -> save());
        addButton(top, "Save As", v -> {
            if (!ready()) return;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/jpeg");
            i.putExtra(Intent.EXTRA_TITLE, "edited.jpg");
            startActivityForResult(i, 3);
        });
        LinearLayout bottom = row(root, -1);
        addButton(bottom, "✓ Done", v -> editor.commit());
        addButton(bottom, "Add Text", v -> { if (ready()) textDialog(null, ""); });
        addButton(bottom, "📍 Location", v -> { if (ready()) textDialog(null, "📍 "); });
        addButton(bottom, "Logo / Photo", v -> { if (ready()) pick(2); });
        Button pen = addButton(bottom, "✍ Draw: Off", null);
        pen.setOnClickListener(v -> {
            if (!ready()) return;
            editor.commit();
            editor.drawing = !editor.drawing;
            pen.setText(editor.drawing ? "✍ Draw: On" : "✍ Draw: Off");
        });
        setContentView(root);
    }

    private LinearLayout row(LinearLayout root, int index) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        LinearLayout bar = new LinearLayout(this);
        scroll.addView(bar);
        root.addView(scroll, index == 0 ? 0 : root.getChildCount());
        return bar;
    }

    private Button addButton(LinearLayout bar, String text, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setOnClickListener(l);
        bar.addView(btn);
        return btn;
    }

    private boolean ready() {
        if (editor.getImage() == null) toast("Open a photo first");
        return editor.getImage() != null;
    }

    private void pick(int code) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        startActivityForResult(i, code);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null) return;
        try {
            if (req == 3) { write(data.getData()); return; }
            ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), data.getData());
            int max = req == 1 ? 3000 : 1000;
            Bitmap bmp = ImageDecoder.decodeBitmap(src, (d, info, s) -> {
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                float k = Math.min(1f, (float) max / Math.max(w, h));
                d.setTargetSize((int) (w * k), (int) (h * k));
            }).copy(Bitmap.Config.ARGB_8888, true);
            if (req == 1) scan(bmp);
            else editor.addSticker(bmp, editor.getImage().getWidth() / 4f / bmp.getWidth());
        } catch (Exception e) { toast("Something went wrong"); }
    }

    private void scan(Bitmap bmp) {
        editor.setImage(bmp);
        editor.setScanning(true);
        long start = SystemClock.uptimeMillis();
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            .process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener(result -> {
                List<EditorView.Word> words = new ArrayList<>();
                for (Text.TextBlock block : result.getTextBlocks())
                    for (Text.Line el : block.getLines())
                        if (el.getBoundingBox() != null)
                            words.add(new EditorView.Word(el.getBoundingBox(), el.getText()));
                long wait = Math.max(0, 1500 - (SystemClock.uptimeMillis() - start));
                editor.postDelayed(() -> {
                    if (!editor.isCurrent(bmp)) return;
                    editor.setWords(words);
                    toast(words.isEmpty() ? "No text found" : "Tap any text to edit");
                }, wait);
            })
            .addOnFailureListener(e -> { editor.setScanning(false); toast("Scan failed"); });
    }

    private void editWord(EditorView.Word word) { textDialog(word, word.text); }

    private Spinner spinner(LinearLayout box, String... items) {
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items));
        box.addView(s);
        return s;
    }

    private void textDialog(EditorView.Word word, String start) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 16, 48, 0);
        EditText input = new EditText(this);
        input.setText(start);
        input.setSelection(start.length());
        box.addView(input);
        Spinner font = spinner(box, "Sans Serif", "Serif", "Monospace");
        Spinner color = spinner(box, word == null ? "Black" : "Original color", "Black", "White", "Red", "Blue");
        CheckBox bold = new CheckBox(this);
        bold.setText("Bold");
        box.addView(bold);
        AlertDialog.Builder d = new AlertDialog.Builder(this)
            .setTitle(word == null ? "Add text" : "Edit text")
            .setView(box)
            .setPositiveButton("OK", (x, i) -> {
                Typeface[] faces = {Typeface.SANS_SERIF, Typeface.SERIF, Typeface.MONOSPACE};
                Integer[] colors = {word == null ? Color.BLACK : null, Color.BLACK, Color.WHITE, Color.RED, Color.BLUE};
                editor.putText(word, input.getText().toString(),
                    Typeface.create(faces[font.getSelectedItemPosition()], bold.isChecked() ? Typeface.BOLD : Typeface.NORMAL),
                    colors[color.getSelectedItemPosition()]);
                toast("Drag to move, pinch to resize, then ✓ Done");
            })
            .setNegativeButton("Cancel", null);
        if (word != null) d.setNeutralButton("Remove", (x, i) -> editor.putText(word, "", Typeface.DEFAULT, null));
        d.show();
    }

    private void write(Uri uri) throws Exception {
        editor.commit();
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            editor.getImage().compress(Bitmap.CompressFormat.JPEG, 95, out);
        }
        toast("Saved");
    }

    private void save() {
        if (!ready()) return;
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, "edited_" + System.currentTimeMillis() + ".jpg");
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PhotoTextEditor");
        try {
            write(getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v));
        } catch (Exception e) { toast("Save failed"); }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
