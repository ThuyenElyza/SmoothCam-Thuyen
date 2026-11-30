package com.smoothcam.liquidglass.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.smoothcam.liquidglass.R;
import com.smoothcam.liquidglass.util.LanguageManager;

public class UpdateCenterActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        LanguageManager.applySavedLocale(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_update_center);

        findViewById(R.id.btnBackUpdate).setOnClickListener(v -> finish());

        findViewById(R.id.btnJoinTelegramGroup).setOnClickListener(v ->
                openExternalUrl("https://t.me/smoothcam1"));

        findViewById(R.id.btnJoinTelegramChannel).setOnClickListener(v ->
                openExternalUrl("https://t.me/smoothcam"));
    }

    private void openExternalUrl(String url) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }
}
