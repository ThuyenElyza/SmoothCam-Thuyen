package com.smoothcam.liquidglass.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.smoothcam.liquidglass.R;
import com.smoothcam.liquidglass.engine.LibraryMediaStore;
import com.smoothcam.liquidglass.ui.adapter.MediaGridAdapter;
import com.smoothcam.liquidglass.util.LanguageManager;

import java.util.List;

public class GalleryLibraryActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        LanguageManager.applySavedLocale(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gallery_library);

        ImageButton btnBack = findViewById(R.id.btnBackLibrary);
        RecyclerView recycler = findViewById(R.id.recyclerLibrary);
        TextView txtEmpty = findViewById(R.id.txtLibraryEmpty);

        btnBack.setOnClickListener(v -> finish());
        recycler.setLayoutManager(new GridLayoutManager(this, 3));

        List<LibraryMediaStore.MediaItem> items = LibraryMediaStore.querySmoothCamMedia(this);
        if (items.isEmpty()) {
            txtEmpty.setVisibility(View.VISIBLE);
            recycler.setVisibility(View.GONE);
        } else {
            txtEmpty.setVisibility(View.GONE);
            recycler.setVisibility(View.VISIBLE);
            recycler.setAdapter(new MediaGridAdapter(this, items, item -> {
                Intent viewIntent = new Intent(Intent.ACTION_VIEW);
                viewIntent.setDataAndType(item.uri, item.isVideo ? "video/*" : "image/*");
                viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(viewIntent, item.displayName));
            }));
        }
    }
}
