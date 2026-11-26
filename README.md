# 图标工坊（HyperIconChanger）

一款专为 **小米 HyperOS（含 HyperOS 4 / 9259 新版 Rust + Flutter 桌面）** 设计的**零额外耗电、不修改原 APK** 的单应用自定义图标工具。

无需反编译或重打包目标应用，也不依赖常驻后台服务或 Xposed 持续 Hook，即可直接从相册选图替换任意应用的系统级显示图标。

## 核心特性

- **真正 0 额外耗电**：无 `Service`、无 `BroadcastReceiver`、无 `WorkManager`、无常驻进程，替换完成划掉后台即彻底零 CPU / 零内存占用。
- **不改动原 APK 与签名**：不触碰任何目标应用的安装包，不影响微信、银行类应用风控，也不影响应用商店正常更新。
- **原生适配 HyperOS 4 新桌面**：直击 `/data/system/theme/icons` 系统原生主题图标层，兼容基于 Rust + Flutter 的新版 `com.miui.home` 与系统通知栏/最近任务。
- **所见即所得图标编辑器**：
  - 直接从系统相册选图（支持透明 PNG、JPG、WebP）；
  - 支持 **HyperOS 连续曲率超椭圆（Squircle）**、保留原图透明、纯圆、小圆角 4 种形状；
  - 支持 **画面缩放（55% ~ 160%）**、水平/垂直微调、背景色填充（透明 / 纯白 / 纯黑 / 柔灰 / 自动边缘取色）；
  - 输出与 HyperOS 原生主题一致的 `256×256` 无损 RGBA PNG。
- **精准备份、一键还原与换主题重应用**：
  - 首次修改任意应用前自动备份该包原本的主题静态图标、动态图标（`fancy_icons`）与 `ai_icon`；
  - 支持随时单个还原或一键还原全部；
  - 切换小米系统主题后，点击顶部「**换主题后重应用**」即可一键恢复全部自定义图标。
- **原生 HyperOS 视觉**：基于 Jetpack Compose + [Miuix](https://github.com/compose-miuix-ui/miuix) 构建，自动适配浅色与深色模式，Release 包仅约 2.4 MB。

## 工作原理

HyperOS 桌面（`com.miui.home`）及 `miui.content.res.IconCustomizer` 优先从 `/data/system/theme/icons`（标准 ZIP 归档）读取 `res/drawable-xxhdpi/<包名>.png`。

1. 通过 Root 将当前 `/data/system/theme/icons` 复制到应用私有缓存（若当前为默认主题无该文件，则以 `/system/media/theme/default/icons` 或最小标准 `transform_config.xml` 为基底）。
2. 首次修改某个应用时，单独备份其原有静态图标、动态图标（`fancy_icons/<包名>/`）以及 `/data/system/theme/ai_icon/<包名>.png`。
3. 使用 Java 原生流式 ZIP 重建（约 60 ms 完成 16 MB 主题包无损更新），并以 `STORED` 模式写入新的 `256×256` PNG，同时清理冲突的动态图标与旧缓存。
4. 通过临时文件原子替换回 `/data/system/theme/icons`，并精确恢复 `system_theme:system_theme` 属主、`0755` 权限及 `u:object_r:theme_data_file:s0:c512,c768` SELinux 上下文。
5. 按需执行 `am force-stop com.miui.home` 刷新桌面，新图标立即生效。

## 环境要求

- 小米 / Redmi 手机，运行 HyperOS（已在 Xiaomi 17 Pro Max / HyperOS 4 / `com.miui.home` 9259 实测通过）
- 已获取 Root 权限（KernelSU / SukiSU / Magisk / APatch）

## 使用步骤

1. 在 [Releases](../../releases) 下载最新 `HyperIconChanger-v1.0.0.apk` 并安装。
2. 在 Root 管理器（如 KernelSU / SukiSU / Magisk）中为「**图标工坊**」授予 Root 权限。
3. 打开「图标工坊」，确认右上角显示绿色「**Root 已就绪**」。
4. 搜索并点击任意应用 → 「**从相册选择图片**」→ 调整形状、缩放或背景色 → 点击「**应用此图标**」。
   - 若计划连续修改多个图标，可先关闭编辑页的「应用后立即刷新桌面」，全部修改完毕后回首页点一次「**刷新桌面**」。

## 本地编译

环境要求：JDK 17 + Android SDK（`compileSdk = 37`）。

```bash
# 编译 Debug 包
./gradlew :app:assembleDebug

# 编译 Release 签名包（方式一：在根目录创建 signing.properties；方式二：通过 -P 参数传入）
./gradlew :app:assembleRelease \
  -PreleaseStoreFile=your.jks \
  -PreleaseStorePassword=your_store_pass \
  -PreleaseKeyAlias=your_alias \
  -PreleaseKeyPassword=your_key_pass
```

`signing.properties` 示例（已加入 `.gitignore`，不会被提交）：

```properties
releaseStoreFile=your.jks
releaseStorePassword=your_store_pass
releaseKeyAlias=your_alias
releaseKeyPassword=your_key_pass
```

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
