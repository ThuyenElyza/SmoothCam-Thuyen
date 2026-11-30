package com.smoothcam.liquidglass.ui;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

import com.smoothcam.liquidglass.R;
import com.smoothcam.liquidglass.model.CameraSessionState;
import com.smoothcam.liquidglass.model.HardwareProfile;
import com.smoothcam.liquidglass.model.StabilizationMode;
import com.smoothcam.liquidglass.util.LanguageManager;
import com.smoothcam.liquidglass.util.PrefsManager;

public class SettingsActivity extends AppCompatActivity {
    private PrefsManager prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        LanguageManager.applySavedLocale(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        prefs = new PrefsManager(this);

        findViewById(R.id.btnBackSettings).setOnClickListener(v -> finish());

        // Hardware Processing Tier (AI Flagship vs Lite)
        SwitchCompat switchAiTier = findViewById(R.id.switchAiTier);
        switchAiTier.setChecked(prefs.getEffectiveProcessingTier() == HardwareProfile.ProcessingTier.AI_FLAGSHIP);
        switchAiTier.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.setProcessingTierOverride(isChecked
                        ? HardwareProfile.ProcessingTier.AI_FLAGSHIP.name()
                        : HardwareProfile.ProcessingTier.LITE_BALANCED.name()));

        // Assistive Tools (Grid, Leveler, Histogram) & Watermark
        SwitchCompat switchGrid = findViewById(R.id.switchGrid);
        SwitchCompat switchLeveler = findViewById(R.id.switchLeveler);
        SwitchCompat switchHistogram = findViewById(R.id.switchHistogram);
        SwitchCompat switchWatermark = findViewById(R.id.switchWatermark);

        switchGrid.setChecked(prefs.isShowGrid());
        switchLeveler.setChecked(prefs.isShowLeveler());
        switchHistogram.setChecked(prefs.isShowHistogram());
        switchWatermark.setChecked(prefs.isWatermarkEnabled());

        switchGrid.setOnCheckedChangeListener((v, checked) -> prefs.setShowGrid(checked));
        switchLeveler.setOnCheckedChangeListener((v, checked) -> prefs.setShowLeveler(checked));
        switchHistogram.setOnCheckedChangeListener((v, checked) -> prefs.setShowHistogram(checked));
        switchWatermark.setOnCheckedChangeListener((v, checked) -> prefs.setWatermarkEnabled(checked));

        // Liquid Glass Clarity Slider
        SeekBar seekClarity = findViewById(R.id.seekGlassClarity);
        TextView txtClarityVal = findViewById(R.id.txtGlassClarityVal);
        seekClarity.setProgress(prefs.getGlassClarity());
        txtClarityVal.setText(prefs.getGlassClarity() + "%");
        seekClarity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int clamped = Math.max(30, progress);
                prefs.setGlassClarity(clamped);
                txtClarityVal.setText(clamped + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        // Default Stabilization Preset
        Button btnDefaultStab = findViewById(R.id.btnDefaultStab);
        btnDefaultStab.setText(prefs.getStabilizationMode().getLabelRes());
        btnDefaultStab.setOnClickListener(v -> {
            StabilizationMode[] all = StabilizationMode.values();
            StabilizationMode next = all[(prefs.getStabilizationMode().ordinal() + 1) % all.length];
            prefs.setStabilizationMode(next);
            btnDefaultStab.setText(next.getLabelRes());
        });

        // Zoom Curve Preset
        Button btnZoomCurve = findViewById(R.id.btnZoomCurve);
        btnZoomCurve.setText(prefs.getZoomCurve().name());
        btnZoomCurve.setOnClickListener(v -> {
            CameraSessionState.ZoomCurve[] all = CameraSessionState.ZoomCurve.values();
            CameraSessionState.ZoomCurve next = all[(prefs.getZoomCurve().ordinal() + 1) % all.length];
            prefs.setZoomCurve(next);
            btnZoomCurve.setText(next.name());
        });

        // Bilingual Language Toggle
        Button btnLang = findViewById(R.id.btnSettingsLanguage);
        btnLang.setText("vi".equals(prefs.getLocale()) ? R.string.lang_vi : R.string.lang_en);
        btnLang.setOnClickListener(v -> {
            LanguageManager.toggleLocale(this);
            recreate();
        });

        // Re-run First-Launch Hardware Audit & Diagnostics Report
        findViewById(R.id.btnRerunAudit).setOnClickListener(v -> {
            Intent i = new Intent(this, SplashAuditActivity.class);
            i.putExtra("force_reaudit", true);
            startActivity(i);
        });

        findViewById(R.id.btnOpenDiagnostics).setOnClickListener(v ->
                startActivity(new Intent(this, DiagnosticsReportActivity.class)));

        findViewById(R.id.btnOpenUpdateCenter).setOnClickListener(v ->
                startActivity(new Intent(this, UpdateCenterActivity.class)));
    }
}
