package com.geminis.priceeditor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.documentfile.provider.DocumentFile;
import com.googlecode.tesseract.android.TessBaseAPI;
import com.googlecode.tesseract.android.ResultIterator;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MainActivity extends Activity {
    private static final int PICK_SOURCE_FOLDER=10, EXPORT_SHEET=12;
    private static final String PREFS="priceeditor_catalog", KEY="items";
    private Uri sourceTree, currentImageUri;
    private final ArrayList<DocumentFile> sourceImages=new ArrayList<>();
    private final ArrayList<DocumentFile> editedImages=new ArrayList<>();
    private final ArrayList<Uri> selectedEditedUris=new ArrayList<>();
    private int imageIndex=-1;
    private LinearLayout screenRoot;
    private String currentName="", currentOcr="", detectedOldPrice="", currentType="Por revisar";
    private EditorView editor;
    private TextView ocrStatus, scannedStatus;
    private final ExecutorService ocrExecutor=Executors.newSingleThreadExecutor();
    private final ArrayList<JSONObject> catalog=new ArrayList<>();
    private final HashSet<String> ocrQueued=new HashSet<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        sourceTree=readUri("source");
        loadCatalog();
        showMainMenu();
    }

    private void showMainMenu() {
        LinearLayout root=page();
        TextView title=heading("PriceEditor · Lencería Géminis");
        root.addView(title);
        TextView help=new TextView(this);
        help.setText("Abrí una carpeta de productos. Vas a recorrer las imágenes una por una, como en WhatsApp, y editar cada precio. Al finalizar podrás revisar y compartir las imágenes editadas.");
        help.setPadding(0,8,0,18); root.addView(help);
        addButton(root,"Abrir carpeta de imágenes",v->chooseFolder(PICK_SOURCE_FOLDER));
        addButton(root,"Ver carpeta editada",v->showOutputScreen());
        setContentView(root);
    }

    private LinearLayout page() {
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(14,14,14,14); root.setBackgroundColor(Color.WHITE);
        screenRoot=root; return root;
    }
    private TextView heading(String value) {
        TextView t=new TextView(this); t.setText(value); t.setTextSize(21);
        t.setTextColor(Color.rgb(55,35,50)); return t;
    }
    private void showEditorScreen() {
        LinearLayout root=page();
        LinearLayout bar=new LinearLayout(this); bar.setOrientation(LinearLayout.HORIZONTAL);
        Button back=new Button(this); back.setText("‹ Menú"); back.setOnClickListener(v->showMainMenu()); bar.addView(back);
        TextView count=new TextView(this); count.setText((imageIndex+1)+" / "+sourceImages.size());
        count.setGravity(android.view.Gravity.CENTER); count.setTextSize(18);
        bar.addView(count,new LinearLayout.LayoutParams(0,-2,1));
        root.addView(bar);
        scannedStatus=new TextView(this);
        scannedStatus.setTextSize(16);
        scannedStatus.setTextColor(Color.rgb(55,35,50));
        scannedStatus.setPadding(4,6,4,8);
        root.addView(scannedStatus);
        updateScannedStatus();
        TextView swipeHint=new TextView(this); swipeHint.setText("Deslizá ← para la siguiente imagen · → para volver");
        swipeHint.setGravity(android.view.Gravity.CENTER); swipeHint.setPadding(0,4,0,8); root.addView(swipeHint);
        if(editor==null) editor=new EditorView();
        if(editor.getParent() instanceof ViewGroup) ((ViewGroup)editor.getParent()).removeView(editor);
        root.addView(editor,new LinearLayout.LayoutParams(-1,0,1));
        TextView name=new TextView(this); name.setText(currentName); name.setGravity(android.view.Gravity.CENTER);
        name.setPadding(0,6,0,2); root.addView(name);
        ocrStatus=new TextView(this); ocrStatus.setTextSize(12); ocrStatus.setTextColor(Color.DKGRAY);
        ocrStatus.setPadding(4,2,4,6); root.addView(ocrStatus);
        LinearLayout actions=new LinearLayout(this); actions.setOrientation(LinearLayout.HORIZONTAL);
        Button type=new Button(this); type.setText("Categoría"); type.setOnClickListener(v->chooseType());
        Button price=new Button(this); price.setText("Editar precio"); price.setOnClickListener(v->showPriceDialog());
        actions.addView(type,new LinearLayout.LayoutParams(0,-2,1));
        actions.addView(price,new LinearLayout.LayoutParams(0,-2,1)); root.addView(actions);
        addButton(root,"Finalizar y revisar carpeta editada",v->showOutputScreen());
        setContentView(root);
    }

    private interface Click { void run(View v); }
    private void addButton(LinearLayout root,String label,Click click) {
        Button b=new Button(this); b.setText(label); b.setOnClickListener(v->click.run(v)); root.addView(b);
    }
    private void chooseFolder(int request) {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i,request);
    }
    private Uri readUri(String key) {
        String s=getSharedPreferences(PREFS,0).getString(key,null);
        return s==null?null:Uri.parse(s);
    }
    private void persistUri(String key,Uri uri) {
        getSharedPreferences(PREFS,0).edit().putString(key,uri.toString()).apply();
    }
    private void loadCatalog() {
        catalog.clear();
        try {
            JSONArray a=new JSONArray(getSharedPreferences(PREFS,0).getString(KEY,"[]"));
            for(int i=0;i<a.length();i++) catalog.add(a.getJSONObject(i));
        } catch(Exception ignored) {}
    }
    private void saveCatalog() {
        JSONArray a=new JSONArray(); for(JSONObject o:catalog) a.put(o);
        if(!getSharedPreferences(PREFS,0).edit().putString(KEY,a.toString()).commit())
            throw new IllegalStateException("No se pudo confirmar el catálogo local");
    }
    private DocumentFile folder(Uri tree) { return tree==null?null:DocumentFile.fromTreeUri(this,tree); }

    private void showFolderImages() {
        DocumentFile dir=folder(sourceTree);
        if(dir==null || !dir.isDirectory()) { chooseFolder(PICK_SOURCE_FOLDER); return; }
        sourceImages.clear(); collectImages(dir,sourceImages);
        if(sourceImages.isEmpty()) { toast("No encontré imágenes en esa carpeta"); return; }
        imageIndex=0;
        openImageAt(imageIndex);
        enqueueFolderPreanalysis(1);
    }

    private void openImageAt(int index) {
        if(index<0||index>=sourceImages.size()) return;
        imageIndex=index;
        DocumentFile file=sourceImages.get(index);
        if(!openImage(file.getUri(),file.getName())) return;
        showEditorScreen();
        JSONObject cached=findByOriginal(currentImageUri.toString());
        if(cached!=null&&cached.optBoolean("priceBoxDetected",false)) {
            editor.setDetectedPriceBox((float)cached.optDouble("priceBoxLeft",0), (float)cached.optDouble("priceBoxTop",0),
                (float)cached.optDouble("priceBoxRight",0), (float)cached.optDouble("priceBoxBottom",0));
        } else editor.clearDetectedPriceBox();
        if(cached==null||cached.optInt("priceDetectorVersion",0)<10||!cached.optBoolean("priceBoxDetected",false)) runOfflineOcr();
        else updateOcrStatus("Precio localizado automáticamente · $"+detectedOldPrice);
    }

    private void moveImage(int delta) {
        int next=imageIndex+delta;
        if(next<0||next>=sourceImages.size()) {
            toast(next<0?"Ya estás en la primera imagen":"Llegaste a la última imagen");
            return;
        }
        openImageAt(next);
    }

    private void showOutputScreen() {
        DocumentFile dir=folder(sourceTree);
        editedImages.clear();
        if(dir!=null&&dir.isDirectory()) collectDailyEditedImages(dir,editedImages);
        LinearLayout root=page();
        LinearLayout top=new LinearLayout(this); top.setOrientation(LinearLayout.HORIZONTAL);
        Button back=new Button(this); back.setText("‹ Menú"); back.setOnClickListener(v->showMainMenu()); top.addView(back);
        TextView title=heading("Carpeta editada"); title.setTextSize(20);
        top.addView(title,new LinearLayout.LayoutParams(0,-2,1)); root.addView(top);
        TextView info=new TextView(this);
        info.setText(editedImages.size()+" imágenes editadas · Tocá una para previsualizarla y marcá las que quieras compartir.");
        info.setPadding(0,8,0,8); root.addView(info);
        ScrollView scroll=new ScrollView(this);
        LinearLayout list=new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        selectedEditedUris.clear();
        if(editedImages.isEmpty()) {
            TextView empty=new TextView(this); empty.setText("Todavía no hay imágenes editadas. Volvé al menú y abrí una carpeta para comenzar.");
            empty.setPadding(12,20,12,20); list.addView(empty);
        }
        for(int i=0;i<editedImages.size();i++) {
            final DocumentFile file=editedImages.get(i);
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(4,8,4,8);
            ImageView thumb=new ImageView(this); thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            try { thumb.setImageBitmap(decodePreview(file.getUri(),240)); } catch(Exception ignored) {}
            row.addView(thumb,new LinearLayout.LayoutParams(92,112));
            LinearLayout details=new LinearLayout(this); details.setOrientation(LinearLayout.VERTICAL);
            TextView filename=new TextView(this); filename.setText(file.getName()); filename.setTextSize(14);
            details.addView(filename);
            android.widget.CheckBox check=new android.widget.CheckBox(this); check.setText("Seleccionar para compartir");
            check.setOnCheckedChangeListener((button,checked)->{
                Uri u=file.getUri();
                if(checked) { if(!selectedEditedUris.contains(u)) selectedEditedUris.add(u); }
                else selectedEditedUris.remove(u);
            });
            details.addView(check);
            Button preview=new Button(this); preview.setText("Ver imagen");
            preview.setOnClickListener(v->previewEdited(file));
            details.addView(preview);
            row.addView(details,new LinearLayout.LayoutParams(0,-2,1));
            list.addView(row);
            View divider=new View(this); divider.setBackgroundColor(Color.LTGRAY);
            list.addView(divider,new LinearLayout.LayoutParams(-1,1));
        }
        scroll.addView(list); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        addButton(root,"Compartir seleccionadas ("+editedImages.size()+")",v->shareImageUris(new ArrayList<>(selectedEditedUris)));
        addButton(root,"Compartir todas las imágenes",v->{
            ArrayList<Uri> all=new ArrayList<>(); for(DocumentFile file:editedImages) all.add(file.getUri());
            shareImageUris(all);
        });
        addButton(root,"Ver Excel · exportar y abrir planilla",v->exportSheet());
        setContentView(root);
    }

    private Bitmap decodePreview(Uri uri,int maxSide) throws Exception {
        android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        InputStream first=getContentResolver().openInputStream(uri);
        if(first==null)return null;
        try { BitmapFactory.decodeStream(first,null,bounds); } finally { first.close(); }
        int sample=1;
        while(Math.max(bounds.outWidth/sample,bounds.outHeight/sample)>maxSide) sample*=2;
        android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options(); opts.inSampleSize=sample;
        InputStream second=getContentResolver().openInputStream(uri);
        if(second==null)return null;
        try { return BitmapFactory.decodeStream(second,null,opts); } finally { second.close(); }
    }

    private void previewEdited(DocumentFile file) {
        try {
            Bitmap b=decodePreview(file.getUri(),1200);
            ImageView image=new ImageView(this); image.setAdjustViewBounds(true); image.setImageBitmap(b);
            new AlertDialog.Builder(this).setTitle(file.getName()).setView(image).setPositiveButton("Cerrar",null).show();
        } catch(Exception e) { toast("No se pudo abrir la previsualización"); }
    }

    private void collectImages(DocumentFile directory,ArrayList<DocumentFile> result) {
        for(DocumentFile child:directory.listFiles()) {
            String name=child.getName()==null?"":child.getName();
            if(child.isDirectory()) {
                if(!name.startsWith("Imagenes editadas - ")) collectImages(child,result);
            } else if(child.isFile()&&!name.contains(".pending.")
                &&child.getType()!=null&&child.getType().startsWith("image/")) result.add(child);
        }
    }
    private boolean openImage(Uri uri,String name) {
        try {
            Bitmap b=decode(uri);
            if(b==null) throw new IllegalStateException("No se pudo leer la imagen");
            currentImageUri=uri; currentName=name==null?"articulo":name;
            currentOcr=""; detectedOldPrice=""; currentType="Por revisar";
            if(editor==null) editor=new EditorView();
            editor.setBitmap(b); editor.setPrice("");
            JSONObject existing=findByOriginal(uri.toString());
            if(existing!=null) {
                currentOcr=existing.optString("ocr","");
                detectedOldPrice=existing.optString("originalPrice","");
                currentType=existing.optString("type","Por revisar");
                editor.setPrice(existing.optString("currentPrice",""));
            }
            return true;
        } catch(Exception e) { toast("Error al abrir: "+e.getMessage()); return false; }
    }
    private Bitmap decode(Uri uri) throws Exception {
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        InputStream first=getContentResolver().openInputStream(uri);
        if(first==null) return null;
        try { BitmapFactory.decodeStream(first,null,bounds); } finally { first.close(); }
        if(bounds.outWidth<=0||bounds.outHeight<=0) return null;
        // Keep editing memory bounded on Android 5 devices with 1 GB RAM.
        int sample=1, maxSide=2800;
        while(Math.max(bounds.outWidth/sample,bounds.outHeight/sample)>maxSide) sample*=2;
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inSampleSize=sample;
        options.inPreferredConfig=Bitmap.Config.ARGB_8888;
        InputStream second=getContentResolver().openInputStream(uri);
        if(second==null) return null;
        try { return BitmapFactory.decodeStream(second,null,options); } finally { second.close(); }
    }
    private JSONObject findByOriginal(String uri) {
        for(JSONObject o:catalog) if(uri.equals(o.optString("originalUri"))) return o;
        return null;
    }

    private void updateOcrStatus(String value) {
        if(ocrStatus!=null) ocrStatus.setText(value);
    }

    // Count only source images for which OCR confirmed a currency price.
    private void updateScannedStatus() {
        if(scannedStatus==null) return;
        int scanned=0;
        for(DocumentFile file:sourceImages) {
            JSONObject item=findByOriginal(file.getUri().toString());
            if(item!=null&&item.optInt("priceDetectorVersion",0)>=10&&item.optBoolean("priceBoxDetected",false)
                &&!item.optString("originalPrice","").trim().isEmpty()) scanned++;
        }
        scannedStatus.setText("Precios escaneados: "+scanned+" de "+sourceImages.size());
    }

    private void runOfflineOcr() {
        if(editor==null||editor.bitmap==null||currentImageUri==null) { toast("Primero abrí una imagen"); return; }
        final Uri uri=currentImageUri;
        final String name=currentName;
        synchronized(ocrQueued) { if(ocrQueued.contains(uri.toString())) { updateOcrStatus("Análisis en cola; se procesará automáticamente…"); return; } }
        final Bitmap displayed=editor.bitmap;
        final int max=Math.max(displayed.getWidth(),displayed.getHeight());
        final float scale=max>1800?1800f/max:1f;
        final Bitmap source=scale<1f
            ? Bitmap.createScaledBitmap(displayed,Math.max(1,Math.round(displayed.getWidth()*scale)),
                Math.max(1,Math.round(displayed.getHeight()*scale)),true)
            : displayed.copy(Bitmap.Config.ARGB_8888,false);
        updateOcrStatus("Analizando esta imagen…");
        synchronized(ocrQueued) { if(!ocrQueued.add(uri.toString())) { if(ocrStatus!=null) updateOcrStatus("Análisis en cola; se procesará automáticamente…"); return; } }
        ocrExecutor.execute(()->{
            int attempt=0;
            boolean found=false;
            while(!found&&!isFinishing()) {
                Bitmap copy=null;
                try {
                    int width=source.getWidth(),height=source.getHeight();
                    copy=source.copy(Bitmap.Config.ARGB_8888,false);
                    found=performOfflineOcr(uri,name,copy,attempt++);
                    copy=null;
                } catch(Exception e) {
                    android.util.Log.w("PriceEditorOCR","Reintento manual",e);
                } finally {
                    if(copy!=null&&!copy.isRecycled()) copy.recycle();
                }
                if(!found) try { Thread.sleep(Math.min(5000,700L+attempt*300L)); }
                    catch(InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
            if(!source.isRecycled()) source.recycle();
            synchronized(ocrQueued) { ocrQueued.remove(uri.toString()); }
        });
    }

    // One serial worker handles current and upcoming images, keeping RAM bounded.
    // Process strictly in folder order, ten images per batch. Only one OCR worker is active.
    // Strict folder order. Work is divided into internal groups of ten; progress is not shown.
    // A photo is not skipped until a currency price is actually recognized.
    private void enqueueFolderPreanalysis(final int firstIndex) {
        if(firstIndex>=sourceImages.size()) return;
        final int batchEnd=Math.min(sourceImages.size(),firstIndex+10);
        ocrExecutor.execute(()->{
            for(int i=firstIndex;i<batchEnd;i++) {
                DocumentFile file=sourceImages.get(i);
                Uri uri=file.getUri();
                String name=file.getName()==null?"articulo":file.getName();
                JSONObject cached=findByOriginal(uri.toString());
                if(cached!=null&&cached.optInt("priceDetectorVersion",0)>=10&&cached.optBoolean("priceBoxDetected",false)
                    &&!cached.optString("originalPrice","").isEmpty()) continue;
                synchronized(ocrQueued) { if(!ocrQueued.add(uri.toString())) continue; }
                try {
                    int attempt=0;
                    boolean found=false;
                    while(!found&&!isFinishing()) {
                        Bitmap bitmap=null;
                        try {
                            bitmap=decode(uri);
                            if(bitmap==null) throw new IllegalStateException("No se pudo leer imagen");
                            int max=Math.max(bitmap.getWidth(),bitmap.getHeight());
                            float scale=max>1800?1800f/max:1f;
                            Bitmap input=scale<1f
                                ? Bitmap.createScaledBitmap(bitmap,Math.max(1,Math.round(bitmap.getWidth()*scale)),
                                    Math.max(1,Math.round(bitmap.getHeight()*scale)),true)
                                : bitmap.copy(Bitmap.Config.ARGB_8888,false);
                            found=performOfflineOcr(uri,name,input,attempt++);
                        } catch(Exception e) {
                            android.util.Log.w("PriceEditorOCR","Reintento "+attempt+" para "+name,e);
                        } finally {
                            if(bitmap!=null&&!bitmap.isRecycled()) bitmap.recycle();
                        }
                        if(!found) {
                            try { Thread.sleep(Math.min(5000,700L+attempt*300L)); }
                            catch(InterruptedException e) { Thread.currentThread().interrupt(); break; }
                        }
                    }
                } finally {
                    synchronized(ocrQueued) { ocrQueued.remove(uri.toString()); }
                }
            }
            if(batchEnd<sourceImages.size()&&!isFinishing()) enqueueFolderPreanalysis(batchEnd);
        });
    }

    private boolean performOfflineOcr(final Uri ocrUri,final String ocrName,final Bitmap source,final int attempt) {
        TessBaseAPI api=new TessBaseAPI();
        try {
            File base=new File(getFilesDir(),"tesseract"), data=new File(base,"tessdata");
                if(!data.exists()&&!data.mkdirs()) throw new IllegalStateException("No se pudo crear tessdata");
                copyAssetIfMissing("tessdata/spa.traineddata",new File(data,"spa.traineddata"));
                copyAssetIfMissing("tessdata/eng.traineddata",new File(data,"eng.traineddata"));
                if(!api.init(base.getAbsolutePath(),"spa+eng")) throw new IllegalStateException("No se pudieron cargar modelos OCR");
                api.setVariable("preserve_interword_spaces","1");

                // Product description OCR: one pass over the full image.
                api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT);
                api.setImage(source);
                String recognized=api.getUTF8Text();
                if(recognized==null) recognized="";

                // Price recognition is driven by the currency sign ($), not by arbitrary numbers.
                // Search compact corner badges only; the full-image pass above is for product text.
                int w=source.getWidth(), h=source.getHeight();
                int cropW=Math.max(1,Math.round(w*((attempt%3)==0?0.32f:(attempt%3)==1?0.42f:0.52f)));
                int cropH=Math.max(1,Math.round(h*((attempt%3)==0?0.16f:(attempt%3)==1?0.22f:0.28f)));
                int[][] priceCorners={
                    {0,Math.max(0,h-cropH)},
                    {Math.max(0,w-cropW),Math.max(0,h-cropH)},
                    {0,0},
                    {Math.max(0,w-cropW),0}
                };
                StringBuilder priceTexts=new StringBuilder();
                String price="";
                float[] priceBox=null;
                api.setVariable("tessedit_char_whitelist","$0123456789.,");
                for(int[] corner:priceCorners) {
                    Bitmap tile=null, enlarged=null, contrast=null;
                    try {
                        tile=Bitmap.createBitmap(source,corner[0],corner[1],
                            Math.min(cropW,w-corner[0]),Math.min(cropH,h-corner[1]));
                        float factor=Math.min(3.0f,1200f/Math.max(tile.getWidth(),tile.getHeight()));
                        if(factor>1.05f) enlarged=Bitmap.createScaledBitmap(tile,
                            Math.max(1,Math.round(tile.getWidth()*factor)),
                            Math.max(1,Math.round(tile.getHeight()*factor)),true);
                        Bitmap input=enlarged==null?tile:enlarged;

                        // First pass keeps the original label colors.
                        api.setPageSegMode((attempt%3)==0?TessBaseAPI.PageSegMode.PSM_SINGLE_LINE:
                            (attempt%3)==1?TessBaseAPI.PageSegMode.PSM_SINGLE_WORD:TessBaseAPI.PageSegMode.PSM_AUTO);
                        api.setImage(input);
                        String raw=api.getUTF8Text();
                        if(raw!=null&&!raw.trim().isEmpty()) priceTexts.append('\n').append(raw);
                        price=guessCurrencyPrice(raw);
                        if(!price.isEmpty()) priceBox=findPriceBounds(api,price,input,corner[0],corner[1],input.getWidth()/(float)tile.getWidth(),w,h);
                        if(price.isEmpty()) {
                            // Second pass normalizes contrast only inside this small candidate crop.
                            contrast=makeOcrContrast(input);
                            api.setPageSegMode((attempt%2)==0?TessBaseAPI.PageSegMode.PSM_SINGLE_LINE:TessBaseAPI.PageSegMode.PSM_AUTO);
                            api.setImage(contrast);
                            String enhanced=api.getUTF8Text();
                            if(enhanced!=null&&!enhanced.trim().isEmpty()) priceTexts.append('\n').append(enhanced);
                            price=guessCurrencyPrice(enhanced);
                            if(!price.isEmpty()) priceBox=findPriceBounds(api,price,contrast,corner[0],corner[1],contrast.getWidth()/(float)tile.getWidth(),w,h);
                        }
                        if(!price.isEmpty()&&priceBox==null) price="";
                    } finally {
                        if(contrast!=null&&!contrast.isRecycled()) contrast.recycle();
                        if(enlarged!=null&&!enlarged.isRecycled()) enlarged.recycle();
                        if(tile!=null&&!tile.isRecycled()) tile.recycle();
                    }
                    if(!price.isEmpty()) break;
                }
                api.setVariable("tessedit_char_whitelist","");
                // If no currency marker was recognized, do not guess from product codes,
                // sizes or other numbers in the product description.
                // Retain price-label OCR text in the catalog alongside product text.
                recognized=mergeOcrText(recognized,priceTexts.toString());
                final String finalRecognized=recognized;
                final String finalPrice=price;
                final float[] finalPriceBox=priceBox;
                runOnUiThread(()->{
                    JSONObject item=findByOriginal(ocrUri.toString());
                    try {
                        if(item==null) {
                            item=new JSONObject();
                            item.put("id",System.currentTimeMillis());
                            item.put("number",nextNumber());
                            item.put("name",ocrName);
                            item.put("originalUri",ocrUri.toString());
                            item.put("type","Por revisar");
                            catalog.add(item);
                        }
                        item.put("ocr",finalRecognized);
                        item.put("priceDetectorVersion",10);
                        if(!finalPrice.isEmpty()&&finalPriceBox!=null) {
                            item.put("originalPrice",finalPrice); item.put("priceBoxDetected",true);
                            item.put("priceBoxLeft",finalPriceBox[0]); item.put("priceBoxTop",finalPriceBox[1]);
                            item.put("priceBoxRight",finalPriceBox[2]); item.put("priceBoxBottom",finalPriceBox[3]);
                        } else { item.put("originalPrice",""); item.put("priceBoxDetected",false); }
                        saveCatalog();
                    } catch(Exception ignored) {}
                    updateScannedStatus();
                    if(ocrUri.equals(currentImageUri)) {
                        currentOcr=finalRecognized;
                        JSONObject saved=findByOriginal(ocrUri.toString());
                        detectedOldPrice=saved==null?finalPrice:saved.optString("originalPrice",finalPrice);
                        if(finalPriceBox!=null) editor.setDetectedPriceBox(finalPriceBox[0],finalPriceBox[1],finalPriceBox[2],finalPriceBox[3]);
                        else editor.clearDetectedPriceBox();
                        if(!detectedOldPrice.isEmpty()&&finalPriceBox!=null) updateOcrStatus("Precio localizado · $"+detectedOldPrice);
                        else updateOcrStatus("No se pudo ubicar el precio con precisión. No se habilitó el tapado automático.");
                    }
                });
            return !finalPrice.isEmpty();
        } catch(Exception e) {
            android.util.Log.w("PriceEditorOCR","OCR error",e);
            return false;
        } finally { api.recycle(); if(source!=null&&!source.isRecycled()) source.recycle(); }
    }


    // Obtiene el rectángulo del importe reconocido y lo convierte a coordenadas normalizadas.
    private float[] findPriceBounds(TessBaseAPI api,String expectedPrice,Bitmap input,
                                    int cropX,int cropY,float scale,int fullWidth,int fullHeight) {
        ResultIterator iterator=null;
        Rect amount=null, currency=null;
        float bestConfidence=24f;
        try {
            iterator=api.getResultIterator();
            if(iterator==null) return null;
            final int level=TessBaseAPI.PageIteratorLevel.RIL_WORD;
            iterator.begin();
            do {
                String word=iterator.getUTF8Text(level);
                Rect bounds=iterator.getBoundingRect(level);
                float confidence=iterator.confidence(level);
                if(word==null||bounds==null||bounds.isEmpty()) continue;
                String token=digitsOnly(word);
                if(!token.isEmpty()&&token.equals(expectedPrice)&&confidence>bestConfidence) {
                    amount=new Rect(bounds); bestConfidence=confidence;
                }
            } while(iterator.next(level));
            if(amount==null) return null;
            iterator.begin();
            do {
                String word=iterator.getUTF8Text(level);
                Rect bounds=iterator.getBoundingRect(level);
                if(word==null||bounds==null||bounds.isEmpty()||!word.trim().equals("$")) continue;
                int overlap=Math.min(amount.bottom,bounds.bottom)-Math.max(amount.top,bounds.top);
                int gap=amount.left-bounds.right;
                if(overlap>Math.min(amount.height(),bounds.height())*0.45f
                    &&gap>=-Math.max(2,amount.height()/3)&&gap<=amount.height()*1.8f) {
                    currency=new Rect(bounds); break;
                }
            } while(iterator.next(level));
        } catch(Exception e) {
            android.util.Log.w("PriceEditorOCR","No se pudo recuperar el rectángulo del precio",e);
            return null;
        } finally { if(iterator!=null) iterator.delete(); }
        Rect union=new Rect(amount);
        if(currency!=null) union.union(currency);
        float padY=Math.max(2f,union.height()*0.20f);
        float padX=Math.max(2f,union.height()*(currency==null?0.55f:0.28f));
        float divisor=Math.max(0.01f,scale);
        float left=Math.max(0f,cropX+(union.left-padX)/divisor);
        float top=Math.max(0f,cropY+(union.top-padY)/divisor);
        float right=Math.min(fullWidth,cropX+(union.right+padX)/divisor);
        float bottom=Math.min(fullHeight,cropY+(union.bottom+padY)/divisor);
        if(right<=left||bottom<=top) return null;
        return new float[]{left/fullWidth,top/fullHeight,right/fullWidth,bottom/fullHeight};
    }

    private Bitmap makeOcrContrast(Bitmap input) {
        int width=input.getWidth(), height=input.getHeight();
        int count=width*height;
        int[] pixels=new int[count];
        input.getPixels(pixels,0,width,0,0,width,height);
        int[] histogram=new int[256];
        int[] gray=new int[count];
        for(int i=0;i<count;i++) {
            int c=pixels[i];
            int value=(Color.red(c)*299+Color.green(c)*587+Color.blue(c)*114)/1000;
            gray[i]=value;
            histogram[value]++;
        }
        long total=0;
        for(int i=0;i<256;i++) total+=(long)i*histogram[i];
        long sum=0;
        int threshold=127;
        double best=-1;
        int backgroundBright=0;
        for(int i=0;i<256;i++) {
            backgroundBright+=histogram[i];
            if(backgroundBright==0) continue;
            int backgroundDark=count-backgroundBright;
            if(backgroundDark==0) break;
            sum+=(long)i*histogram[i];
            double meanA=sum/(double)backgroundBright;
            double meanB=(total-sum)/(double)backgroundDark;
            double variance=(double)backgroundBright*backgroundDark*(meanA-meanB)*(meanA-meanB);
            if(variance>best) { best=variance; threshold=i; }
        }
        boolean brightBackground=false;
        int below=0;
        for(int i=0;i<threshold;i++) below+=histogram[i];
        brightBackground=below<count/2;
        for(int i=0;i<count;i++) {
            boolean bright=gray[i]>=threshold;
            int v=(bright==brightBackground)?255:0;
            pixels[i]=Color.rgb(v,v,v);
        }
        Bitmap output=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        output.setPixels(pixels,0,width,0,0,width,height);
        return output;
    }

    private String mergeOcrText(String first,String second) {
        java.util.LinkedHashMap<String,String> lines=new java.util.LinkedHashMap<>();
        String combined=(first==null?"":first)+"\n"+(second==null?"":second);
        for(String line:combined.split("\\r?\\n")) {
            String clean=line.trim();
            if(!clean.isEmpty()) lines.put(clean.toLowerCase(Locale.ROOT),clean);
        }
        StringBuilder out=new StringBuilder();
        for(String line:lines.values()) {
            if(out.length()>0) out.append('\n');
            out.append(line);
        }
        return out.toString();
    }

    private String guessCurrencyPrice(String text) {
        if(text==null||text.isEmpty()) return "";
        // Require the currency marker. OCR is constrained to the marker and amount.
        Pattern p=Pattern.compile("\\$\\s*([0-9]{1,3}(?:[.,][0-9]{3})+|[0-9]{4,9})(?![0-9])");
        Matcher m=p.matcher(text);
        while(m.find()) {
            String digits=m.group(1).replaceAll("[^0-9]","");
            if(digits.length()<4||digits.length()>9) continue;
            try {
                long amount=Long.parseLong(digits);
                if(amount>=1000L&&amount<=999999999L) return digits;
            } catch(Exception ignored) {}
        }
        return "";
    }

    private String guessPrice(String text) {
        if(text==null||text.trim().isEmpty()) return "";
        Pattern number=Pattern.compile("(?i)(?:\\$\\s*)?([0-9]{1,3}(?:[., ][0-9]{3})+|[0-9]{4,9})(?:\\s*(?:ARS|PESOS?))?");
        Pattern excluded=Pattern.compile("(?i)\\b(talle|té|size|cod(?:igo)?|sku|ref(?:erencia)?|art(?:iculo)?|modelo|model|medida|cm|mm|composici[oó]n|algod[oó]n|elastano|poliester|nylon|licra|whatsapp|tel[eé]fono)\\b|%");
        Pattern priceContext=Pattern.compile("(?i)(precio|oferta|promo(?:ci[oó]n)?|ahora|antes|contado|transferencia|valor|sale|únicamente|lleva)");
        Pattern currency=Pattern.compile("(?i)\\$|\\bARS\\b|PESOS?");
        String best="";
        int bestScore=Integer.MIN_VALUE;
        int candidateCount=0;
        java.util.HashSet<String> seen=new java.util.HashSet<>();
        String[] lines=text.split("\\r?\\n");
        for(int lineIndex=0;lineIndex<lines.length;lineIndex++) {
            String line=lines[lineIndex];
            String signalContext=(lineIndex>0?lines[lineIndex-1]+" ":"")+line+
                (lineIndex+1<lines.length?" "+lines[lineIndex+1]:"");
            Matcher m=number.matcher(line);
            while(m.find()) {
                String raw=m.group();
                String digits=raw.replaceAll("[^0-9]","");
                if(digits.length()<4||digits.length()>9||!seen.add(digits)) continue;
                long amount;
                try { amount=Long.parseLong(digits); } catch(Exception ignored) { continue; }
                if(amount<1000L||amount>999999999L) continue;
                candidateCount++;
                int from=Math.max(0,m.start()-28), to=Math.min(line.length(),m.end()+28);
                String candidateContext=line.substring(from,to);
                int score=0;
                if(currency.matcher(raw).find()) score+=9;
                if(currency.matcher(signalContext).find()) score+=6;
                if(priceContext.matcher(signalContext).find()) score+=8;
                if(raw.matches(".*[., ][0-9]{3}.*")) score+=3;
                if(line.trim().equals(raw.trim())) score+=2;
                if(excluded.matcher(candidateContext).find()) score-=18;
                if(candidateContext.matches(".*[0-9]{2}[/.-][0-9]{2}[/.-][0-9]{2,4}.*")) score-=10;
                if(digits.length()>=7) score-=1;
                if(score>bestScore) { bestScore=score; best=digits; }
            }
        }
        if(candidateCount==1&&bestScore>=0) return best;
        return bestScore>=8?best:"";
    }
    private void copyAssetIfMissing(String asset,File target) throws Exception {
        if(target.isFile()&&target.length()>0)return;
        InputStream in=getAssets().open(asset); FileOutputStream out=new FileOutputStream(target);
        byte[] buf=new byte[8192]; int n;
        try { while((n=in.read(buf))!=-1)out.write(buf,0,n); out.getFD().sync(); }
        finally { in.close(); out.close(); }
    }

    private void chooseType() {
        if(currentImageUri==null) { toast("Primero abrí un artículo"); return; }
        String[] types={"Conjuntos","Corpiños / sujetadores","Bombachas","Tangas","Bodys","Corsets","Pijamas","Camisones","Medias","Ligas","Fajas / modeladoras","Otra lencería","Por revisar"};
        new AlertDialog.Builder(this).setTitle("Tipo de artículo (clasificación visual pendiente)")
            .setSingleChoiceItems(types,java.util.Arrays.asList(types).indexOf(currentType),(d,which)->{
                currentType=types[which];
                try {
                    JSONObject item=findByOriginal(currentImageUri.toString());
                    if(item==null) { item=new JSONObject(); item.put("id",System.currentTimeMillis()); item.put("number",nextNumber()); item.put("name",currentName); item.put("originalUri",currentImageUri.toString()); catalog.add(item); }
                    item.put("type",currentType); item.put("ocr",currentOcr);
                    saveCatalog(); d.dismiss(); toast("Tipo guardado: "+currentType);
                } catch(Exception e) { toast("No se pudo guardar el tipo"); }
            }).setNegativeButton("Cancelar",null).show();
    }

    private void showPriceDialog() {
        if(editor.bitmap==null||currentImageUri==null) { toast("Primero abrí un artículo"); return; }
        if(!editor.hasDetectedPriceBox) { toast("Primero hay que localizar automáticamente el precio. Esperá a que termine el OCR."); runOfflineOcr(); return; }
        JSONObject old=findByOriginal(currentImageUri.toString());
        String original=old==null?detectedOldPrice:old.optString("originalPrice",detectedOldPrice);
        String latest=old==null?"":old.optString("currentPrice","");
        LinearLayout box=new LinearLayout(this); box.setPadding(20,8,20,4); box.setOrientation(LinearLayout.VERTICAL);
        TextView preview=new TextView(this);
        preview.setText("Precio anterior (OCR; confirmar): "+(original.isEmpty()?"No detectado":original)
            +"\nÚltimo precio editado: "+(latest.isEmpty()?"Todavía no editado":latest)
            +"\nLos aumentos se calculan sobre el precio escrito abajo.");
        box.addView(preview);
        EditText field=new EditText(this); field.setSingleLine(true); field.setInputType(8194);
        field.setHint("Precio actual en pesos"); field.setText(latest.isEmpty()?digitsOnly(original):latest); box.addView(field);
        LinearLayout quick=new LinearLayout(this); quick.setOrientation(LinearLayout.HORIZONTAL);
        Button plus5=new Button(this); plus5.setText("+5"); quick.addView(plus5,new LinearLayout.LayoutParams(0,-2,1));
        Button plus10=new Button(this); plus10.setText("+10"); quick.addView(plus10,new LinearLayout.LayoutParams(0,-2,1));
        Button plus15=new Button(this); plus15.setText("+15"); quick.addView(plus15,new LinearLayout.LayoutParams(0,-2,1));
        box.addView(quick);
        Button manual=new Button(this); manual.setText("Manual · sumar miles"); box.addView(manual);
        TextView hint=new TextView(this); hint.setText("+5 = $5.000 · +10 = $10.000 · +15 = $15.000. En Manual, escribir 20 suma $20.000.");
        box.addView(hint);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Editar precio")
            .setView(box).setNegativeButton("Cancelar",null)
            .setPositiveButton("Guardar edición",null).create();
        View.OnClickListener add5=v->increasePrice(field,5000L);
        plus5.setOnClickListener(add5);
        plus10.setOnClickListener(v->increasePrice(field,10000L));
        plus15.setOnClickListener(v->increasePrice(field,15000L));
        manual.setOnClickListener(v->{
            EditText amount=new EditText(this); amount.setSingleLine(true); amount.setInputType(8194);
            amount.setHint("Cantidad en miles (ej.: 20 = $20.000)");
            new AlertDialog.Builder(this).setTitle("Aumento manual").setView(amount)
                .setNegativeButton("Cancelar",null).setPositiveButton("Sumar",(md,mw)->{
                    String raw=amount.getText().toString().trim().replaceAll("[^0-9]","");
                    if(raw.isEmpty()) { toast("Ingresá cuántos miles querés sumar"); return; }
                    try { increasePrice(field,Math.multiplyExact(Long.parseLong(raw),1000L)); }
                    catch(Exception ex) { toast("El aumento ingresado es demasiado grande"); }
                }).show();
        });
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w->{
            String value=field.getText().toString().trim();
            if(value.isEmpty()) { toast("Ingresá un precio"); return; }
            saveEditedPrice(value,original); dialog.dismiss();
        }));
        dialog.show();
    }
    private String digitsOnly(String value) {
        return value==null?"":value.replaceAll("[^0-9]","");
    }
    private long parsePrice(String value) {
        String digits=digitsOnly(value);
        if(digits.isEmpty()) return 0L;
        return Long.parseLong(digits);
    }
    private String formatPrice(long value) {
        java.text.NumberFormat f=java.text.NumberFormat.getIntegerInstance(new Locale("es","AR"));
        return "$ "+f.format(value);
    }
    private void increasePrice(EditText field,long amount) {
        try {
            long current=parsePrice(field.getText().toString());
            if(current<=0) { toast("Primero ingresá el precio actual"); return; }
            long result=Math.addExact(current,amount);
            field.setText(formatPrice(result));
            field.setSelection(field.getText().length());
        } catch(Exception e) { toast("No se pudo calcular el nuevo precio"); }
    }
    private void chooseEditedImagesToShare() {
        DocumentFile dir=folder(sourceTree);
        if(dir==null||!dir.isDirectory()) { toast("Primero abrí la carpeta de imágenes"); chooseFolder(PICK_SOURCE_FOLDER); return; }
        ArrayList<DocumentFile> files=new ArrayList<>();
        collectDailyEditedImages(dir,files);
        if(files.isEmpty()) { toast("La carpeta de editados todavía no tiene imágenes"); return; }
        String[] labels=new String[files.size()];
        boolean[] checked=new boolean[files.size()];
        for(int i=0;i<files.size();i++) labels[i]=files.get(i).getName()==null?"Imagen "+(i+1):files.get(i).getName();
        new AlertDialog.Builder(this).setTitle("Elegí las imágenes para compartir")
            .setMultiChoiceItems(labels,checked,(dialog,which,isChecked)->checked[which]=isChecked)
            .setPositiveButton("Compartir seleccionadas",(dialog,which)->{
                ArrayList<Uri> selected=new ArrayList<>();
                for(int i=0;i<files.size();i++) if(checked[i]) selected.add(files.get(i).getUri());
                shareImageUris(selected);
            })
            .setNeutralButton("Compartir todas",(dialog,which)->{
                ArrayList<Uri> all=new ArrayList<>();
                for(DocumentFile file:files) all.add(file.getUri());
                shareImageUris(all);
            })
            .setNegativeButton("Cancelar",null).show();
    }

    private void shareImageUris(ArrayList<Uri> uris) {
        if(uris==null||uris.isEmpty()) { toast("Seleccioná al menos una imagen"); return; }
        try {
            Intent send;
            if(uris.size()==1) {
                send=new Intent(Intent.ACTION_SEND);
                send.setType("image/*");
                send.putExtra(Intent.EXTRA_STREAM,uris.get(0));
                send.setClipData(android.content.ClipData.newUri(getContentResolver(),"Imagen editada",uris.get(0)));
            } else {
                send=new Intent(Intent.ACTION_SEND_MULTIPLE);
                send.setType("image/*");
                send.putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris);
                android.content.ClipData clip=android.content.ClipData.newUri(getContentResolver(),"Imágenes editadas",uris.get(0));
                for(int i=1;i<uris.size();i++) clip.addItem(new android.content.ClipData.Item(uris.get(i)));
                send.setClipData(clip);
            }
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send,uris.size()==1?"Compartir imagen":"Compartir "+uris.size()+" imágenes"));
        } catch(Exception e) {
            toast("No se pudo abrir el menú para compartir: "+e.getMessage());
        }
    }

    private void shareEditedImage() {
        if(currentImageUri==null) { toast("Primero abrí un artículo"); return; }
        JSONObject item=findByOriginal(currentImageUri.toString());
        String edited=item==null?"":item.optString("editedUri","");
        if(edited.isEmpty()) { toast("Primero guardá una edición del precio"); return; }
        Uri uri=Uri.parse(edited);
        try {
            // La URI del documento editado se comparte con permiso temporal de lectura.
            Intent send=new Intent(Intent.ACTION_SEND);
            send.setType("image/png");
            send.putExtra(Intent.EXTRA_STREAM,uri);
            send.setClipData(android.content.ClipData.newUri(getContentResolver(),"Imagen editada",uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send,"Compartir imagen editada"));
        } catch(Exception e) {
            toast("No se pudo abrir el menú para compartir: "+e.getMessage());
        }
    }

    private DocumentFile getOrCreateDailyEditedFolder(DocumentFile root) {
        String day=new SimpleDateFormat("yyyy-MM-dd",Locale.ROOT).format(new Date());
        String folderName="Imagenes editadas - "+day;
        DocumentFile daily=root.findFile(folderName);
        if(daily!=null&&daily.isDirectory()) return daily;
        if(daily!=null) throw new IllegalStateException("Ya existe un archivo con el nombre de la carpeta diaria");
        daily=root.createDirectory(folderName);
        if(daily==null||!daily.isDirectory()) throw new IllegalStateException("No se pudo crear la carpeta "+folderName);
        return daily;
    }

    // La galería y el uso compartido sólo incluyen carpetas diarias creadas por PriceEditor.
    private void collectDailyEditedImages(DocumentFile root,ArrayList<DocumentFile> result) {
        for(DocumentFile child:root.listFiles()) {
            if(child.isDirectory()&&child.getName()!=null&&child.getName().startsWith("Imagenes editadas - "))
                collectImages(child,result);
        }
    }
    private void saveEditedPrice(String value,String original) {
        if(value.isEmpty()) { toast("Ingresá un precio"); return; }
        if(editor==null||!editor.hasDetectedPriceBox) { toast("No se guardó: el precio original todavía no tiene un recuadro detectado con precisión."); return; }
        DocumentFile outDir=folder(sourceTree);
        if(outDir==null||!outDir.isDirectory()) { toast("Primero abrí la carpeta de imágenes"); chooseFolder(PICK_SOURCE_FOLDER); return; }
        DocumentFile temporary=null;
        Bitmap rendered=null;
        try {
            JSONObject old=findByOriginal(currentImageUri.toString());
            DocumentFile dailyDir=getOrCreateDailyEditedFolder(outDir);
            String base=currentName.replaceAll("\\.[^.]+$","").replaceAll("[\\\\/:*?\"<>|]","_");
            int version=old==null?1:old.optInt("version",0)+1;
            String filename;
            do {
                filename=base+"_editado_"+String.format(Locale.ROOT,"%03d",version)+".png";
                version++;
            } while(dailyDir.findFile(filename)!=null);
            version--;
            String pendingName=base+"_editado_"+String.format(Locale.ROOT,"%03d",version)+".pending.png";
            temporary=dailyDir.createFile("image/png",pendingName);
            if(temporary==null) throw new IllegalStateException("No se pudo preparar el archivo de edición");
            rendered=editor.renderExport(value);
            OutputStream stream=getContentResolver().openOutputStream(temporary.getUri(),"w");
            if(stream==null) throw new IllegalStateException("No se pudo escribir la imagen");
            try {
                if(!rendered.compress(Bitmap.CompressFormat.PNG,100,stream))
                    throw new IllegalStateException("Falló la codificación PNG");
                stream.flush();
            } finally { stream.close(); }
            rendered.recycle(); rendered=null;
            if(!temporary.renameTo(filename))
                throw new IllegalStateException("No se pudo confirmar el guardado de la imagen");
            DocumentFile saved=dailyDir.findFile(filename);
            if(saved==null||!saved.isFile()||saved.length()<=0)
                throw new IllegalStateException("No se pudo verificar la imagen guardada");
            JSONObject item=old==null?new JSONObject():old;
            item.put("id",old==null?System.currentTimeMillis():old.optLong("id"));
            item.put("type",old==null?currentType:old.optString("type",currentType));
            item.put("number",old==null?nextNumber():old.optInt("number",nextNumber()));
            item.put("name",currentName); item.put("originalUri",currentImageUri.toString());
            item.put("editedUri",saved.getUri().toString());
            item.put("originalPrice",original); item.put("currentPrice",value);
            item.put("ocr",currentOcr); item.put("version",version);
            if(old==null) catalog.add(item);
            saveCatalog();
            editor.setPrice(value);
            toast("Edición guardada automáticamente: "+filename);
        } catch(Exception e) {
            if(temporary!=null&&temporary.exists()) temporary.delete();
            if(rendered!=null&&!rendered.isRecycled()) rendered.recycle();
            toast("No se pudo completar el guardado: "+e.getMessage());
        }
    }
    private int nextNumber() { int n=1; for(JSONObject o:catalog)n=Math.max(n,o.optInt("number",0)+1); return n; }

    private void showSearchDialog() {
        EditText query=new EditText(this); query.setHint("Nombre, texto OCR, tipo o número");
        LinearLayout box=new LinearLayout(this); box.setPadding(18,8,18,4); box.setOrientation(LinearLayout.VERTICAL); box.addView(query);
        new AlertDialog.Builder(this).setTitle("Buscar artículo").setView(box)
            .setPositiveButton("Buscar",(d,w)->showSearchResults(query.getText().toString().trim()))
            .setNegativeButton("Cerrar",null).show();
    }
    private void showSearchResults(String q) {
        ArrayList<JSONObject> found=new ArrayList<>(); String needle=q.toLowerCase(Locale.ROOT);
        for(JSONObject o:catalog) {
            String hay=(o.optString("name")+" "+o.optString("ocr")+" "+o.optString("type")+" "+o.optInt("number")+" "+o.optString("currentPrice")).toLowerCase(Locale.ROOT);
            if(needle.isEmpty()||hay.contains(needle)) found.add(o);
        }
        if(found.isEmpty()) { toast("No hay artículos coincidentes"); return; }
        String[] labels=new String[found.size()];
        for(int i=0;i<found.size();i++) { JSONObject o=found.get(i); labels[i]=o.optString("type")+" #"+o.optInt("number")+" · "+o.optString("name")+" · "+o.optString("currentPrice"); }
        new AlertDialog.Builder(this).setTitle("Resultados: "+found.size()).setItems(labels,(d,which)->showPair(found.get(which))).setNegativeButton("Cerrar",null).show();
    }
    private void showPair(JSONObject item) {
        try {
            LinearLayout pair=new LinearLayout(this); pair.setOrientation(LinearLayout.HORIZONTAL);
            ImageView original=new ImageView(this), edited=new ImageView(this);
            original.setAdjustViewBounds(true); edited.setAdjustViewBounds(true);
            original.setImageBitmap(decode(Uri.parse(item.getString("originalUri"))));
            String editUri=item.optString("editedUri","");
            if(!editUri.isEmpty()) edited.setImageBitmap(decode(Uri.parse(editUri)));
            pair.addView(original,new LinearLayout.LayoutParams(0,360,1));
            pair.addView(edited,new LinearLayout.LayoutParams(0,360,1));
            TextView detail=new TextView(this);
            detail.setText("ORIGINAL                         EDITADO\nTipo: "+item.optString("type")+" #"+item.optInt("number")+"\nPrecio anterior: "+item.optString("originalPrice")+"\nPrecio actual: "+item.optString("currentPrice")+"\n"+item.optString("ocr"));
            LinearLayout wrap=new LinearLayout(this); wrap.setOrientation(LinearLayout.VERTICAL); wrap.addView(pair); wrap.addView(detail);
            new AlertDialog.Builder(this).setTitle(item.optString("name")).setView(wrap)
                .setPositiveButton("Volver a editar",(d,w)->openImage(Uri.parse(item.optString("originalUri")),item.optString("name")))
                .setNegativeButton("Cerrar",null).show();
        } catch(Exception e) { toast("No se pudieron mostrar las imágenes: "+e.getMessage()); }
    }

    private void exportSheet() {
        if(catalog.isEmpty()) { toast("Todavía no hay artículos guardados"); return; }
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/vnd.ms-excel"); i.putExtra(Intent.EXTRA_TITLE,"PriceEditor-catalogo.xls");
        startActivityForResult(i,EXPORT_SHEET);
    }
    private String xml(String s) {
        if(s==null)return "";
        return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;");
    }
    private void writeExcel(OutputStream out) throws Exception {
        ArrayList<JSONObject> sorted=new ArrayList<>(catalog);
        java.util.Collections.sort(sorted,(a,b)->{
            int c=a.optString("type","Por revisar").compareToIgnoreCase(b.optString("type","Por revisar"));
            return c!=0?c:Integer.compare(a.optInt("number"),b.optInt("number"));
        });
        StringBuilder x=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><?mso-application progid=\"Excel.Sheet\"?><Workbook xmlns=\"urn:schemas-microsoft-com:office:spreadsheet\" xmlns:ss=\"urn:schemas-microsoft-com:office:spreadsheet\"><Worksheet ss:Name=\"Catalogo\"><Table>");
        String[] headers={"Tipo","Número","Artículo","Precio original","Precio actual","Texto reconocido","Imagen original URI","Imagen editada URI"};
        x.append("<Row>"); for(String h:headers)x.append("<Cell><Data ss:Type=\"String\">").append(xml(h)).append("</Data></Cell>"); x.append("</Row>");
        for(JSONObject o:sorted) {
            String[] vals={o.optString("type"),String.valueOf(o.optInt("number")),o.optString("name"),o.optString("originalPrice"),o.optString("currentPrice"),o.optString("ocr"),o.optString("originalUri"),o.optString("editedUri")};
            x.append("<Row>"); for(String v:vals)x.append("<Cell><Data ss:Type=\"String\">").append(xml(v)).append("</Data></Cell>"); x.append("</Row>");
        }
        x.append("</Table></Worksheet></Workbook>"); out.write(x.toString().getBytes("UTF-8")); out.flush();
    }
    private void toast(String s) { Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null)return;
        Uri uri=data.getData(); if(uri==null)return;
        try {
            if(request==PICK_SOURCE_FOLDER) {
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                if(request==PICK_SOURCE_FOLDER) { sourceTree=uri; persistUri("source",uri); showFolderImages(); }
                toast("Carpeta de imágenes seleccionada");
            } else if(request==EXPORT_SHEET) {
                OutputStream out=getContentResolver().openOutputStream(uri,"w");
                if(out==null)throw new IllegalStateException("No se pudo crear planilla");
                try { writeExcel(out); } finally { out.close(); }
                toast("Planilla Excel exportada. Abriendo…");
                try { Intent view=new Intent(Intent.ACTION_VIEW); view.setDataAndType(uri,"application/vnd.ms-excel"); view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); startActivity(Intent.createChooser(view,"Abrir planilla Excel")); }
                catch(Exception ignored) { toast("La planilla quedó guardada, pero no hay una aplicación compatible para abrirla."); }
            }
        } catch(Exception e) { toast("Error: "+e.getMessage()); }
    }
    @Override protected void onDestroy() { ocrExecutor.shutdownNow(); if(editor!=null&&editor.bitmap!=null&&!editor.bitmap.isRecycled()) editor.bitmap.recycle(); super.onDestroy(); }

    private final class EditorView extends View {
        Bitmap bitmap; String price="";
        float boxX=.5f,boxY=.72f,boxW=.34f,boxH=.12f,downX,downY,startX,startY,lastX,lastY;
        boolean hasDetectedPriceBox=false;
        final Paint imagePaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        final Paint boxPaint=new Paint(Paint.ANTI_ALIAS_FLAG),textPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF imageRect=new RectF(); boolean dragging;
        EditorView(){super(MainActivity.this);setLayerType(View.LAYER_TYPE_SOFTWARE,null);}
        void setBitmap(Bitmap b){Bitmap previous=bitmap;bitmap=b;if(previous!=null&&previous!=b&&!previous.isRecycled())previous.recycle();invalidate();}
        void setPrice(String p){price=p;invalidate();}
        void clearDetectedPriceBox(){hasDetectedPriceBox=false;invalidate();}
        void setDetectedPriceBox(float left,float top,float right,float bottom){
            left=clamp(left,0f,1f); top=clamp(top,0f,1f); right=clamp(right,0f,1f); bottom=clamp(bottom,0f,1f);
            if(right<=left||bottom<=top){clearDetectedPriceBox();return;}
            boxX=left; boxY=top; boxW=right-left; boxH=bottom-top; hasDetectedPriceBox=true; invalidate();
        }
        void calculateRect(){
            if(bitmap==null)return;
            float scale=Math.min(getWidth()/(float)bitmap.getWidth(),getHeight()/(float)bitmap.getHeight());
            float w=bitmap.getWidth()*scale,h=bitmap.getHeight()*scale;
            imageRect.set((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);c.drawColor(Color.rgb(244,242,244));
            if(bitmap==null){textPaint.setColor(Color.DKGRAY);textPaint.setTextSize(16);c.drawText("Elegí la carpeta y abrí un artículo",16,Math.max(35,getHeight()/2f),textPaint);return;}
            calculateRect();c.drawBitmap(bitmap,null,imageRect,imagePaint);
            if(!price.isEmpty()&&hasDetectedPriceBox){
                RectF r=overlayRect();boxPaint.setStyle(Paint.Style.FILL);boxPaint.setColor(Color.WHITE);c.drawRect(r,boxPaint);
                boxPaint.setStyle(Paint.Style.STROKE);boxPaint.setColor(Color.rgb(180,30,70));boxPaint.setStrokeWidth(2);c.drawRect(r,boxPaint);
                textPaint.setColor(Color.BLACK);textPaint.setTextAlign(Paint.Align.CENTER);textPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                textPaint.setTextSize(Math.max(12,r.height()*.62f));c.drawText(price,r.centerX(),r.centerY()-(textPaint.ascent()+textPaint.descent())/2,textPaint);
            }
        }
        RectF overlayRect(){float x=imageRect.left+boxX*imageRect.width(),y=imageRect.top+boxY*imageRect.height();return new RectF(x,y,x+boxW*imageRect.width(),y+boxH*imageRect.height());}
        @Override public boolean onTouchEvent(MotionEvent e){
            if(bitmap==null)return false;
            if(e.getAction()==MotionEvent.ACTION_DOWN){dragging=!price.isEmpty()&&overlayRect().contains(e.getX(),e.getY());startX=downX=lastX=e.getX();startY=downY=lastY=e.getY();return true;}
            if(e.getAction()==MotionEvent.ACTION_MOVE&&dragging){boxX=clamp(boxX+(e.getX()-lastX)/Math.max(1,imageRect.width()),0,1-boxW);boxY=clamp(boxY+(e.getY()-lastY)/Math.max(1,imageRect.height()),0,1-boxH);lastX=e.getX();lastY=e.getY();invalidate();return true;}
            if(e.getAction()==MotionEvent.ACTION_UP){float dx=e.getX()-startX,dy=e.getY()-startY; boolean wasDragging=dragging; dragging=false; if(!wasDragging&&Math.abs(dx)>Math.max(70,getWidth()*.18f)&&Math.abs(dx)>Math.abs(dy)*1.25f) moveImage(dx<0?1:-1); return true;}return true;
        }
        Bitmap renderExport(String value){
            if(!hasDetectedPriceBox) throw new IllegalStateException("No hay un rectángulo OCR válido para cubrir el precio original");
            Bitmap copy=bitmap.copy(Bitmap.Config.ARGB_8888,true);Canvas c=new Canvas(copy);
            RectF r=new RectF(boxX*copy.getWidth(),boxY*copy.getHeight(),(boxX+boxW)*copy.getWidth(),(boxY+boxH)*copy.getHeight());
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.WHITE);c.drawRect(r,p);p.setColor(Color.BLACK);p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(r.height()*.62f);
            c.drawText(value,r.centerX(),r.centerY()-(p.ascent()+p.descent())/2,p);return copy;
        }
        float clamp(float v,float min,float max){return Math.max(min,Math.min(max,v));}
    }
}