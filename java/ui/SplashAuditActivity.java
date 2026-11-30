package com.smoothcam.liquidglass.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.smoothcam.liquidglass.R;
import com.smoothcam.liquidglass.engine.HardwareAuditEngine;
import com.smoothcam.liquidglass.model.HardwareProfile;
import com.smoothcam.liquidglass.util.LanguageManager;
import com.smoothcam.liquidglass.util.PrefsManager;

import java.util.ArrayList;
import java.util.List;

public class SplashAuditActivity extends AppCompatActivity {
    private static final int REQ_PERMISSIONS = 5001;

    private ProgressBar progressAudit;
    private TextView txtAuditStage;
    private TextView txtAuditTier;
    private TextView txtCpuDetail;
    private TextView txtRamDetail;
    private TextView txtGyroDetail;
    private TextView txtLensDetail;

    private PrefsManager prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        LanguageManager.applySavedLocale(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash_audit);

        prefs = new PrefsManager(this);
        progressAudit = findViewById(R.id.progressAudit);
        txtAuditStage = findViewById(R.id.txtAuditStage);
        txtAuditTier = findViewById(R.id.txtAuditTier);
        txtCpuDetail = findViewById(R.id.txtCpuDetail);
        txtRamDetail = findViewById(R.id.txtRamDetail);
        txtGyroDetail = findViewById(R.id.txtGyroDetail);
        txtLensDetail = findViewById(R.id.txtLensDetail);

        boolean forceReaudit = getIntent().getBooleanExtra("force_reaudit", false);
        if (!forceReaudit && prefs.isFirstAuditDone() && hasRequiredPermissions()) {
            launchCameraMain();
            return;
        }

        if (hasRequiredPermissions()) {
            startHardwareAudit();
        } else {
            requestCameraPermissions();
        }
    }

    private boolean hasRequiredPermissions() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestCameraPermissions() {
        List<String> list = new ArrayList<>();
        list.add(Manifest.permission.CAMERA);
        list.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.READ_MEDIA_IMAGES);
            list.add(Manifest.permission.READ_MEDIA_VIDEO);
        } else {
            list.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        ActivityCompat.requestPermissions(this, list.toArray(new String[0]), REQ_PERMISSIONS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            startHardwareAudit();
        }
    }

    private void startHardwareAudit() {
        HardwareAuditEngine engine = new HardwareAuditEngine(this);
        engine.runAudit(new HardwareAuditEngine.AuditListener() {
            @Override
            public void onStageProgress(int stageIndex, int percent, String detail) {
                progressAudit.setProgress(percent);
                if (stageIndex == 0) {
                    txtAuditStage.setText(R.string.audit_stage_cpu);
                    txtCpuDetail.setText(detail);
                } else if (stageIndex == 1) {
                    txtAuditStage.setText(R.string.audit_stage_ram);
                    txtRamDetail.setText(detail);
                } else if (stageIndex == 2) {
                    txtAuditStage.setText(R.string.audit_stage_gyro);
                    txtGyroDetail.setText(detail);
                } else {
                    txtAuditStage.setText(R.string.audit_stage_lenses);
                    txtLensDetail.setText(detail);
                }
            }

            @Override
            public void onAuditCompleted(HardwareProfile profile) {
                prefs.saveHardwareProfile(profile);
                txtAuditTier.setText(profile.isAiFlagship()
                        ? getString(R.string.audit_result_ai)
                        : getString(R.string.audit_result_lite));
                progressAudit.postDelayed(() -> launchCameraMain(), 450);
            }
        });
    }

    private void launchCameraMain() {
        startActivity(new Intent(this, CameraMainActivity.class));
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }
}
