package com.beibei.kgmusic.ui.adapters;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.net.ImageLoader;
import com.beibei.kgmusic.net.KgApi;

import java.util.List;

/** 歌单网格适配器。 */
public final class PlaylistAdapter extends BaseAdapter {

    public interface OnItemClick {
        void onItemClick(KgApi.Playlist item, int position);
    }

    private final Context ctx;
    private final List<KgApi.Playlist> items;
    private final OnItemClick click;

    public PlaylistAdapter(Context ctx, List<KgApi.Playlist> items, OnItemClick click) {
        this.ctx = ctx;
        this.items = items;
        this.click = click;
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public KgApi.Playlist getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder h;
        if (convertView == null) {
            convertView = LayoutInflater.from(ctx).inflate(R.layout.item_playlist, parent, false);
            h = new ViewHolder();
            h.cover = (ImageView) convertView.findViewById(R.id.pl_cover);
            h.name = (TextView) convertView.findViewById(R.id.pl_name);
            h.play = (TextView) convertView.findViewById(R.id.pl_play);
            convertView.setTag(h);
        } else {
            h = (ViewHolder) convertView.getTag();
        }
        KgApi.Playlist p = items.get(position);
        h.name.setText(p.name);
        h.play.setText(p.playCount > 0 ? playText(p.playCount) : "");
        ImageLoader.get().load(p.coverUrl, 220, new ImageLoader.LoadCallback() {
            @Override
            public void onLoaded(android.graphics.Bitmap bmp) {
                h.cover.setImageBitmap(bmp);
            }
        });
        convertView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                click.onItemClick(p, position);
            }
        });
        return convertView;
    }

    private static String playText(long n) {
        if (n >= 100_000_000) {
            return String.format("%.1f亿播放", n / 100_000_000.0);
        }
        if (n >= 10_000) {
            return String.format("%.0f万播放", n / 10_000.0);
        }
        return String.valueOf(n);
    }

    private static final class ViewHolder {
        ImageView cover;
        TextView name;
        TextView play;
    }
}
