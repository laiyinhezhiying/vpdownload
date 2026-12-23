# 多平台图片 / 视频下载器

基于 `yt-dlp`（视频/音频流合并）+ `gallery-dl`（多图图集/图文混合）+ 本地 `ffmpeg` 构建，支持：
- **小红书**
- **微博**
- **B站**
- **抖音**
- **快手**
- **X (Twitter)**
- **Instagram**

## 安装依赖

```powershell
pip install -U -r requirements.txt
```

## 使用方式

### 1. 图形界面（推荐）
直接双击 `启动下载器.bat`，或运行：
```powershell
python gui.py
```
- 支持直接粘贴抖音/小红书/快手的整段分享文案，程序会自动提取其中的链接。
- 支持多行批量下载，默认按平台分类保存到 `downloads\<平台>\`。

### 2. 命令行
```powershell
python cli.py "<粘贴作品链接或分享文案>"
python cli.py "<粘贴作品链接>" --cookies cookies.txt --proxy 127.0.0.1:7890
```

## 常见问题与 Cookies 说明
- **登录墙 / 高清画质**：小红书、微博、抖音、Instagram、X 以及 B站 1080P+ 通常需要登录态。
  - 在界面中选择 `cookies.txt`（推荐用浏览器扩展 *Get cookies.txt LOCALLY* 导出 Netscape 格式），或直接选择 `firefox` / `edge` / `chrome` 自动读取。
  - 注：Windows 版 Chrome/Edge 较新版本启用了 App-Bound 加密，若自动读取报错，改用 `cookies.txt` 文件方式最稳定。
- **定期更新引擎**：各平台接口会不定期变动，遇到解析失败时运行 `pip install -U yt-dlp gallery-dl` 更新即可。
