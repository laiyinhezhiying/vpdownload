import json
import os
import re
import shutil
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, List, Optional, Tuple
from urllib.parse import urlparse


BASE_DIR = Path(__file__).resolve().parent
DEFAULT_DOWNLOAD_DIR = BASE_DIR / "downloads"
CONFIG_PATH = BASE_DIR / "config.json"

PLATFORM_RULES: List[Tuple[str, List[str]]] = [
    ("xiaohongshu", ["xiaohongshu", "xhslink"]),
    ("weibo", ["weibo", "t.cn"]),
    ("bilibili", ["bilibili", "b23.tv", "bili2233"]),
    ("douyin", ["douyin", "iesdouyin"]),
    ("kuaishou", ["kuaishou", "chenzhongtech"]),
    ("x", ["x.com", "twitter", "t.co"]),
    ("instagram", ["instagram", "instagr.am"]),
]

PLATFORM_LABELS = {
    "xiaohongshu": "小红书",
    "weibo": "微博",
    "bilibili": "B站",
    "douyin": "抖音",
    "kuaishou": "快手",
    "x": "X (Twitter)",
    "instagram": "Instagram",
    "other": "其他",
}

# 默认更适合先用 gallery-dl 的平台（图文/多图/混合内容居多）
GALLERY_FIRST_PLATFORMS = {"xiaohongshu", "weibo", "x", "instagram"}


@dataclass
class DownloadOptions:
    output_dir: str = str(DEFAULT_DOWNLOAD_DIR)
    mode: str = "auto"  # auto | video | gallery
    quality: str = "best"  # best | 1080p | 720p | audio
    cookie_source: str = "none"  # none | file | edge | chrome | firefox | brave
    cookie_file: str = ""
    proxy: str = ""
    organize_by_platform: bool = True


def load_config() -> dict:
    if CONFIG_PATH.exists():
        try:
            return json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
        except Exception:
            pass
    return {
        "output_dir": str(DEFAULT_DOWNLOAD_DIR),
        "mode": "auto",
        "quality": "best",
        "cookie_source": "none",
        "cookie_file": "",
        "proxy": "",
        "organize_by_platform": True,
    }


