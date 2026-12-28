package com.geminis.priceeditor;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class MainActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 32, 24, 24);
        root.setGravity(Gravity.TOP);
        root.setBackgroundColor(Color.WHITE);
        TextView title = new TextView(this);
        title.setText("PriceEditor");
        title.setTextSize(26);
        title.setTextColor(Color.rgb(45, 35, 45));
        root.addView(title);
        TextView status = new TextView(this);
        status.setText("Base Android instalada. Importación de imágenes, OCR y clasificación visual se integrarán en los siguientes hitos.");
        status.setTextSize(16);
        status.setPadding(0, 24, 0, 24);
        root.addView(status);
        Button importButton = new Button(this);
        importButton.setText("Seleccionar imagen (próximamente)");
        importButton.setEnabled(false);
        root.addView(importButton);
        setContentView(root);
    }
}
