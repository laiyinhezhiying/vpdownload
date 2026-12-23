# PicVideoDown Android APK

原生 Kotlin 安卓应用，内置 `yt-dlp` + `ffmpeg`（通过 `youtubedl-android`）以及页面高清图集提取兜底，支持：
- **系统分享直达**：在小红书、微博、B站、抖音、快手、X、Instagram 里点“分享 -> 更多 -> PicVideoDown”即可自动带入链接。
- **自动保存至公共目录**：下载内容自动按平台分类存入手机 `Download/PicVideoDown/<平台>/` 并刷新相册。
- **一键在线更新引擎**：内置“更新引擎”按钮，平台接口变动时无需重新编译 APK。
- **支持 Cookies 与代理**：可从手机文件管理器导入 Netscape 格式 `cookies.txt` 并配置本地代理。

## 3 步通过 GitHub Actions 云端生成 APK（本机无需安装 Android SDK）

1. 在 GitHub 新建一个私有或公开仓库。
2. 在 `D:\AI\tool\picvideodown` 目录下执行：
   ```powershell
   git init
   git add .
   git commit -m "Add PicVideoDown Android app"
   git branch -M main
   git remote add origin <你的仓库地址>
   git push -u origin main
   ```
3. 打开 GitHub 仓库的 **Actions** 页面，等待 **Build Android APK** 任务跑完（约 2–3 分钟），在页面底部的 **Artifacts** 区域下载 `PicVideoDown-APK`，解压后把 `app-debug.apk` 传到手机直接安装即可。
