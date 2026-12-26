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
import com.beibei.kgmusic.net.KwDirect;
import com.beibei.kgmusic.net.Song;

import java.util.List;

/** 歌曲列表适配器：封面 + 标题 + 歌手 + 时长。 */
public final class SongAdapter extends BaseAdapter {

    public interface OnSongClick {
        void onSongClick(Song song, int position);
    }

    private final Context ctx;
    private final List<Song> songs;
    private final OnSongClick click;

    public SongAdapter(Context ctx, List<Song> songs, OnSongClick click) {
        this.ctx = ctx;
        this.songs = songs;
        this.click = click;
    }

    @Override
    public int getCount() {
        return songs.size();
    }

    @Override
    public Song getItem(int position) {
        return songs.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder h;
        if (convertView == null) {
            convertView = LayoutInflater.from(ctx).inflate(R.layout.item_song, parent, false);
            h = new ViewHolder();
            h.cover = (ImageView) convertView.findViewById(R.id.song_cover);
            h.title = (TextView) convertView.findViewById(R.id.song_title);
            h.artist = (TextView) convertView.findViewById(R.id.song_artist);
            h.duration = (TextView) convertView.findViewById(R.id.song_duration);
            convertView.setTag(h);
        } else {
            h = (ViewHolder) convertView.getTag();
        }
        Song s = songs.get(position);
        h.title.setText(s.title);
        h.artist.setText(s.preview ? (s.artist + " · 试听") : s.artist);
        h.duration.setText(s.durationText());
        // 封面按行懒加载：只有真正绑定的可见行才会请求，滑到哪查到哪
        bindCover(h.cover, s);
        convertView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                click.onSongClick(s, position);
            }
        });
        return convertView;
    }

    /** 歌曲行封面：coverUrl 已有就直接下缩略图；为空则按 rid 现查封面 URL 再下。 */
    public static void bindCover(final ImageView cover, final Song s) {
        if (cover == null) {
            return;
        }
        if (s == null) {
            bindCoverUrl(cover, "", "");
            return;
        }
        final String tag = s.hash;
        final String url = s.coverUrl;
        bindCoverUrl(cover, tag, url);
        if (url != null && url.length() > 0) {
            return;
        }
        // 只有酷我曲目才用 KwDirect 现查封面（按歌曲自身来源判断，跨源收藏也能正确跳过）
        if (!Song.SRC_KW.equals(s.effectiveSource())) {
            return;
        }
                KwDirect.resolveCover(s, new KwDirect.CoverCb() {
            @Override
            public void onCover(String resolved) {
                if (resolved == null || resolved.length() == 0) {
                    return;
                }
                if (tag.equals(cover.getTag())) {
                    loadCoverBitmap(cover, tag, resolved);
                }
            }
        });
    }

    /** 已有封面 URL 的通用绑定（搜索页歌手/专辑/歌单行复用）：tag 相同保留旧图，不同先清空防错位。 */
    public static void bindCoverUrl(final ImageView cover, final String tag, final String url) {
        if (cover == null) {
            return;
        }
        if (!tag.equals(cover.getTag())) {
            cover.setTag(tag);
            cover.setImageDrawable(null);
        }
        if (url == null || url.length() == 0) {
            return;
        }
        loadCoverBitmap(cover, tag, url);
    }

    private static void loadCoverBitmap(final ImageView cover, final String tag, String url) {
        ImageLoader.get().load(url, 96, new ImageLoader.LoadCallback() {
            @Override
            public void onLoaded(android.graphics.Bitmap bmp) {
                if (bmp != null && tag.equals(cover.getTag())) {
                    cover.setImageBitmap(bmp);
                }
            }
        });
    }

    private static final class ViewHolder {
        ImageView cover;
        TextView title;
        TextView artist;
        TextView duration;
    }
}
