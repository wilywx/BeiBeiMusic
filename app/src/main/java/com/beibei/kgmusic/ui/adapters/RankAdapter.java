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

/** 榜单网格适配器。 */
public final class RankAdapter extends BaseAdapter {

    public interface OnItemClick {
        void onItemClick(KgApi.Rank item, int position);
    }

    private final Context ctx;
    private final List<KgApi.Rank> items;
    private final OnItemClick click;

    public RankAdapter(Context ctx, List<KgApi.Rank> items, OnItemClick click) {
        this.ctx = ctx;
        this.items = items;
        this.click = click;
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public KgApi.Rank getItem(int position) {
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
            convertView = LayoutInflater.from(ctx).inflate(R.layout.item_rank, parent, false);
            h = new ViewHolder();
            h.cover = (ImageView) convertView.findViewById(R.id.rank_cover);
            h.name = (TextView) convertView.findViewById(R.id.rank_name);
            convertView.setTag(h);
        } else {
            h = (ViewHolder) convertView.getTag();
        }
        KgApi.Rank r = items.get(position);
        h.name.setText(r.name);
        ImageLoader.get().load(r.coverUrl, 220, new ImageLoader.LoadCallback() {
            @Override
            public void onLoaded(android.graphics.Bitmap bmp) {
                h.cover.setImageBitmap(bmp);
            }
        });
        convertView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                click.onItemClick(r, position);
            }
        });
        return convertView;
    }

    private static final class ViewHolder {
        ImageView cover;
        TextView name;
    }
}
