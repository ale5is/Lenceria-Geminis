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
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.documentfile.provider.DocumentFile;
import com.googlecode.tesseract.android.TessBaseAPI;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MainActivity extends Activity {
    private static final int PICK_SOURCE_FOLDER=10, PICK_OUTPUT_FOLDER=11, EXPORT_SHEET=12;
    private static final String PREFS="priceeditor_catalog", KEY="items";
    private Uri sourceTree, outputTree, currentImageUri;
    private String currentName="", currentOcr="", detectedOldPrice="", currentType="Por revisar";
    private EditorView editor;
    private final ExecutorService ocrExecutor=Executors.newSingleThreadExecutor();
    private final ArrayList<JSONObject> catalog=new ArrayList<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        sourceTree=readUri("source"); outputTree=readUri("output");
        loadCatalog();
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(14,14,14,14); root.setBackgroundColor(Color.WHITE);
        TextView title=new TextView(this); title.setText("PriceEditor · Lencería Géminis");
        title.setTextSize(21); title.setTextColor(Color.rgb(55,35,50)); root.addView(title);
        TextView help=new TextView(this);
        help.setText("Elegí una carpeta de originales y otra para guardar las imágenes editadas. Los originales nunca se modifican.");
        help.setPadding(0,6,0,8); root.addView(help);
        editor=new EditorView(); root.addView(editor,new LinearLayout.LayoutParams(-1,0,1));
        addButton(root,"Elegir carpeta de originales",v->chooseFolder(PICK_SOURCE_FOLDER));
        addButton(root,"Elegir carpeta de editados",v->chooseFolder(PICK_OUTPUT_FOLDER));
        addButton(root,"Ver imágenes de la carpeta",v->showFolderImages());
        addButton(root,"Asignar tipo de lencería",v->chooseType());
        addButton(root,"Leer textos de la imagen (offline)",v->runOfflineOcr());
        addButton(root,"Editar / volver a editar precio",v->showPriceDialog());
        addButton(root,"Compartir imagen editada (WhatsApp y otras apps)",v->shareEditedImage());
        addButton(root,"Seleccionar y compartir imágenes editadas",v->chooseEditedImagesToShare());
        addButton(root,"Buscar artículo (original + editado)",v->showSearchDialog());
        addButton(root,"Exportar planilla Excel (.xls)",v->exportSheet());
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
        getSharedPreferences(PREFS,0).edit().putString(KEY,a.toString()).apply();
    }
    private DocumentFile folder(Uri tree) { return tree==null?null:DocumentFile.fromTreeUri(this,tree); }

    private void showFolderImages() {
        DocumentFile dir=folder(sourceTree);
        if(dir==null || !dir.isDirectory()) { chooseFolder(PICK_SOURCE_FOLDER); return; }
        ArrayList<DocumentFile> images=new ArrayList<>();
        collectImages(dir,images);
        if(images.isEmpty()) { toast("No encontré imágenes en esa carpeta"); return; }
        String[] names=new String[images.size()];
        for(int i=0;i<images.size();i++) names[i]=images.get(i).getName();
        new AlertDialog.Builder(this).setTitle("Imágenes · "+images.size())
            .setItems(names,(d,which)->openImage(images.get(which).getUri(),images.get(which).getName()))
            .setNegativeButton("Cerrar",null).show();
    }
    private void collectImages(DocumentFile directory,ArrayList<DocumentFile> result) {
        for(DocumentFile child:directory.listFiles()) {
            if(child.isDirectory()) collectImages(child,result);
            else if(child.isFile() && child.getType()!=null && child.getType().startsWith("image/")) result.add(child);
        }
    }
    private void openImage(Uri uri,String name) {
        try {
            Bitmap b=decode(uri);
            if(b==null) throw new IllegalStateException("No se pudo leer la imagen");
            currentImageUri=uri; currentName=name==null?"articulo":name;
            currentOcr=""; detectedOldPrice=""; currentType="Por revisar";
            editor.setBitmap(b); editor.setPrice("");
            JSONObject existing=findByOriginal(uri.toString());
            if(existing!=null) {
                currentOcr=existing.optString("ocr","");
                detectedOldPrice=existing.optString("originalPrice","");
                currentType=existing.optString("type","Por revisar");
                editor.setPrice(existing.optString("currentPrice",""));
            }
        } catch(Exception e) { toast("Error al abrir: "+e.getMessage()); }
    }
    private Bitmap decode(Uri uri) throws Exception {
        InputStream in=getContentResolver().openInputStream(uri);
        if(in==null) return null;
        try { return BitmapFactory.decodeStream(in); } finally { in.close(); }
    }
    private JSONObject findByOriginal(String uri) {
        for(JSONObject o:catalog) if(uri.equals(o.optString("originalUri"))) return o;
        return null;
    }

    private void runOfflineOcr() {
        if(editor.bitmap==null) { toast("Primero abrí una imagen"); return; }
        final Bitmap source=editor.bitmap;
        toast("OCR local en ejecución…");
        ocrExecutor.execute(()->{
            TessBaseAPI api=new TessBaseAPI();
            try {
                File base=new File(getFilesDir(),"tesseract"), data=new File(base,"tessdata");
                if(!data.exists()&&!data.mkdirs()) throw new IllegalStateException("No se pudo crear tessdata");
                copyAssetIfMissing("tessdata/spa.traineddata",new File(data,"spa.traineddata"));
                copyAssetIfMissing("tessdata/eng.traineddata",new File(data,"eng.traineddata"));
                Bitmap input=source;
                int max=Math.max(source.getWidth(),source.getHeight());
                if(max>1400) { float s=1400f/max; input=Bitmap.createScaledBitmap(source,Math.max(1,Math.round(source.getWidth()*s)),Math.max(1,Math.round(source.getHeight()*s)),true); }
                if(!api.init(base.getAbsolutePath(),"spa+eng")) throw new IllegalStateException("No se pudieron cargar modelos OCR");
                api.setImage(input); String text=api.getUTF8Text();
                if(input!=source) input.recycle();
                String price=guessPrice(text==null?"":text);
                runOnUiThread(()->{
                    currentOcr=text==null?"":text; detectedOldPrice=price;
                    JSONObject item=currentImageUri==null?null:findByOriginal(currentImageUri.toString());
                    if(item!=null) { try { item.put("ocr",currentOcr); if(item.optString("originalPrice","").isEmpty()) item.put("originalPrice",price); saveCatalog(); } catch(Exception ignored){} }
                    TextView tv=new TextView(this); tv.setText(currentOcr.isEmpty()?"No se detectó texto.":currentOcr); tv.setTextIsSelectable(true); tv.setPadding(18,12,18,12);
                    new AlertDialog.Builder(this).setTitle("Texto reconocido · offline").setView(tv).setPositiveButton("Cerrar",null).show();
                });
            } catch(Exception e) { runOnUiThread(()->toast("OCR: "+e.getMessage())); }
            finally { api.recycle(); }
        });
    }
    private String guessPrice(String text) {
        Matcher m=Pattern.compile("(?i)(?:\\$\\s*)?([0-9]{1,3}(?:[.,][0-9]{3})+(?:[.,][0-9]{2})?|[0-9]{3,})(?:\\s*(?:ARS| pesos))?").matcher(text);
        String best="";
        while(m.find()) { String v=m.group(); if(v.length()>best.length()) best=v.trim(); }
        return best;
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
        DocumentFile dir=folder(outputTree);
        if(dir==null||!dir.isDirectory()) { toast("Elegí primero la carpeta de editados"); chooseFolder(PICK_OUTPUT_FOLDER); return; }
        ArrayList<DocumentFile> files=new ArrayList<>();
        collectImages(dir,files);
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

    private void saveEditedPrice(String value,String original) {
        if(value.isEmpty()) { toast("Ingresá un precio"); return; }
        DocumentFile outDir=folder(outputTree);
        if(outDir==null||!outDir.isDirectory()) { toast("Elegí primero la carpeta de editados"); chooseFolder(PICK_OUTPUT_FOLDER); return; }
        try {
            int version=1; JSONObject old=findByOriginal(currentImageUri.toString());
            if(old!=null) version=old.optInt("version",0)+1;
            String base=currentName.replaceAll("\\.[^.]+$","");
            String filename=base+"_editado_"+String.format(Locale.ROOT,"%03d",version)+".png";
            DocumentFile file=outDir.createFile("image/png",filename);
            if(file==null) throw new IllegalStateException("No se pudo crear archivo en carpeta de editados");
            Bitmap rendered=editor.renderExport(value);
            OutputStream stream=getContentResolver().openOutputStream(file.getUri(),"w");
            if(stream==null) throw new IllegalStateException("No se pudo escribir imagen");
            try { if(!rendered.compress(Bitmap.CompressFormat.PNG,100,stream)) throw new IllegalStateException("Falló la codificación PNG"); stream.flush(); }
            finally { stream.close(); rendered.recycle(); }
            JSONObject item=old==null?new JSONObject():old;
            item.put("id",old==null?System.currentTimeMillis():old.optLong("id"));
            item.put("type",old==null?currentType:old.optString("type",currentType));
            item.put("number",old==null?nextNumber():old.optInt("number",nextNumber()));
            item.put("name",currentName); item.put("originalUri",currentImageUri.toString());
            item.put("editedUri",file.getUri().toString());
            item.put("originalPrice",original); item.put("currentPrice",value);
            item.put("ocr",currentOcr); item.put("version",version);
            if(old==null) catalog.add(item);
            saveCatalog(); editor.setPrice(value);
            toast("Guardado en la carpeta de editados: "+filename);
        } catch(Exception e) { toast("No se pudo guardar: "+e.getMessage()); }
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
            if(request==PICK_SOURCE_FOLDER||request==PICK_OUTPUT_FOLDER) {
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                if(request==PICK_SOURCE_FOLDER) { sourceTree=uri; persistUri("source",uri); }
                else { outputTree=uri; persistUri("output",uri); }
                toast("Carpeta guardada");
            } else if(request==EXPORT_SHEET) {
                OutputStream out=getContentResolver().openOutputStream(uri,"w");
                if(out==null)throw new IllegalStateException("No se pudo crear planilla");
                try { writeExcel(out); } finally { out.close(); }
                toast("Planilla Excel exportada");
            }
        } catch(Exception e) { toast("Error: "+e.getMessage()); }
    }
    @Override protected void onDestroy() { ocrExecutor.shutdownNow(); super.onDestroy(); }

    private final class EditorView extends View {
        Bitmap bitmap; String price="";
        float boxX=.5f,boxY=.72f,boxW=.34f,boxH=.12f,downX,downY;
        final Paint imagePaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        final Paint boxPaint=new Paint(Paint.ANTI_ALIAS_FLAG),textPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF imageRect=new RectF(); boolean dragging;
        EditorView(){super(MainActivity.this);setLayerType(View.LAYER_TYPE_SOFTWARE,null);}
        void setBitmap(Bitmap b){bitmap=b;invalidate();}
        void setPrice(String p){price=p;invalidate();}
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
            if(!price.isEmpty()){
                RectF r=overlayRect();boxPaint.setStyle(Paint.Style.FILL);boxPaint.setColor(Color.WHITE);c.drawRect(r,boxPaint);
                boxPaint.setStyle(Paint.Style.STROKE);boxPaint.setColor(Color.rgb(180,30,70));boxPaint.setStrokeWidth(2);c.drawRect(r,boxPaint);
                textPaint.setColor(Color.BLACK);textPaint.setTextAlign(Paint.Align.CENTER);textPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                textPaint.setTextSize(Math.max(12,r.height()*.62f));c.drawText(price,r.centerX(),r.centerY()-(textPaint.ascent()+textPaint.descent())/2,textPaint);
            }
        }
        RectF overlayRect(){float x=imageRect.left+boxX*imageRect.width(),y=imageRect.top+boxY*imageRect.height();return new RectF(x,y,x+boxW*imageRect.width(),y+boxH*imageRect.height());}
        @Override public boolean onTouchEvent(MotionEvent e){
            if(bitmap==null||price.isEmpty())return false;
            if(e.getAction()==MotionEvent.ACTION_DOWN){dragging=overlayRect().contains(e.getX(),e.getY());downX=e.getX();downY=e.getY();return true;}
            if(e.getAction()==MotionEvent.ACTION_MOVE&&dragging){boxX=clamp(boxX+(e.getX()-downX)/Math.max(1,imageRect.width()),0,1-boxW);boxY=clamp(boxY+(e.getY()-downY)/Math.max(1,imageRect.height()),0,1-boxH);downX=e.getX();downY=e.getY();invalidate();return true;}
            if(e.getAction()==MotionEvent.ACTION_UP){dragging=false;return true;}return true;
        }
        Bitmap renderExport(String value){
            Bitmap copy=bitmap.copy(Bitmap.Config.ARGB_8888,true);Canvas c=new Canvas(copy);
            RectF r=new RectF(boxX*copy.getWidth(),boxY*copy.getHeight(),(boxX+boxW)*copy.getWidth(),(boxY+boxH)*copy.getHeight());
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.WHITE);c.drawRect(r,p);p.setColor(Color.BLACK);p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(r.height()*.62f);
            c.drawText(value,r.centerX(),r.centerY()-(p.ascent()+p.descent())/2,p);return copy;
        }
        float clamp(float v,float min,float max){return Math.max(min,Math.min(max,v));}
    }
}
