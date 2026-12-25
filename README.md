# ASPlayer

面向 ASMR 的本地音视频播放器，支持 Android 8.0 及以上版本。使用系统文件选择器打开媒体，音效在本机实时处理，原文件保持不变。

[下载测试版](https://github.com/1781415302/ASPlayer/releases) · [反馈问题](https://github.com/1781415302/ASPlayer/issues)

在 Releases 的 Assets 中下载 APK。测试版使用测试签名，首次试听前请先调低系统音量。

## 试听

先调低手机媒体音量。点「添加文件」，长按可多选。空队列导入后自动播放，继续添加会排到队尾。点「队列」可以选曲、移除文件或切换循环方式。

| 听到的问题 | 建议操作 |
| --- | --- |
| 开场讲话太响，耳语太轻 | 先用「舒适」，音量落差仍明显再试「深睡」 |
| 碰撞、咳嗽声太突出 | 峰值上限从默认的 −9 dBFS 降到 −12 dBFS |
| 持续低沉的电流声 | 将电流声消除切到「自动」，也可以分别试听 50 Hz、60 Hz |
| 麦克风沙沙声 | 从 6 dB 底噪抑制开始，必要时在只有底噪的片段点击「采集 3 秒底噪」 |
| 细微摩擦声变薄或出现水声 | 降低底噪抑制，恢复自动估计，或关闭低频过滤 |

手动采样分析接下来解码的约 3 秒，建议选择一段足够长的安静区间。跳转、切歌、调整滤波器或重建音频链路会清除样本。音效设置全局保存。原声模式关闭自定义处理，包括峰值保护。

开启「纯音频播放」可关闭视频轨道。进入后台也会停止视频解码，保留媒体通知和音频播放。定时停止按倒计时生效，最后 10 秒渐出并暂停。

## 播放与处理

- Kotlin、Compose、Media3 ExoPlayer 和 MediaSessionService。格式兼容性由 Media3 解封装能力及设备解码器决定。文件被移动或授权失效时，需要重新添加。
- 16 位 PCM 经 JNI 进入 C++ 引擎。关闭压缩音频直通和硬件音频卸载，避免播放绕过处理器。
- 低频高通、50/60 Hz 与前四次谐波范围内的陷波、立体声共享频谱掩码、短时 RMS 动态均衡、前瞻采样峰值限制。自动档从第一声道识别连续两个半秒窗口中的稳定工频。
- 48 kHz 下使用 1024 点变换和 512 帧步长。按原顺序输出音频帧，文件结尾排空剩余帧。峰值上限约束处理后的 PCM 样本，实际入耳声压取决于系统音量和耳机。

## 构建

使用 JDK 17、Android SDK 36、Build Tools 35.0.0、NDK 26.1.10909125 和 CMake 3.22.1。通过 Android Studio 打开项目或在 PowerShell 运行以下命令。

```powershell
.\gradlew.bat :app:assembleBeta :app:lintBeta
```

安装包位于 `app/build/outputs/apk/beta/app-beta.apk`，包含 arm64-v8a、armeabi-v7a 和 x86_64。Beta 构建关闭调试功能，使用本机 Android 调试密钥签名。使用不同签名的安装包无法直接覆盖安装。

使用 MinGW GCC 运行独立 DSP 测试，覆盖原声一致性、尾帧、突响、声道比例、工频检测、均衡及降噪。

```powershell
g++.exe -std=c++17 -O3 -static -Iapp/src/main/cpp tests/engine_test.cpp app/src/main/cpp/engine.cpp -o "$env:TEMP/asplayer-engine-test.exe"
& "$env:TEMP/asplayer-engine-test.exe"
```
