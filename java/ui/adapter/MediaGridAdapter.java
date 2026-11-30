package com.smoothcam.liquidglass.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.smoothcam.liquidglass.R;
import com.smoothcam.liquidglass.engine.LibraryMediaStore;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MediaGridAdapter extends RecyclerView.Adapter<MediaGridAdapter.MediaHolder> {
    public interface OnItemClickListener {
        void onItemClick(LibraryMediaStore.MediaItem item);
    }

    private final Context context;
    private final List<LibraryMediaStore.MediaItem> items;
    private final OnItemClickListener listener;
    private final SimpleDateFormat fmt = new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault());

    public MediaGridAdapter(Context context, List<LibraryMediaStore.MediaItem> items, OnItemClickListener listener) {
        this.context = context;
        this.items = items;
        this.listener = listener;
    }

    @NonNull
    @Override
    public MediaHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_media_grid, parent, false);
        return new MediaHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull MediaHolder holder, int position) {
        LibraryMediaStore.MediaItem item = items.get(position);
        holder.thumb.setImageURI(item.uri);
        holder.typeBadge.setText(item.isVideo ? "VIDEO" : "PHOTO");
        holder.metaText.setText(fmt.format(new Date(item.dateTakenMs)));
        holder.itemView.setOnClickListener(v -> listener.onItemClick(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class MediaHolder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView typeBadge;
        final TextView metaText;

        MediaHolder(@NonNull View itemView) {
            super(itemView);
            thumb = itemView.findViewById(R.id.imgMediaThumb);
            typeBadge = itemView.findViewById(R.id.txtMediaType);
            metaText = itemView.findViewById(R.id.txtMediaDate);
        }
    }
}
