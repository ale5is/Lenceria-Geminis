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
import android.provider.DocumentsContract;
import android.os.Bundle;
import android.os.Environment;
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
import androidx.core.content.FileProvider;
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
    private static final int OCR_ANALYSIS_VERSION=14;
    private static final Pattern PRICE_CANDIDATE_PATTERN=Pattern.compile("(?<![\\p{L}\\d])(?:(?:AR\\$|ARS|\\$)\\s*)?(?:[0-9]{1,3}(?:[.,][0-9]{3})+|[0-9]{4,9})(?![\\p{L}\\d])|(?<![\\p{L}\\d])(?:(?:AR\\$|ARS|\\$)\\s*)?[0-9]{1,3}(?![\\p{L}\\d])");
    private Uri sourceTree, outputTree, currentImageUri;
    private final ArrayList<DocumentFile> sourceImages=new ArrayList<>();
    private final ArrayList<DocumentFile> editedImages=new ArrayList<>();
    private final ArrayList<Uri> selectedEditedUris=new ArrayList<>();
    private int imageIndex=-1;
    private LinearLayout screenRoot;
    private String currentName="", currentProductName="", currentOcr="", detectedOldPrice="", currentType="Por revisar";
    private JSONArray currentPriceCandidates=new JSONArray();
    private int selectedPriceIndex=0;
    private String pendingPriceValue="", pendingPriceOriginal="";
    private EditorView editor;
    private TextView ocrStatus, scannedStatus, productNameStatus;
    private final ExecutorService ocrExecutor=Executors.newSingleThreadExecutor();
    private final ArrayList<JSONObject> catalog=new ArrayList<>();
    private final HashSet<String> ocrQueued=new HashSet<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        sourceTree=readUri("source");
        loadCatalog();
        try { initializeOutputFolder(); }
        catch(Exception e) { toast("No se pudo preparar la carpeta automática de guardado: "+e.getMessage()); }
        showMainMenu();
    }

    private void showMainMenu() {
        LinearLayout root=page();
        TextView title=heading("PriceEditor · Lencería Géminis");
        root.addView(title);
        TextView help=new TextView(this);
        help.setText("Abrí una carpeta de productos. PriceEditor crea automáticamente una carpeta independiente para guardar las imágenes editadas, sin modificar los originales.");
        help.setPadding(0,8,0,18); root.addView(help);
        addButton(root,"Elegir carpeta de imágenes (origen)",v->chooseFolder(PICK_SOURCE_FOLDER));
        TextView paths=new TextView(this);
        paths.setText("Origen: "+(sourceTree==null?"sin elegir":folderLabel(sourceTree))+"\nDestino automático: Pictures/PriceEditor");
        paths.setPadding(0,8,0,12); root.addView(paths);
        addButton(root,"Importar imágenes",v->showFolderImages());
        addButton(root,"Ver imágenes editadas",v->showOutputScreen());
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
        productNameStatus=new TextView(this);
        productNameStatus.setGravity(android.view.Gravity.CENTER);
        productNameStatus.setPadding(4,6,4,4);
        productNameStatus.setTextSize(15);
        updateProductNameStatus();
        root.addView(productNameStatus);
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
    private void initializeOutputFolder() throws Exception {
        File base=getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        if(base==null) base=getFilesDir();
        File root=new File(base,"PriceEditor");
        if(!root.exists()&&!root.mkdirs()) throw new IllegalStateException("No se pudo crear "+root.getAbsolutePath());
        if(!root.isDirectory()||!root.canWrite()) throw new IllegalStateException("La carpeta automática no permite escritura");
        outputTree=Uri.fromFile(root);
        persistUri("output",outputTree);
    }

    private DocumentFile folder(Uri tree) {
        if(tree==null) return null;
        if("file".equalsIgnoreCase(tree.getScheme())) return DocumentFile.fromFile(new File(tree.getPath()));
        return DocumentFile.fromTreeUri(this,tree);
    }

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
            if(cached.has("priceTextLeft")) editor.setPricePlacementBox(
                (float)cached.optDouble("priceTextLeft",0),(float)cached.optDouble("priceTextTop",0),
                (float)cached.optDouble("priceTextRight",0),(float)cached.optDouble("priceTextBottom",0));
        } else editor.clearDetectedPriceBox();
        if(cached==null||cached.optInt("priceDetectorVersion",0)<OCR_ANALYSIS_VERSION||!cached.optBoolean("priceAnalysisDone",false)) runOfflineOcr();
        else if(cached.optBoolean("priceAnalysisError",false)) updateOcrStatus("No se pudo analizar esta imagen · No se repetirá automáticamente");
        else if(cached.optJSONArray("detectedPrices")!=null&&cached.optJSONArray("detectedPrices").length()>0)
            updateOcrStatus("Texto ya analizado · "+cached.optJSONArray("detectedPrices").length()+" importe(s) separados");
        else updateOcrStatus("Texto ya analizado · No se reconocieron importes");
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
        DocumentFile dir=folder(outputTree);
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
            currentProductName=""; currentOcr=""; detectedOldPrice=""; currentPriceCandidates=new JSONArray(); currentType="Por revisar";
            if(editor==null) editor=new EditorView();
            editor.setBitmap(b); editor.setPrice("");
            JSONObject existing=findByOriginal(uri.toString());
            if(existing!=null) {
                currentProductName=existing.optString("productName","");
                currentPriceCandidates=existing.optJSONArray("detectedPrices");
                if(currentPriceCandidates==null) currentPriceCandidates=new JSONArray();
                selectedPriceIndex=Math.max(0,existing.optInt("selectedPriceIndex",0));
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

    private void updateProductNameStatus() {
        if(productNameStatus==null) return;
        StringBuilder status=new StringBuilder();
        status.append(currentProductName==null||currentProductName.trim().isEmpty()
            ?"Nombre: no identificado con confianza":"Nombre: "+currentProductName);
        if(currentPriceCandidates!=null&&currentPriceCandidates.length()>0) {
            status.append("\\nPrecios separados: ");
            for(int i=0;i<currentPriceCandidates.length();i++) {
                JSONObject candidate=currentPriceCandidates.optJSONObject(i);
                if(candidate==null) continue;
                if(i>0) status.append(" · ");
                status.append(candidate.optString("value",""));
            }
        } else status.append("\\nPrecios separados: ninguno reconocido");
        productNameStatus.setText(status.toString());
    }

    private void markOcrFailure(Uri uri,String name) {
        try {
            JSONObject item=findByOriginal(uri.toString());
            if(item==null) {
                item=new JSONObject();
                item.put("id",System.currentTimeMillis());
                item.put("number",nextNumber());
                item.put("name",name);
                item.put("originalUri",uri.toString());
                item.put("type","Por revisar");
                catalog.add(item);
            }
            item.put("priceDetectorVersion",OCR_ANALYSIS_VERSION);
            item.put("priceAnalysisDone",true);
            item.put("priceAnalysisError",true);
            item.put("productName","");
            item.put("detectedPrices",new JSONArray());
            item.put("priceBoxDetected",false);
            item.put("originalPrice","");
            saveCatalog();
            updateScannedStatus();
            if(uri.equals(currentImageUri)) { currentProductName=""; currentPriceCandidates=new JSONArray(); selectedPriceIndex=0; updateProductNameStatus(); }
        } catch(Exception e) {
            android.util.Log.e("PriceEditorOCR","No se pudo guardar el fallo de OCR",e);
        }
    }

    // Count every source image whose text pass completed, even when no amount was found.
    private void updateScannedStatus() {
        if(scannedStatus==null) return;
        int scanned=0;
        for(DocumentFile file:sourceImages) {
            JSONObject item=findByOriginal(file.getUri().toString());
            if(item!=null&&item.optInt("priceDetectorVersion",0)>=OCR_ANALYSIS_VERSION&&item.optBoolean("priceAnalysisDone",false)&&!item.optBoolean("priceAnalysisError",false)) scanned++;
        }
        scannedStatus.setText("Textos analizados: "+scanned+" de "+sourceImages.size());
    }

    private void runOfflineOcr() {
        if(editor==null||editor.bitmap==null||currentImageUri==null) { toast("Primero abrí una imagen"); return; }
        final Uri uri=currentImageUri;
        final String name=currentName;
        synchronized(ocrQueued) {
            if(ocrQueued.contains(uri.toString())) { updateOcrStatus("Análisis en cola…"); return; }
            ocrQueued.add(uri.toString());
        }
        final Bitmap displayed=editor.bitmap;
        final int max=Math.max(displayed.getWidth(),displayed.getHeight());
        final float scale=max>1600?1600f/max:1f;
        final Bitmap source;
        try {
            source=scale<1f
                ? Bitmap.createScaledBitmap(displayed,Math.max(1,Math.round(displayed.getWidth()*scale)),
                    Math.max(1,Math.round(displayed.getHeight()*scale)),true)
                : displayed.copy(Bitmap.Config.ARGB_8888,false);
        } catch(OutOfMemoryError error) {
            synchronized(ocrQueued) { ocrQueued.remove(uri.toString()); }
            updateOcrStatus("No hay memoria suficiente para analizar esta imagen.");
            return;
        }
        updateOcrStatus("Analizando texto y buscando precios en todo el borde inferior…");
        ocrExecutor.execute(()->{
            TessBaseAPI api=null;
            try {
                api=createOcrApi();
                performOfflineOcr(uri,name,source,api);
            } catch(Exception e) {
                if(!source.isRecycled()) source.recycle();
                android.util.Log.w("PriceEditorOCR","Análisis de imagen fallido",e);
                runOnUiThread(()->{
                    markOcrFailure(uri,name);
                    updateOcrStatus("No se pudo analizar esta imagen. No se repetirá automáticamente.");
                });
            } finally {
                if(api!=null) api.recycle();
                synchronized(ocrQueued) { ocrQueued.remove(uri.toString()); }
            }
        });
    }

    // A single serial worker scans each image at most once; failed price matches are cached too.
    private void enqueueFolderPreanalysis(final int firstIndex) {
        if(firstIndex>=sourceImages.size()) return;
        final int batchEnd=Math.min(sourceImages.size(),firstIndex+10);
        ocrExecutor.execute(()->{
            TessBaseAPI api=null;
            boolean engineInitFailed=false;
            try {
                for(int i=firstIndex;i<batchEnd&&!isFinishing();i++) {
                    DocumentFile file=sourceImages.get(i);
                    Uri uri=file.getUri();
                    String name=file.getName()==null?"articulo":file.getName();
                    JSONObject cached=findByOriginal(uri.toString());
                    if(cached!=null&&cached.optInt("priceDetectorVersion",0)>=OCR_ANALYSIS_VERSION
                        &&cached.optBoolean("priceAnalysisDone",false)) continue;
                    synchronized(ocrQueued) { if(!ocrQueued.add(uri.toString())) continue; }
                    Bitmap bitmap=null;
                    try {
                        bitmap=decodePreview(uri,1600);
                        if(bitmap==null) throw new IllegalStateException("No se pudo leer imagen");
                        if(api==null) {
                            try { api=createOcrApi(); }
                            catch(Exception initError) { engineInitFailed=true; throw initError; }
                        }
                        performOfflineOcr(uri,name,bitmap,api);
                        bitmap=null;
                    } catch(Exception e) {
                        android.util.Log.w("PriceEditorOCR","No se pudo analizar "+name,e);
                    } finally {
                        if(bitmap!=null&&!bitmap.isRecycled()) bitmap.recycle();
                        synchronized(ocrQueued) { ocrQueued.remove(uri.toString()); }
                    }
                    if(engineInitFailed) break;
                }
            } catch(Exception e) {
                android.util.Log.e("PriceEditorOCR","No se pudo iniciar el análisis por lotes",e);
            } finally {
                if(api!=null) api.recycle();
            }
            if(!engineInitFailed&&batchEnd<sourceImages.size()&&!isFinishing())
                enqueueFolderPreanalysis(batchEnd);
        });
    }

    private static final class OcrLine {
        final String text;
        final Rect bounds;
        final float confidence;
        OcrLine(String value,Rect rect,float score){text=value;bounds=rect;confidence=score;}
    }

    private static final class NameDetection {
        final String value; final float confidence;
        NameDetection(String name,float score){value=name;confidence=score;}
    }
    private static final class OcrWord {
        final String text; final Rect bounds;
        OcrWord(String value,Rect rect){text=value;bounds=rect;}
    }
    private static final class PriceCandidate {
        final String value; final float[] bounds; final float confidence;
        PriceCandidate(String text,float[] rect,float score){value=text;bounds=rect;confidence=score;}
        JSONObject toJson() throws Exception {
            JSONObject item=new JSONObject(); item.put("value",value); item.put("confidence",confidence);
            if(bounds!=null){item.put("left",bounds[0]);item.put("top",bounds[1]);item.put("right",bounds[2]);item.put("bottom",bounds[3]);}
            return item;
        }
    }
    private static final class PriceDetection {
        final ArrayList<PriceCandidate> candidates; final String productName; final float nameConfidence;
        PriceDetection(ArrayList<PriceCandidate> found,String name,float confidence){candidates=found;productName=name;nameConfidence=confidence;}
        String primaryPrice(){return candidates.isEmpty()?"":candidates.get(0).value;}
        float[] primaryBounds(){return candidates.isEmpty()?null:candidates.get(0).bounds;}
        JSONArray toJson() throws Exception {JSONArray a=new JSONArray();for(PriceCandidate p:candidates)a.put(p.toJson());return a;}
    }

    private TessBaseAPI createOcrApi() throws Exception {
        File base=new File(getFilesDir(),"tesseract"), data=new File(base,"tessdata");
        if(!data.exists()&&!data.mkdirs()) throw new IllegalStateException("No se pudo crear tessdata");
        copyAssetIfMissing("tessdata/spa.traineddata",new File(data,"spa.traineddata"));
        copyAssetIfMissing("tessdata/eng.traineddata",new File(data,"eng.traineddata"));
        TessBaseAPI api=new TessBaseAPI();
        if(!api.init(base.getAbsolutePath(),"spa+eng")) {
            api.recycle();
            throw new IllegalStateException("No se pudieron cargar modelos OCR");
        }
        api.setVariable("preserve_interword_spaces","1");
        return api;
    }

    private boolean performOfflineOcr(final Uri ocrUri,final String ocrName,final Bitmap source,TessBaseAPI api) {
        try {
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT);
            api.setImage(source);

            // One OCR recognition supplies both catalog text and the price word coordinates.
            String recognized=api.getUTF8Text();
            if(recognized==null) recognized="";
            PriceDetection detection=detectPriceOnPage(api,source.getWidth(),source.getHeight());
            final String finalRecognized=recognized;
            final String finalPrice=detection.primaryPrice();
            final float[] finalPriceBox=detection.primaryBounds();
            final JSONArray finalPrices=detection.toJson();
            final String finalProductName=detection.productName;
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
                    item.put("productName",finalProductName);
                    item.put("detectedPrices",finalPrices);
                    item.put("priceDetectorVersion",OCR_ANALYSIS_VERSION);
                    item.put("priceAnalysisDone",true);
                    item.put("priceAnalysisError",false);
                    if(!finalPrice.isEmpty()&&finalPriceBox!=null) {
                        item.put("originalPrice",finalPrice);
                        item.put("priceBoxDetected",true);
                        item.put("priceBoxLeft",finalPriceBox[0]);
                        item.put("priceBoxTop",finalPriceBox[1]);
                        item.put("priceBoxRight",finalPriceBox[2]);
                        item.put("priceBoxBottom",finalPriceBox[3]);
                    } else {
                        item.put("originalPrice",finalPrice);
                        item.put("priceBoxDetected",false);
                    }
                    saveCatalog();
                } catch(Exception e) {
                    android.util.Log.e("PriceEditorOCR","No se pudo guardar el resultado OCR",e);
                }
                updateScannedStatus();
                if(ocrUri.equals(currentImageUri)) {
                    currentOcr=finalRecognized;
                    currentProductName=finalProductName;
                    currentPriceCandidates=finalPrices;
                    selectedPriceIndex=0;
                    updateProductNameStatus();
                    detectedOldPrice=finalPrice;
                    if(finalPriceBox!=null)
                        editor.setDetectedPriceBox(finalPriceBox[0],finalPriceBox[1],finalPriceBox[2],finalPriceBox[3]);
                    else editor.clearDetectedPriceBox();
                    updateOcrStatus("Texto leído una vez · "+finalPrices.length()+" importe(s) separado(s).");
                }
            });
            return true;
        } catch(Exception e) {
            android.util.Log.w("PriceEditorOCR","OCR error",e);
            runOnUiThread(()->{
                markOcrFailure(ocrUri,ocrName);
                if(ocrUri.equals(currentImageUri))
                    updateOcrStatus("No se pudo analizar esta imagen. No se repetirá automáticamente.");
            });
            return false;
        } finally {
            if(source!=null&&!source.isRecycled()) source.recycle();
        }
    }

    // One OCR pass: retain all lines, separate every monetary-looking amount and its word box.
    private PriceDetection detectPriceOnPage(TessBaseAPI api,int imageWidth,int imageHeight) {
        ResultIterator iterator=null;
        ArrayList<OcrLine> lines=new ArrayList<>();
        ArrayList<OcrWord> words=new ArrayList<>();
        ArrayList<PriceCandidate> candidates=new ArrayList<>();
        try {
            iterator=api.getResultIterator();
            if(iterator==null) return new PriceDetection(candidates,"",0f);
            final int lineLevel=TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE;
            iterator.begin();
            do {
                String line=iterator.getUTF8Text(lineLevel);
                Rect bounds=iterator.getBoundingRect(lineLevel);
                if(line!=null&&bounds!=null&&!bounds.isEmpty())
                    lines.add(new OcrLine(line,new Rect(bounds),iterator.confidence(lineLevel)));
            } while(iterator.next(lineLevel));
            final int wordLevel=TessBaseAPI.PageIteratorLevel.RIL_WORD;
            iterator.begin();
            do {
                String word=iterator.getUTF8Text(wordLevel);
                Rect bounds=iterator.getBoundingRect(wordLevel);
                if(word!=null&&bounds!=null&&!bounds.isEmpty()) words.add(new OcrWord(word.trim(),new Rect(bounds)));
            } while(iterator.next(wordLevel));

            NameDetection name=detectProductName(lines);
            // Buscar importes a lo largo de TODO el borde inferior, de izquierda a derecha.
            // Se reutiliza la única pasada OCR de la imagen completa, sin una segunda pasada costosa.
            final int bottomEdgeStart=(int)(imageHeight*0.58f);
            for(OcrLine line:lines) {
                if(line.bounds.centerY()<bottomEdgeStart) continue;
                Matcher matcher=PRICE_CANDIDATE_PATTERN.matcher(line.text);
                ArrayList<String> lineMatches=new ArrayList<>();
                while(matcher.find()) {
                    String raw=matcher.group(),digits=digitsOnly(raw);
                    boolean currency=raw.contains("$")||raw.toUpperCase(Locale.ROOT).contains("ARS");
                    if(digits.length()<3||digits.length()>9) continue;
                    String lineContext=line.text.toLowerCase(Locale.ROOT);
                    boolean priceContext=lineContext.matches(".*(precio|valor|oferta|promo|ahora|antes|contado|transferencia|efectivo|ars|\\$).*");
                    if(digits.length()<4&&!currency&&!priceContext) continue;
                    lineMatches.add(digits);
                }
                ArrayList<Rect> usedLineBounds=new ArrayList<>();
                for(String digits:lineMatches) {
                    Rect amount=findPriceWordBounds(words,line.bounds,digits,usedLineBounds);
                    if(amount==null&&lineMatches.size()==1) {
                        String residual=PRICE_CANDIDATE_PATTERN.matcher(line.text).replaceAll(" ").replaceAll("[^\\p{L}]","").trim();
                        if(residual.isEmpty()) amount=new Rect(line.bounds);
                    }
                    if(amount==null) { candidates.add(new PriceCandidate(digits,null,line.confidence)); continue; }
                    usedLineBounds.add(new Rect(amount));
                    Rect padded=expandPriceBounds(amount,imageWidth,imageHeight);
                    float[] normalized={padded.left/(float)imageWidth,padded.top/(float)imageHeight,
                        padded.right/(float)imageWidth,padded.bottom/(float)imageHeight};
                    boolean duplicate=false;
                    for(PriceCandidate prior:candidates) {
                        if(prior.value.equals(digits)&&prior.bounds!=null
                            &&Math.abs(prior.bounds[1]-normalized[1])<0.01f
                            &&Math.abs(prior.bounds[0]-normalized[0])<0.01f){duplicate=true;break;}
                    }
                    if(!duplicate)candidates.add(new PriceCandidate(digits,normalized,line.confidence));
                }
            }
            java.util.Collections.sort(candidates,(a,b)->{
                if(a.bounds==null&&b.bounds!=null)return 1;
                if(a.bounds!=null&&b.bounds==null)return -1;
                if(a.bounds==null)return 0;
                int y=Float.compare(a.bounds[1],b.bounds[1]);
                return y!=0?y:Float.compare(a.bounds[0],b.bounds[0]);
            });
            return new PriceDetection(candidates,name.value,name.confidence);
        } catch(Exception e) {
            android.util.Log.w("PriceEditorOCR","No se pudieron separar los importes del texto OCR",e);
            return new PriceDetection(new ArrayList<>(),"",0f);
        } finally { if(iterator!=null) iterator.delete(); }
    }

    private Rect findPriceWordBounds(ArrayList<OcrWord> words,Rect lineBounds,String targetDigits,ArrayList<Rect> usedBounds) {
        ArrayList<OcrWord> inLine=new ArrayList<>();
        for(OcrWord word:words) if(lineBounds.contains(word.bounds.centerX(),word.bounds.centerY())) inLine.add(word);
        java.util.Collections.sort(inLine,(a,b)->Integer.compare(a.bounds.left,b.bounds.left));
        for(int start=0;start<inLine.size();start++) {
            String joined=""; Rect bounds=null;
            for(int end=start;end<inLine.size()&&end<start+6;end++) {
                String part=digitsOnly(inLine.get(end).text);
                if(part.isEmpty()) continue;
                if(!targetDigits.startsWith(joined+part)) break;
                joined+=part;
                if(bounds==null) bounds=new Rect(inLine.get(end).bounds); else bounds.union(inLine.get(end).bounds);
                if(joined.equals(targetDigits)) {
                    boolean alreadyUsed=false;
                    for(Rect used:usedBounds) if(Rect.intersects(used,bounds)){alreadyUsed=true;break;}
                    if(alreadyUsed) break;
                    if(start>0) {
                        OcrWord prefix=inLine.get(start-1);
                        String marker=prefix.text.toUpperCase(Locale.ROOT);
                        int gap=bounds.left-prefix.bounds.right;
                        if((marker.contains("$")||marker.equals("ARS")||marker.equals("AR$"))
                            &&gap>=-Math.max(2,bounds.height()/3)&&gap<=bounds.height()*1.8f) bounds.union(prefix.bounds);
                    }
                    return bounds;
                }
                if(joined.length()>=targetDigits.length()) break;
            }
        }
        return null;
    }

    private Rect expandPriceBounds(Rect amount,int imageWidth,int imageHeight) {
        float padX=Math.max(5f,amount.height()*0.42f),padY=Math.max(5f,amount.height()*0.36f);
        return new Rect(Math.max(0,(int)Math.floor(amount.left-padX)),
            Math.max(0,(int)Math.floor(amount.top-padY)),
            Math.min(imageWidth,(int)Math.ceil(amount.right+padX)),
            Math.min(imageHeight,(int)Math.ceil(amount.bottom+padY)));
    }

    // Candidate scoring uses OCR confidence and relative text size; uncertain names stay blank.
    private NameDetection detectProductName(ArrayList<OcrLine> lines) {
        if(lines==null||lines.isEmpty()) return new NameDetection("",0f);
        ArrayList<Integer> heights=new ArrayList<>();
        for(OcrLine line:lines) if(line.bounds.height()>0) heights.add(line.bounds.height());
        if(heights.isEmpty()) return new NameDetection("",0f);
        java.util.Collections.sort(heights);
        float medianHeight=heights.get(heights.size()/2);
        String best=""; float bestScore=-1f,bestConfidence=0f;
        for(OcrLine line:lines) {
            if(line.confidence<45f||line.bounds==null||line.bounds.isEmpty()) continue;
            // A title and price can share one OCR line; remove only the amount, not the whole line.
            String candidate=cleanProductNameLine(line.text);
            if(!isPlausibleProductNameLine(candidate)) continue;
            int words=candidate.split("\\s+").length;
            float sizeRatio=line.bounds.height()/Math.max(1f,medianHeight);
            float sizeBonus=Math.min(18f,Math.max(0f,(sizeRatio-.75f)*10f));
            float wordBonus=words>=2&&words<=4?8f:(words==1?3f:4f);
            float score=line.confidence*.72f+sizeBonus+wordBonus;
            if(score>bestScore) { best=candidate; bestScore=score; bestConfidence=line.confidence; }
        }
        return bestScore>=44f?new NameDetection(best,bestConfidence):new NameDetection("",0f);
    }

    private String cleanProductNameLine(String line) {
        if(line==null) return "";
        String cleaned=line.replace('\u00A0',' ').replaceAll("\\s+"," ").trim();
        Matcher matcher=PRICE_CANDIDATE_PATTERN.matcher(cleaned);
        StringBuffer filtered=new StringBuffer();
        String lower=cleaned.toLowerCase(Locale.ROOT);
        boolean priceContext=lower.matches(".*(precio|valor|oferta|promo|ahora|antes|contado|transferencia|efectivo|ars|\\$).*");
        while(matcher.find()) {
            String raw=matcher.group(); String digits=digitsOnly(raw);
            boolean currency=raw.contains("$")||raw.toUpperCase(Locale.ROOT).contains("ARS");
            if(currency||digits.length()>=4||priceContext) matcher.appendReplacement(filtered," ");
            else matcher.appendReplacement(filtered,Matcher.quoteReplacement(raw));
        }
        matcher.appendTail(filtered);
        return filtered.toString().replaceAll("\\s+"," ").trim()
            .replaceAll("^[\\p{Punct}\\s]+|[\\p{Punct}\\s]+$","");
    }

    private boolean isPlausibleProductNameLine(String text) {
        if(text==null||text.length()<4||text.length()>56) return false;
        String lower=text.toLowerCase(Locale.ROOT);
        if(lower.matches("^(talle|color|precio|env[ií]o|env[ií]os|stock|whatsapp|instagram|sku|c[oó]digo|ref)(\\s*[:#-].*)?$")) return false;
        if(lower.startsWith("http://")||lower.startsWith("https://")||lower.startsWith("www.")) return false;
        int letters=0,digits=0;
        for(int i=0;i<text.length();i++) {
            char ch=text.charAt(i);
            if(Character.isLetter(ch)) letters++;
            else if(Character.isDigit(ch)) digits++;
        }
        int words=text.split("\\s+").length;
        return letters>=3&&letters>=digits*2&&words<=6;
    }

    private String guessCurrencyPrice(String text) {
        if(text==null||text.isEmpty()) return "";
        Matcher matcher=PRICE_CANDIDATE_PATTERN.matcher(text);
        return matcher.find()?digitsOnly(matcher.group()):"";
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
                    item.put("type",currentType); item.put("productName",currentProductName); item.put("ocr",currentOcr);
                    saveCatalog(); d.dismiss(); toast("Tipo guardado: "+currentType);
                } catch(Exception e) { toast("No se pudo guardar el tipo"); }
            }).setNegativeButton("Cancelar",null).show();
    }

    private void showPriceDialog() {
        if(editor.bitmap==null||currentImageUri==null) { toast("Primero abrí un artículo"); return; }
        if(currentPriceCandidates!=null&&currentPriceCandidates.length()>1) {
            String[] choices=new String[currentPriceCandidates.length()];
            for(int i=0;i<choices.length;i++) { JSONObject candidate=currentPriceCandidates.optJSONObject(i); choices[i]=(i+1)+". "+(candidate==null?"":candidate.optString("value","")); }
            new AlertDialog.Builder(this).setTitle("Elegí el precio que querés reemplazar")
                .setItems(choices,(dialog,which)->{
                    JSONObject candidate=currentPriceCandidates.optJSONObject(which);
                    if(candidate==null||!candidate.has("left")) { toast("Ese importe no tiene una ubicación OCR segura."); return; }
                    selectedPriceIndex=which;
                    detectedOldPrice=candidate.optString("value","");
                    editor.setDetectedPriceBox((float)candidate.optDouble("left",0),(float)candidate.optDouble("top",0),(float)candidate.optDouble("right",0),(float)candidate.optDouble("bottom",0));
                    editor.setPrice("");
                    showPriceEditorDialog();
                }).setNegativeButton("Cancelar",null).show();
            return;
        }
        if(!editor.hasDetectedPriceBox) { toast("Se leyó el texto, pero no hay una ubicación fiable para cubrir el importe."); return; }
        editor.setPrice("");
        showPriceEditorDialog();
    }

    private void showPriceEditorDialog() {
        JSONObject old=findByOriginal(currentImageUri.toString());
        String detectedOriginal=detectedOldPrice;
        final String original=detectedOriginal==null||detectedOriginal.isEmpty()
            ?(old==null?"":old.optString("originalPrice","")):detectedOriginal;
        String latest=old==null||old.optInt("selectedPriceIndex",0)!=selectedPriceIndex?"":old.optString("currentPrice","");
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
        TextView placementHint=new TextView(this);
        placementHint.setText("Al continuar, tocá o arrastrá el nuevo precio hasta cualquier lugar de la imagen. Se guarda automáticamente al soltarlo.");
        placementHint.setPadding(0,8,0,4); box.addView(placementHint);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Editar precio")
            .setView(box).setNegativeButton("Cancelar",null)
            .setPositiveButton("Ubicar en imagen",null).create();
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
            pendingPriceValue=value; pendingPriceOriginal=original;
            editor.preparePricePlacement(value);
            updateOcrStatus("Ubicá el nuevo precio en cualquier parte de la imagen; se guardará al soltarlo.");
            toast("Tocá o arrastrá el precio a su nueva ubicación");
            dialog.dismiss();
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
            for(int i=0;i<uris.size();i++) uris.set(i,shareableUri(uris.get(i)));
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

    private Uri shareableUri(Uri uri) {
        if(uri!=null&&"file".equalsIgnoreCase(uri.getScheme()))
            return FileProvider.getUriForFile(this,getPackageName()+".fileprovider",new File(uri.getPath()));
        return uri;
    }

    private void shareEditedImage() {
        if(currentImageUri==null) { toast("Primero abrí un artículo"); return; }
        JSONObject item=findByOriginal(currentImageUri.toString());
        String edited=item==null?"":item.optString("editedUri","");
        if(edited.isEmpty()) { toast("Primero guardá una edición del precio"); return; }
        Uri uri=shareableUri(Uri.parse(edited));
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

    private String folderLabel(Uri tree) {
        DocumentFile selected=folder(tree);
        String name=selected==null?null:selected.getName();
        return name==null||name.trim().isEmpty()?"carpeta seleccionada":name;
    }

    // SAF document IDs allow rejecting a destination nested inside the import tree.
    private boolean isSameOrDescendantTree(Uri candidate,Uri parent) {
        if(candidate==null||parent==null||!candidate.getAuthority().equals(parent.getAuthority())) return false;
        try {
            String childId=DocumentsContract.getTreeDocumentId(candidate);
            String parentId=DocumentsContract.getTreeDocumentId(parent);
            return childId.equals(parentId)||childId.startsWith(parentId+"/");
        } catch(Exception ignored) {
            return candidate.equals(parent);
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
        DocumentFile outDir=folder(outputTree);
        if(outDir==null||!outDir.isDirectory()) {
            try { initializeOutputFolder(); outDir=folder(outputTree); }
            catch(Exception e) { toast("No se pudo preparar la carpeta automática: "+e.getMessage()); return; }
        }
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
            item.put("name",currentName); item.put("productName",currentProductName); item.put("originalUri",currentImageUri.toString());
            item.put("editedUri",saved.getUri().toString());
            item.put("originalPrice",original); item.put("currentPrice",value); item.put("selectedPriceIndex",selectedPriceIndex);
            if(editor.hasDetectedPriceBox) {
                item.put("priceBoxDetected",true); item.put("priceBoxLeft",editor.boxX); item.put("priceBoxTop",editor.boxY);
                item.put("priceBoxRight",editor.boxX+editor.boxW); item.put("priceBoxBottom",editor.boxY+editor.boxH);
                item.put("priceTextLeft",editor.textBoxX); item.put("priceTextTop",editor.textBoxY);
                item.put("priceTextRight",editor.textBoxX+editor.textBoxW); item.put("priceTextBottom",editor.textBoxY+editor.textBoxH);
            }
            item.put("ocr",currentOcr); item.put("version",version);
            if(old==null) catalog.add(item);
            saveCatalog();
            editor.setPrice(value); editor.placingNewPrice=false;
            pendingPriceValue=""; pendingPriceOriginal="";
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
            String hay=(o.optString("productName")+" "+o.optString("name")+" "+o.optString("ocr")+" "+o.optString("type")+" "+o.optInt("number")+" "+o.optString("currentPrice")).toLowerCase(Locale.ROOT);
            if(needle.isEmpty()||hay.contains(needle)) found.add(o);
        }
        if(found.isEmpty()) { toast("No hay artículos coincidentes"); return; }
        String[] labels=new String[found.size()];
        for(int i=0;i<found.size();i++) { JSONObject o=found.get(i); String title=o.optString("productName",o.optString("name")); if(title.trim().isEmpty()) title=o.optString("name"); labels[i]=o.optString("type")+" #"+o.optInt("number")+" · "+title+" · "+o.optString("currentPrice"); }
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
            detail.setText("ORIGINAL                         EDITADO\nProducto: "+item.optString("productName")+"\nTipo: "+item.optString("type")+" #"+item.optInt("number")+"\nPrecio anterior: "+item.optString("originalPrice")+"\nPrecio actual: "+item.optString("currentPrice")+"\nPrecios detectados: "+formatDetectedPrices(item)+"\n"+item.optString("ocr"));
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
    private String formatDetectedPrices(JSONObject item) {
        JSONArray prices=item.optJSONArray("detectedPrices");
        if(prices==null)return "";
        StringBuilder value=new StringBuilder();
        for(int i=0;i<prices.length();i++) {
            JSONObject candidate=prices.optJSONObject(i);
            if(candidate==null)continue;
            if(value.length()>0)value.append(" | ");
            value.append(candidate.optString("value",""));
        }
        return value.toString();
    }

    private void writeExcel(OutputStream out) throws Exception {
        ArrayList<JSONObject> sorted=new ArrayList<>(catalog);
        java.util.Collections.sort(sorted,(a,b)->{
            int c=a.optString("type","Por revisar").compareToIgnoreCase(b.optString("type","Por revisar"));
            return c!=0?c:Integer.compare(a.optInt("number"),b.optInt("number"));
        });
        StringBuilder x=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><?mso-application progid=\"Excel.Sheet\"?><Workbook xmlns=\"urn:schemas-microsoft-com:office:spreadsheet\" xmlns:ss=\"urn:schemas-microsoft-com:office:spreadsheet\"><Worksheet ss:Name=\"Catalogo\"><Table>");
        String[] headers={"Tipo","Número","Nombre del producto","Nombre del archivo","Precio principal","Precio editado","Todos los precios detectados","Texto reconocido","Imagen original URI","Imagen editada URI"};
        x.append("<Row>"); for(String h:headers)x.append("<Cell><Data ss:Type=\"String\">").append(xml(h)).append("</Data></Cell>"); x.append("</Row>");
        for(JSONObject o:sorted) {
            String[] vals={o.optString("type"),String.valueOf(o.optInt("number")),o.optString("productName"),o.optString("name"),o.optString("originalPrice"),o.optString("currentPrice"),formatDetectedPrices(o),o.optString("ocr"),o.optString("originalUri"),o.optString("editedUri")};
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
                sourceTree=uri; persistUri("source",uri);
                toast("Carpeta de imágenes seleccionada · el destino se crea automáticamente fuera de ella");
                showFolderImages();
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
    @Override protected void onDestroy() {
        ocrExecutor.shutdownNow();
        if(editor!=null) {
            if(editor.bitmap!=null&&!editor.bitmap.isRecycled()) editor.bitmap.recycle();
        }
        super.onDestroy();
    }

    private final class EditorView extends View {
        Bitmap bitmap; String price="";
        float boxX=.5f,boxY=.72f,boxW=.34f,boxH=.12f;
        float textBoxX=.5f,textBoxY=.72f,textBoxW=.34f,textBoxH=.12f;
        float startX,startY,dragOffsetX,dragOffsetY;
        boolean hasDetectedPriceBox=false, placingNewPrice=false, draggingPrice=false;
        final Paint imagePaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        final Paint textPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint coverPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        { coverPaint.setColor(Color.rgb(220,0,0)); coverPaint.setStyle(Paint.Style.FILL); }
        final Paint placementBorderPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        { placementBorderPaint.setColor(Color.WHITE); placementBorderPaint.setStyle(Paint.Style.STROKE); placementBorderPaint.setStrokeWidth(2f); }
        final RectF imageRect=new RectF();
        EditorView(){super(MainActivity.this);setLayerType(View.LAYER_TYPE_SOFTWARE,null);}
        void setBitmap(Bitmap b){
            Bitmap previous=bitmap; bitmap=b;
            if(previous!=null&&previous!=b&&!previous.isRecycled()) previous.recycle();
            hasDetectedPriceBox=false; placingNewPrice=false; draggingPrice=false; invalidate();
        }
        void setPrice(String p){price=p;invalidate();}
        void clearDetectedPriceBox(){
            hasDetectedPriceBox=false; placingNewPrice=false; invalidate();
        }
        void setDetectedPriceBox(float left,float top,float right,float bottom){
            left=clamp(left,0f,1f); top=clamp(top,0f,1f); right=clamp(right,0f,1f); bottom=clamp(bottom,0f,1f);
            if(right<=left||bottom<=top){clearDetectedPriceBox();return;}
            boxX=left; boxY=top; boxW=right-left; boxH=bottom-top;
            setPricePlacementBox(left,top,right,bottom);
            hasDetectedPriceBox=true; invalidate();
        }
        void setPricePlacementBox(float left,float top,float right,float bottom){
            textBoxW=Math.max(.04f,Math.min(1f,right-left));
            textBoxH=Math.max(.025f,Math.min(1f,bottom-top));
            textBoxX=clamp(left,0f,1f-textBoxW);
            textBoxY=clamp(top,0f,1f-textBoxH);
            invalidate();
        }
        void preparePricePlacement(String value){
            price=value; placingNewPrice=true; draggingPrice=false; invalidate();
        }
        void calculateRect(){
            if(bitmap==null||getWidth()<=0||getHeight()<=0)return;
            float scale=Math.min(getWidth()/(float)bitmap.getWidth(),getHeight()/(float)bitmap.getHeight());
            float w=bitmap.getWidth()*scale,h=bitmap.getHeight()*scale;
            imageRect.set((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2);
        }
        RectF overlayRect(){
            float x=imageRect.left+boxX*imageRect.width(),y=imageRect.top+boxY*imageRect.height();
            return new RectF(x,y,x+boxW*imageRect.width(),y+boxH*imageRect.height());
        }
        RectF pricePlacementRect(){
            float x=imageRect.left+textBoxX*imageRect.width(),y=imageRect.top+textBoxY*imageRect.height();
            return new RectF(x,y,x+textBoxW*imageRect.width(),y+textBoxH*imageRect.height());
        }
        void movePriceTo(float leftPx,float topPx){
            float width=textBoxW*imageRect.width(),height=textBoxH*imageRect.height();
            float left=clamp(leftPx,imageRect.left,imageRect.right-width);
            float top=clamp(topPx,imageRect.top,imageRect.bottom-height);
            textBoxX=(left-imageRect.left)/Math.max(1f,imageRect.width());
            textBoxY=(top-imageRect.top)/Math.max(1f,imageRect.height());
            invalidate();
        }
        void drawPriceText(Canvas canvas,RectF rect,String value){
            if(value==null||value.isEmpty())return;
            textPaint.clearShadowLayer(); textPaint.setColor(Color.WHITE);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD));
            float size=Math.max(8f,rect.height()*.76f);
            textPaint.setTextSize(size);
            float available=rect.width()*.90f;
            float measured=textPaint.measureText(value);
            if(measured>available&&measured>0) size=Math.max(7f,size*available/measured);
            textPaint.setTextSize(size);
            canvas.drawText(value,rect.centerX(),rect.centerY()-(textPaint.ascent()+textPaint.descent())/2f,textPaint);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c); c.drawColor(Color.rgb(244,242,244));
            if(bitmap==null){
                textPaint.setColor(Color.DKGRAY); textPaint.setTextSize(16);
                c.drawText("Elegí la carpeta y abrí un artículo",16,Math.max(35,getHeight()/2f),textPaint); return;
            }
            calculateRect(); c.drawBitmap(bitmap,null,imageRect,imagePaint);
            if(hasDetectedPriceBox) c.drawRect(overlayRect(),coverPaint);
            if(hasDetectedPriceBox&&!price.isEmpty()){
                RectF placement=pricePlacementRect();
                c.drawRect(placement,coverPaint);
                if(placingNewPrice) c.drawRect(placement,placementBorderPaint);
                drawPriceText(c,placement,price);
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(bitmap==null)return false;
            if(placingNewPrice&&hasDetectedPriceBox){
                calculateRect();
                if(e.getAction()==MotionEvent.ACTION_DOWN){
                    RectF current=pricePlacementRect();
                    if(current.contains(e.getX(),e.getY())){
                        dragOffsetX=e.getX()-current.left; dragOffsetY=e.getY()-current.top;
                    } else {
                        dragOffsetX=current.width()/2f; dragOffsetY=current.height()/2f;
                    }
                    movePriceTo(e.getX()-dragOffsetX,e.getY()-dragOffsetY);
                    draggingPrice=true; return true;
                }
                if(e.getAction()==MotionEvent.ACTION_MOVE&&draggingPrice){
                    movePriceTo(e.getX()-dragOffsetX,e.getY()-dragOffsetY); return true;
                }
                if(e.getAction()==MotionEvent.ACTION_UP&&draggingPrice){
                    movePriceTo(e.getX()-dragOffsetX,e.getY()-dragOffsetY);
                    draggingPrice=false; placingNewPrice=false;
                    String value=pendingPriceValue,original=pendingPriceOriginal;
                    if(value!=null&&!value.isEmpty()) saveEditedPrice(value,original);
                    return true;
                }
                return true;
            }
            if(e.getAction()==MotionEvent.ACTION_DOWN){
                startX=e.getX(); startY=e.getY(); return true;
            }
            if(e.getAction()==MotionEvent.ACTION_UP){
                float dx=e.getX()-startX,dy=e.getY()-startY;
                if(Math.abs(dx)>Math.max(70,getWidth()*.18f)&&Math.abs(dx)>Math.abs(dy)*1.25f)
                    moveImage(dx<0?1:-1);
                return true;
            }
            return true;
        }
        Bitmap renderExport(String value){
            if(!hasDetectedPriceBox) throw new IllegalStateException("No hay un rectángulo OCR válido para cubrir el precio original");
            Bitmap copy=bitmap.copy(Bitmap.Config.ARGB_8888,true);
            Canvas canvas=new Canvas(copy);
            RectF cover=new RectF(boxX*copy.getWidth(),boxY*copy.getHeight(),(boxX+boxW)*copy.getWidth(),(boxY+boxH)*copy.getHeight());
            RectF placement=new RectF(textBoxX*copy.getWidth(),textBoxY*copy.getHeight(),
                (textBoxX+textBoxW)*copy.getWidth(),(textBoxY+textBoxH)*copy.getHeight());
            canvas.drawRect(cover,coverPaint);
            canvas.drawRect(placement,coverPaint);
            drawPriceText(canvas,placement,value);
            return copy;
        }
        float clamp(float v,float min,float max){return Math.max(min,Math.min(max,v));}
    }

}