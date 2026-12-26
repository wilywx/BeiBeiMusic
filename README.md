# 贝贝音乐 KWKG

Android 4.2+（minSdk 17）通用音乐播放器，四音源**纯本地直连**（无远程 API / 无第三方代理）。

**一套 APK 适配多种设备，已实测：**

- Android 4 盒子 + 遥控器
- 手机竖屏
- 车机横屏

## 预览

| 首页（手机竖屏 / 横屏） | 播放页（动态歌词 + 氛围背景） |
| --- | --- |
| ![首页](docs/screenshots/home.png) | ![播放页](docs/screenshots/player.png) |

- 包名：`com.beibei.kwkgmusic`
- 版本：`2.1.0`（versionCode 210）
- minSdk 17 / targetSdk 23 / compileSdk 34
- 语言：Java + 原生 Android View（无 AndroidX）

## 音源

| 音源 | 说明 | 实现 |
| --- | --- | --- |
| 酷我（免登陆） | 默认音源，搜索 / 榜单 / 歌单 / 歌词 | `net/KwDirect.java` |
| 酷狗（需登陆，自动签VIP） | 扫码或短信登录，自动签到 / VIP | `net/KgDirect.java` |
| 汽水（免登陆，场景模式） | 首页场景模式 + 搜索，SVIP 仅 30~60 秒试听 | `net/QishuiDirect.java` |
| 网易云（登录同步歌单） | 匿名可搜索/榜单/歌词/免费取流；扫码或 Cookie 登录后解锁每日推荐、我的歌单 | `net/WyDirect.java` |

- 本地收藏对四个音源全部可见、可播放。
- 搜索页可临时切换四个音源重新搜索。
- 设置页可切换音源；酷狗代理地址与远程解析已移除，全部本地直连。

## 构建

需要 JDK 17+ 与 Android SDK（compileSdk 34）。

1. 新建 `local.properties`（或设置环境变量 `ANDROID_HOME`）：

```properties
sdk.dir=I\:\\Android\\Sdk
```

2. 构建正式包（R8 裁剪 + 资源压缩，复用 debug 签名）：

```bash
export JAVA_HOME=/path/to/jdk
./gradlew --no-daemon clean assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`

## 发布 Release（自动构建）

仓库配置了 GitHub Actions：推送 `v*` 标签后自动构建正式包并创建 Release、上传 APK 附件。

```bash
git tag v2.0.9
git push origin v2.0.9
```

工作流位于 `.github/workflows/release.yml`；签名使用仓库 Secret `DEBUG_KEYSTORE_BASE64`（还原到 `~/.android/debug.keystore`），保证 CI 产物与本机 debug 签名一致、可覆盖安装。

依赖：`com.google.zxing:core:3.5.3`（扫码登录本地生成二维码，来自 mavenCentral，首次构建需联网或已有 Gradle 缓存）。

## 目录结构

```
app/src/main/java/com/beibei/kgmusic/
├── KaApp.java                  应用入口
├── data/                       Prefs、FavStore、FavPlaylistStore、HistoryStore
├── net/                        KwDirect / KgDirect / QishuiDirect / WyDirect、KgApi、Song、ImageLoader、Json、LrcParser
├── player/                     MusicService、SignAlarm / SignHelper / SignReceiver、悬浮歌词、通知控制
└── ui/                         TvHomeActivity、SongListActivity、PlayerActivity、LoginActivity、SettingsActivity 等
```

## 更新说明

### V2.1.0
- 修复网易云音源下登录页仍显示「登录态迁移（KGKG1 酷狗登录态串）」卡片的问题；网易云下隐藏整张迁移卡。
- 修复网易云下点「点我刷新二维码」误走酷狗扫码接口的问题，改为重新获取网易云二维码。
- GitHub Actions 自动发布：固定 ANDROID_USER_HOME 使用仓库 Secret 中的 debug keystore（CI 与本地签名一致），Release 附件改英文名（GitHub 会剥掉附件名中的中文）。

### V2.0.9
- 新增第四音源网易云（`WyDirect`）：eapi 加密、设备指纹、Cookie 合并、两轮取流 + stagefright 预检（规避 CDN 403）、搜索/热搜/歌单/榜单/专辑/歌手/歌词、zxing 扫码登录与粘贴 Cookie 登录。
- `KgApi`、首页、搜索页、登录页、设置页全面支持四音源；设置页音源名称统一为：酷我（免登陆）/ 酷狗（需登陆，自动签VIP）/ 汽水（免登陆，场景模式）/ 网易云（登录同步歌单）。
- 移除全部远程 API：删除 `KgRemote` 与 `KgClient` 代理实现（仅保留 `KgException` 异常类），`Prefs` 移除远程解析开关与代理地址，设置页删除「远程 PHP 解析」「酷狗代理地址」。
- 图标改为单一红色贝贝音乐图标（仅 `mipmap-xhdpi/ic_launcher.png`）。
- 修复大播放器页切下一曲后收藏按钮仍亮的问题。

### V2.0.8
- 本地收藏对全音源可见可播；搜索页支持在四个音源之间临时切换。

详细改动见 `docs/修改说明-V2.0.9.md`。

## 说明

- 所有音源接口均为对应平台的非官方接口，可能随时变更或风控；仅供学习交流使用。
- 本项目不包含任何商业内容，请勿用于商业用途。
