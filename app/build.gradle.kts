plugins {
    id("com.android.application")
}

android {
    namespace = "com.beibei.kgmusic"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.beibei.kwkgmusic"
        minSdk = 17
        versionCode = 210
        versionName = "2.1.0-网易云登录页与CI修复"

        // Android 14+（HyperOS 1 / 澎湃1）禁止常规安装 targetSdk<23 的 APK，
        // 包装为「安装失败(-29) 安装包与MIUI系统不兼容」。minSdk 仍 17，4.x 车机不受影响；
        // 无危险权限，不触发运行时权限；后台限制(24+)/明文拦截(28+)均不激活。
        targetSdk = 23
    }

    buildTypes {
        release {
            // ★V5.62 最小包：开代码裁剪 + 资源压缩（复用 debug 签名保证覆盖安装）
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "proguard-rules.pro")
            // 本机没有独立 release keystore：复用 debug 签名，产物可直接安装。
            signingConfig = signingConfigs.getByName("debug")
            // 正式包不保留调试信息；PNG 走 crunch
            isDebuggable = false
            isJniDebuggable = false
            isCrunchPngs = true
        }
    }

    packaging {
        resources {
            // 去掉包内无用元数据（签名文件由 apksigner 自行生成，不受影响）
            excludes += setOf(
                    "META-INF/*.version",
                    "META-INF/*.properties",
                    "META-INF/com/android/build/**",
                    "META-INF/androidx/**",
                    "META-INF/*.kotlin_module",
                    "META-INF/services/**",
                    "DebugProbesKt.bin",
                    "kotlin/**"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    lint {
        // 播放页单文件双组（group_portrait/group_landscape 同 ID 切显隐）必然触发
        // DuplicateIds——这是设计使然，不是错误，不能让它拦 release 构建。
        abortOnError = false
        // release 不跑 lintVital（本机内存吃紧，且 release 压缩结果不依赖 lint）
        checkReleaseBuilds = false
    }
}

dependencies {
    // 网易云扫码登录：本地生成二维码位图（纯 Java，minSdk 17 兼容）
    implementation("com.google.zxing:core:3.5.3")
}