def save_config(cfg: dict) -> None:
    CONFIG_PATH.write_text(
        json.dumps(cfg, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )


def extract_urls(raw_text: str) -> List[str]:
    """从粘贴文本（含抖音/小红书/快手分享文案）中自动提取去重后的链接列表。"""
    scheme = "https?" + "://"
    pattern = re.compile(scheme + r"[^\s\"'<>，。！？、；：【】（）()]+")
    found = pattern.findall(raw_text or "")
    cleaned: List[str] = []
    seen = set()
    for url in found:
        url = url.rstrip(".,;:!?)]}，。；：！？）】")
        if url and url not in seen:
            seen.add(url)
            cleaned.append(url)
    return cleaned


def detect_platform(url: str) -> str:
    host = (urlparse(url).netloc or url).lower()
    for key, keywords in PLATFORM_RULES:
        if any(k in host for k in keywords):
            return key
    return "other"


def normalize_proxy(proxy: str) -> str:
    value = proxy.strip()
    if not value:
        return ""
    if "://" not in value:
        return "http" + "://" + value
    return value


def check_dependencies() -> dict:
    """检查 yt-dlp、gallery-dl 和 ffmpeg 是否可用。"""
    return {
        "yt_dlp": _module_available("yt_dlp"),
        "gallery_dl": _module_available("gallery_dl"),
        "ffmpeg": shutil.which("ffmpeg") is not None,
    }


def _module_available(module_name: str) -> bool:
    try:
        __import__(module_name)
        return True
    except ImportError:
        return False


class MediaDownloader:
    def __init__(
        self,
        log_callback: Optional[Callable[[str], None]] = None,
    ):
        self.log_callback = log_callback or (lambda msg: print(msg, flush=True))
        self._current_proc: Optional[subprocess.Popen] = None
        self._cancelled = False

    def log(self, message: str) -> None:
        self.log_callback(message)

    def cancel(self) -> None:
        self._cancelled = True
        if self._current_proc and self._current_proc.poll() is None:
            try:
                self._current_proc.terminate()
            except Exception:
                pass

    def reset_cancel(self) -> None:
        self._cancelled = False

    def _target_dir(self, options: DownloadOptions, platform: str) -> Path:
        base = Path(options.output_dir or DEFAULT_DOWNLOAD_DIR)
        if options.organize_by_platform:
            base = base / platform
        base.mkdir(parents=True, exist_ok=True)
        return base

    def _build_ytdlp_cmd(self, url: str, target_dir: Path, options: DownloadOptions) -> List[str]:
        cmd = [
            sys.executable,
            "-m",
            "yt_dlp",
            "--no-warnings",
            "--newline",
            "--merge-output-format",
            "mp4",
            "-P",
            str(target_dir),
            "-o",
            "%(uploader|unknown)s_%(title).60s_%(id)s.%(ext)s",
        ]

        if options.quality == "1080p":
            cmd += ["-f", "bv*[height<=1080]+ba/b[height<=1080]/best"]
        elif options.quality == "720p":
            cmd += ["-f", "bv*[height<=720]+ba/b[height<=720]/best"]
        elif options.quality == "audio":
            cmd += ["-x", "--audio-format", "mp3", "--audio-quality", "0"]
        else:
            cmd += ["-f", "bv*+ba/best"]

        proxy = normalize_proxy(options.proxy)
        if proxy:
            cmd += ["--proxy", proxy]

        if options.cookie_source == "file" and options.cookie_file.strip():
            cmd += ["--cookies", options.cookie_file.strip()]
        elif options.cookie_source in {"edge", "chrome", "firefox", "brave"}:
            cmd += ["--cookies-from-browser", options.cookie_source]

        cmd.append(url)
        return cmd

    def _build_gallerydl_cmd(self, url: str, target_dir: Path, options: DownloadOptions) -> List[str]:
        cmd = [
            sys.executable,
            "-m",
            "gallery_dl",
            "-d",
            str(target_dir),
        ]

        proxy = normalize_proxy(options.proxy)
        if proxy:
            cmd += ["--proxy", proxy]

        if options.cookie_source == "file" and options.cookie_file.strip():
            cmd += ["--cookies", options.cookie_file.strip()]
        elif options.cookie_source in {"edge", "chrome", "firefox", "brave"}:
            cmd += ["--cookies-from-browser", options.cookie_source]

        cmd.append(url)
        return cmd

    def _run_subprocess(self, cmd: List[str], engine_name: str) -> bool:
        if self._cancelled:
            return False

        self.log(f"[{engine_name}] 启动任务...")
        creationflags = 0
        if os.name == "nt":
            creationflags = subprocess.CREATE_NO_WINDOW

        env = os.environ.copy()
        env["PYTHONIOENCODING"] = "utf-8"

        try:
            proc = subprocess.Popen(
                cmd,
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                text=True,
                encoding="utf-8",
                errors="replace",
                env=env,
                creationflags=creationflags,
            )
            self._current_proc = proc
            assert proc.stdout is not None
            for line in proc.stdout:
                if self._cancelled:
                    proc.terminate()
                    return False
                stripped = line.strip()
                if stripped:
                    self.log(f"  {stripped}")
            ret = proc.wait()
            self._current_proc = None
            return ret == 0
        except FileNotFoundError:
            self.log(f"[{engine_name}] 未找到可执行环境，请先安装依赖。")
            return False
        except Exception as exc:
            self.log(f"[{engine_name}] 执行异常: {exc}")
            return False

    def download_one(self, url: str, options: DownloadOptions) -> bool:
        platform = detect_platform(url)
        label = PLATFORM_LABELS.get(platform, platform)
        target_dir = self._target_dir(options, platform)
        self.log(f"\n=== 开始处理 [{label}] {url} ===")
        self.log(f"保存目录: {target_dir}")

        if options.mode == "video":
            order = ["yt-dlp"]
        elif options.mode == "gallery":
            order = ["gallery-dl"]
        else:
            if platform in GALLERY_FIRST_PLATFORMS:
                order = ["gallery-dl", "yt-dlp"]
            else:
                order = ["yt-dlp", "gallery-dl"]

        for idx, engine in enumerate(order):
            if self._cancelled:
                self.log("任务已取消。")
                return False

            cmd = (
                self._build_ytdlp_cmd(url, target_dir, options)
                if engine == "yt-dlp"
                else self._build_gallerydl_cmd(url, target_dir, options)
            )
            ok = self._run_subprocess(cmd, engine)
            if ok:
                self.log(f"[完成] [{label}] 下载成功 ({engine})")
                return True
            if idx < len(order) - 1 and not self._cancelled:
                self.log(f"[切换] {engine} 未能完成，尝试使用备用引擎 {order[idx + 1]}...")

        if not self._cancelled:
            self.log(f"[失败] [{label}] 下载失败。如遇登录墙/风控，请配置 Cookies 或代理后重试。")
        return False

    def download_batch(
        self,
        urls: List[str],
        options: DownloadOptions,
        progress_callback: Optional[Callable[[int, int], None]] = None,
    ) -> Tuple[int, int]:
        self.reset_cancel()
        success = 0
        total = len(urls)
        for i, url in enumerate(urls, start=1):
            if self._cancelled:
                break
            if progress_callback:
                progress_callback(i, total)
            if self.download_one(url, options):
                success += 1
        return success, total
