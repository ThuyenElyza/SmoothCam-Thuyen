package com.smoothcam.liquidglass.ui;

import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.smoothcam.liquidglass.R;
import com.smoothcam.liquidglass.model.HardwareProfile;
import com.smoothcam.liquidglass.util.LanguageManager;
import com.smoothcam.liquidglass.util.PrefsManager;

public class DiagnosticsReportActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        LanguageManager.applySavedLocale(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diagnostics_report);

        findViewById(R.id.btnBackDiagnostics).setOnClickListener(v -> finish());

        HardwareProfile profile = new PrefsManager(this).getHardwareProfile();
        String report = profile.toReportText();

        TextView txtReport = findViewById(R.id.txtDiagnosticsReport);
        txtReport.setText(report);

        findViewById(R.id.btnExportDiagnostics).setOnClickListener(v -> {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_SUBJECT, "SmoothCam v5.0 Hardware Capability Report");
            share.putExtra(Intent.EXTRA_TEXT, report);
            startActivity(Intent.createChooser(share, getString(R.string.diag_export_btn)));
        });
    }
}
