# ★V1.12 极致压缩：原「com.beibei.kgmusic.** 全 keep」(V5.62) 改为只保运行必需项，
# 其余全部交给 R8 完整模式裁剪/混淆/内联/重打包。

# manifest 声明的组件：系统按类名实例化（AGP 已自动生成，此处显式兜底）
-keep class com.beibei.kgmusic.KaApp { <init>(); }
-keep class com.beibei.kgmusic.player.MusicService { <init>(); }
-keep class com.beibei.kgmusic.player.MediaButtonReceiver { <init>(); }
-keep class com.beibei.kgmusic.player.BootReceiver { <init>(); }

# XML 布局 inflate 的自定义 View：保留类名和三个标准构造
-keepclasseswithmembers class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Serializable：Song / KgApi.Playlist 走 Java 序列化（Intent、PlaybackStore 落盘），
# 保留类名 + 字段名 + 固定 serialVersionUID（源码已加），升级后旧现场仍能反序列化
-keepnames class com.beibei.kgmusic.net.Song
-keepnames class com.beibei.kgmusic.net.KgApi$Playlist
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# 正式包不输出日志：KLog 调用连同拼接字符串一起裁掉（精确列方法，别碰 Object 成员）
-assumenosideeffects class com.beibei.kgmusic.util.KLog {
    public static void d(java.lang.String, java.lang.String);
    public static void i(java.lang.String, java.lang.String);
    public static void w(java.lang.String, java.lang.String);
    public static void e(java.lang.String, java.lang.String);
    public static void e(java.lang.String, java.lang.String, java.lang.Throwable);
}

# 系统提供 org.json / XmlPullParser
-dontwarn org.json.**
-dontwarn org.xmlpull.**
