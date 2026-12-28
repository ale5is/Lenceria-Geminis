package com.geminis.priceeditor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.googlecode.tesseract.android.TessBaseAPI;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int PICK_IMAGE = 10, SAVE_IMAGE = 11;
    private EditorView editor;
    private String newPrice = "0";
    private final ExecutorService ocrExecutor = Executors.newSingleThreadExecutor();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 18, 16, 16);
        root.setBackgroundColor(Color.WHITE);
        TextView title = new TextView(this);
        title.setText("PriceEditor · Lencería Géminis");
        title.setTextSize(21);
        title.setTextColor(Color.rgb(55, 35, 50));
        root.addView(title);
        TextView hint = new TextView(this);
        hint.setText("Importá una imagen. Editá el precio y arrastrá el recuadro para ubicarlo. El original no se modifica.");
        hint.setTextSize(14);
        hint.setPadding(0, 8, 0, 10);
        root.addView(hint);
        editor = new EditorView();
        root.addView(editor, new LinearLayout.LayoutParams(-1, 0, 1));
        Button pick = new Button(this);
        pick.setText("Seleccionar imagen");
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, PICK_IMAGE);
        });
        root.addView(pick);
        Button ocr = new Button(this);
        ocr.setText("Leer texto de la imagen (offline)");
        ocr.setOnClickListener(v -> runOfflineOcr());
        root.addView(ocr);
        Button edit = new Button(this);
        edit.setText("Editar precio");
        edit.setOnClickListener(v -> showPriceDialog());
        root.addView(edit);
        Button save = new Button(this);
        save.setText("Exportar imagen editada");
        save.setOnClickListener(v -> {
            if (editor.bitmap == null) {
                Toast.makeText(this, "Primero seleccioná una imagen", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_TITLE, "priceeditor-editado.png");
            startActivityForResult(i, SAVE_IMAGE);
        });
        root.addView(save);
        setContentView(root);
    }

    private void runOfflineOcr() {
        if (editor.bitmap == null) {
            Toast.makeText(this, "Primero seleccioná una imagen", Toast.LENGTH_SHORT).show();
            return;
        }
        final Bitmap source = editor.bitmap;
        Toast.makeText(this, "Leyendo imagen localmente…", Toast.LENGTH_SHORT).show();
        ocrExecutor.execute(() -> {
            TessBaseAPI api = new TessBaseAPI();
            try {
                File base = new File(getFilesDir(), "tesseract");
                File data = new File(base, "tessdata");
                if (!data.exists() && !data.mkdirs()) throw new IllegalStateException("No se pudo crear tessdata");
                copyAssetIfMissing("tessdata/spa.traineddata", new File(data, "spa.traineddata"));
                copyAssetIfMissing("tessdata/eng.traineddata", new File(data, "eng.traineddata"));
                Bitmap input = source;
                int maxSide = Math.max(source.getWidth(), source.getHeight());
                if (maxSide > 1600) {
                    float scale = 1600f / maxSide;
                    input = Bitmap.createScaledBitmap(source,
                        Math.max(1, Math.round(source.getWidth() * scale)),
                        Math.max(1, Math.round(source.getHeight() * scale)), true);
                }
                if (!api.init(base.getAbsolutePath(), "spa+eng")) {
                    throw new IllegalStateException("No se pudieron cargar los modelos OCR");
                }
                api.setImage(input);
                String recognized = api.getUTF8Text();
                if (input != source) input.recycle();
                runOnUiThread(() -> {
                    TextView result = new TextView(MainActivity.this);
                    result.setText(recognized == null || recognized.trim().isEmpty()
                        ? "No se detectó texto legible." : recognized);
                    result.setTextIsSelectable(true);
                    result.setTextSize(16);
                    result.setPadding(20, 12, 20, 12);
                    new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Texto reconocido · procesamiento local")
                        .setView(result)
                        .setPositiveButton("Cerrar", null)
                        .show();
                });
            } catch (Exception ex) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                    "No se pudo leer la imagen: " + ex.getMessage(), Toast.LENGTH_LONG).show());
            } finally {
                api.recycle();
            }
        });
    }

    private void copyAssetIfMissing(String assetPath, File target) throws Exception {
        if (target.isFile() && target.length() > 0) return;
        InputStream in = getAssets().open(assetPath);
        FileOutputStream out = new FileOutputStream(target);
        byte[] buffer = new byte[8192];
        int count;
        try {
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            out.getFD().sync();
        } finally {
            in.close();
            out.close();
        }
    }

    @Override protected void onDestroy() {
        ocrExecutor.shutdownNow();
        super.onDestroy();
    }

    private void showPriceDialog() {
        if (editor.bitmap == null) {
            Toast.makeText(this, "Primero seleccioná una imagen", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(8194);
        field.setHint("Nuevo precio");
        field.setText(newPrice.equals("0") ? "" : newPrice);
        new AlertDialog.Builder(this).setTitle("Nuevo precio")
            .setView(field)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Aplicar", (d, w) -> {
                String value = field.getText().toString().trim();
                if (value.length() == 0) return;
                newPrice = value;
                editor.setPrice(value);
            }).show();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (requestCode == PICK_IMAGE) {
                InputStream in = getContentResolver().openInputStream(uri);
                Bitmap loaded = BitmapFactory.decodeStream(in);
                if (in != null) in.close();
                if (loaded == null) throw new IllegalArgumentException("Formato de imagen no compatible");
                editor.setBitmap(loaded);
            } else if (requestCode == SAVE_IMAGE && editor.bitmap != null) {
                OutputStream out = getContentResolver().openOutputStream(uri);
                if (out == null) throw new IllegalStateException("No se pudo abrir el destino");
                editor.renderExport().compress(Bitmap.CompressFormat.PNG, 100, out);
                out.close();
                Toast.makeText(this, "Imagen exportada", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo completar: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private final class EditorView extends View {
        Bitmap bitmap;
        String price = "";
        float boxX = 0.5f, boxY = 0.72f, boxW = 0.34f, boxH = 0.12f;
        final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF imageRect = new RectF();
        float downX, downY;
        boolean dragging;

        EditorView() { super(MainActivity.this); setLayerType(View.LAYER_TYPE_SOFTWARE, null); }
        void setBitmap(Bitmap b) { bitmap = b; invalidate(); }
        void setPrice(String p) { price = p; invalidate(); }

        private void calculateRect() {
            if (bitmap == null) return;
            float scale = Math.min(getWidth() / (float) bitmap.getWidth(), getHeight() / (float) bitmap.getHeight());
            float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
            float left = (getWidth() - w) / 2f, top = (getHeight() - h) / 2f;
            imageRect.set(left, top, left + w, top + h);
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            c.drawColor(Color.rgb(244, 242, 244));
            if (bitmap == null) {
                textPaint.setColor(Color.DKGRAY); textPaint.setTextSize(16);
                c.drawText("La imagen aparecerá aquí", 20, Math.max(35, getHeight()/2f), textPaint);
                return;
            }
            calculateRect();
            c.drawBitmap(bitmap, null, imageRect, imagePaint);
            if (price.length() > 0) {
                RectF r = overlayRect();
                boxPaint.setColor(Color.WHITE); boxPaint.setStyle(Paint.Style.FILL); c.drawRect(r, boxPaint);
                boxPaint.setColor(Color.rgb(180, 30, 70)); boxPaint.setStyle(Paint.Style.STROKE); boxPaint.setStrokeWidth(2); c.drawRect(r, boxPaint);
                textPaint.setColor(Color.BLACK); textPaint.setTextAlign(Paint.Align.CENTER);
                textPaint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
                textPaint.setTextSize(Math.max(12, r.height() * 0.62f));
                c.drawText(price, r.centerX(), r.centerY() - (textPaint.ascent()+textPaint.descent())/2f, textPaint);
            }
        }

        private RectF overlayRect() {
            float x = imageRect.left + boxX * imageRect.width();
            float y = imageRect.top + boxY * imageRect.height();
            return new RectF(x, y, x + boxW * imageRect.width(), y + boxH * imageRect.height());
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (bitmap == null || price.length() == 0) return false;
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                RectF r = overlayRect();
                dragging = r.contains(e.getX(), e.getY());
                downX = e.getX(); downY = e.getY();
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_MOVE && dragging) {
                boxX = clamp(boxX + (e.getX()-downX)/Math.max(1,imageRect.width()), 0, 1-boxW);
                boxY = clamp(boxY + (e.getY()-downY)/Math.max(1,imageRect.height()), 0, 1-boxH);
                downX=e.getX(); downY=e.getY(); invalidate(); return true;
            }
            if (e.getAction() == MotionEvent.ACTION_UP) { dragging=false; return true; }
            return true;
        }

        Bitmap renderExport() {
            Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, true);
            if (price.length() == 0) return copy;
            Canvas c = new Canvas(copy);
            RectF r = new RectF(boxX*copy.getWidth(), boxY*copy.getHeight(),
                (boxX+boxW)*copy.getWidth(), (boxY+boxH)*copy.getHeight());
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.WHITE); c.drawRect(r,p);
            p.setColor(Color.BLACK); p.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            p.setTextAlign(Paint.Align.CENTER); p.setTextSize(r.height()*0.62f);
            c.drawText(price,r.centerX(),r.centerY()-(p.ascent()+p.descent())/2f,p);
            return copy;
        }
        float clamp(float v,float min,float max) { return Math.max(min,Math.min(max,v)); }
    }
}
