import os
import threading
import tkinter as tk
from pathlib import Path
from tkinter import filedialog, messagebox, scrolledtext, ttk

from downloader import (
    DEFAULT_DOWNLOAD_DIR,
    DownloadOptions,
    MediaDownloader,
    check_dependencies,
    extract_urls,
    load_config,
    save_config,
)


class DownloaderApp:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("多平台图片/视频下载器 (小红书 / 微博 / B站 / 抖音 / 快手 / X / Instagram)")
        self.root.geometry("900x700")
        self.root.minsize(780, 620)

        self.cfg = load_config()
        self.downloader = MediaDownloader(log_callback=self._log_threadsafe)
        self.worker_thread = None

        self._build_ui()
        self._check_env_banner()

    def _build_ui(self):
        main = ttk.Frame(self.root, padding=12)
        main.pack(fill=tk.BOTH, expand=True)

        # 环境状态栏
        self.env_var = tk.StringVar(value="正在检查运行环境...")
        env_label = ttk.Label(main, textvariable=self.env_var, foreground="#2563eb")
        env_label.pack(anchor=tk.W, pady=(0, 8))

        # 链接输入区
        url_header = ttk.Frame(main)
        url_header.pack(fill=tk.X)
        ttk.Label(
            url_header,
            text="粘贴链接或分享文案（支持批量，每行一个，自动提取链接）：",
            font=("Microsoft YaHei UI", 10, "bold"),
        ).pack(side=tk.LEFT)
        ttk.Button(url_header, text="清空", width=8, command=self._clear_urls).pack(side=tk.RIGHT)

        self.url_text = scrolledtext.ScrolledText(main, height=7, font=("Consolas", 10))
        self.url_text.pack(fill=tk.X, pady=(4, 10))

        # 参数配置区
        opts = ttk.LabelFrame(main, text="下载设置", padding=10)
        opts.pack(fill=tk.X, pady=(0, 10))

        # 第一行：保存目录
        row1 = ttk.Frame(opts)
        row1.pack(fill=tk.X, pady=3)
        ttk.Label(row1, text="保存目录：", width=10).pack(side=tk.LEFT)
        self.dir_var = tk.StringVar(value=self.cfg.get("output_dir", str(DEFAULT_DOWNLOAD_DIR)))
        ttk.Entry(row1, textvariable=self.dir_var).pack(side=tk.LEFT, fill=tk.X, expand=True, padx=(0, 6))
        ttk.Button(row1, text="选择...", width=8, command=self._choose_dir).pack(side=tk.LEFT, padx=(0, 4))
        ttk.Button(row1, text="打开目录", width=10, command=self._open_dir).pack(side=tk.LEFT)

        # 第二行：模式 & 画质 & 按平台分类
        row2 = ttk.Frame(opts)
        row2.pack(fill=tk.X, pady=3)
        ttk.Label(row2, text="下载模式：", width=10).pack(side=tk.LEFT)
        self.mode_var = tk.StringVar(value=self.cfg.get("mode", "auto"))
        mode_combo = ttk.Combobox(
            row2,
            textvariable=self.mode_var,
            state="readonly",
            width=18,
            values=["auto", "video", "gallery"],
        )
        mode_combo.pack(side=tk.LEFT, padx=(0, 14))

        ttk.Label(row2, text="视频画质：", width=10).pack(side=tk.LEFT)
        self.quality_var = tk.StringVar(value=self.cfg.get("quality", "best"))
        quality_combo = ttk.Combobox(
            row2,
            textvariable=self.quality_var,
            state="readonly",
            width=14,
            values=["best", "1080p", "720p", "audio"],
        )
        quality_combo.pack(side=tk.LEFT, padx=(0, 14))

        self.organize_var = tk.BooleanVar(value=self.cfg.get("organize_by_platform", True))
        ttk.Checkbutton(row2, text="按平台自动分子目录", variable=self.organize_var).pack(side=tk.LEFT)

        # 第三行：Cookies 配置
        row3 = ttk.Frame(opts)
        row3.pack(fill=tk.X, pady=3)
        ttk.Label(row3, text="Cookies：", width=10).pack(side=tk.LEFT)
        self.cookie_src_var = tk.StringVar(value=self.cfg.get("cookie_source", "none"))
        cookie_combo = ttk.Combobox(
            row3,
            textvariable=self.cookie_src_var,
            state="readonly",
            width=14,
            values=["none", "file", "firefox", "edge", "chrome", "brave"],
        )
        cookie_combo.pack(side=tk.LEFT, padx=(0, 8))

        self.cookie_file_var = tk.StringVar(value=self.cfg.get("cookie_file", ""))
        ttk.Entry(row3, textvariable=self.cookie_file_var).pack(side=tk.LEFT, fill=tk.X, expand=True, padx=(0, 6))
        ttk.Button(row3, text="选择 cookies.txt", width=16, command=self._choose_cookie_file).pack(side=tk.LEFT)

        # 第四行：代理
        row4 = ttk.Frame(opts)
        row4.pack(fill=tk.X, pady=3)
        ttk.Label(row4, text="代理地址：", width=10).pack(side=tk.LEFT)
        self.proxy_var = tk.StringVar(value=self.cfg.get("proxy", ""))
        ttk.Entry(row4, textvariable=self.proxy_var, width=32).pack(side=tk.LEFT, padx=(0, 10))
        ttk.Label(
            row4,
            text="可选，直接填 127.0.0.1:7890（访问 X / Instagram 时按需填写）",
            foreground="#64748b",
        ).pack(side=tk.LEFT)

        # 操作按钮区
        actions = ttk.Frame(main)
        actions.pack(fill=tk.X, pady=(0, 8))
        self.start_btn = ttk.Button(actions, text="开始下载", width=14, command=self._start_download)
        self.start_btn.pack(side=tk.LEFT, padx=(0, 8))
        self.stop_btn = ttk.Button(actions, text="停止", width=10, command=self._stop_download, state=tk.DISABLED)
        self.stop_btn.pack(side=tk.LEFT, padx=(0, 12))

        self.status_var = tk.StringVar(value="就绪")
        ttk.Label(actions, textvariable=self.status_var).pack(side=tk.LEFT)

        ttk.Button(actions, text="清空日志", width=10, command=self._clear_log).pack(side=tk.RIGHT)

        # 日志输出区
        ttk.Label(main, text="运行日志：", font=("Microsoft YaHei UI", 10, "bold")).pack(anchor=tk.W)
        self.log_text = scrolledtext.ScrolledText(main, height=14, font=("Consolas", 9), state=tk.DISABLED)
        self.log_text.pack(fill=tk.BOTH, expand=True, pady=(4, 0))

    def _check_env_banner(self):
        deps = check_dependencies()
        parts = [
            f"yt-dlp: {'OK' if deps['yt_dlp'] else '未安装'}",
            f"gallery-dl: {'OK' if deps['gallery_dl'] else '未安装'}",
            f"ffmpeg: {'OK' if deps['ffmpeg'] else '未找到'}",
        ]
        self.env_var.set("环境状态 | " + "   ".join(parts))

    def _clear_urls(self):
        self.url_text.delete("1.0", tk.END)

    def _clear_log(self):
        self.log_text.configure(state=tk.NORMAL)
        self.log_text.delete("1.0", tk.END)
        self.log_text.configure(state=tk.DISABLED)

    def _choose_dir(self):
        chosen = filedialog.askdirectory(initialdir=self.dir_var.get() or str(DEFAULT_DOWNLOAD_DIR))
        if chosen:
            self.dir_var.set(chosen)

    def _open_dir(self):
        target = Path(self.dir_var.get() or DEFAULT_DOWNLOAD_DIR)
        target.mkdir(parents=True, exist_ok=True)
        os.startfile(str(target))

    def _choose_cookie_file(self):
        chosen = filedialog.askopenfilename(
            title="选择 Netscape 格式 cookies.txt",
            filetypes=[("Text files", "*.txt"), ("All files", "*.*")],
        )
        if chosen:
            self.cookie_file_var.set(chosen)
            self.cookie_src_var.set("file")

    def _log_threadsafe(self, msg: str):
        self.root.after(0, self._append_log, msg)

    def _append_log(self, msg: str):
        self.log_text.configure(state=tk.NORMAL)
        self.log_text.insert(tk.END, msg + "\n")
        self.log_text.see(tk.END)
        self.log_text.configure(state=tk.DISABLED)

    def _collect_options(self) -> DownloadOptions:
        cfg = {
            "output_dir": self.dir_var.get().strip() or str(DEFAULT_DOWNLOAD_DIR),
            "mode": self.mode_var.get(),
            "quality": self.quality_var.get(),
            "cookie_source": self.cookie_src_var.get(),
            "cookie_file": self.cookie_file_var.get().strip(),
            "proxy": self.proxy_var.get().strip(),
            "organize_by_platform": self.organize_var.get(),
        }
        save_config(cfg)
        return DownloadOptions(**cfg)

    def _start_download(self):
        deps = check_dependencies()
        if not deps["yt_dlp"] and not deps["gallery_dl"]:
            messagebox.showerror(
                "缺少依赖",
                "请先安装依赖库：\npip install -r requirements.txt",
            )
            return

        raw = self.url_text.get("1.0", tk.END)
        urls = extract_urls(raw)
        if not urls:
            messagebox.showwarning("未找到链接", "请在输入框中粘贴至少一个有效链接。")
            return

        options = self._collect_options()
        self.start_btn.configure(state=tk.DISABLED)
        self.stop_btn.configure(state=tk.NORMAL)
        self.status_var.set(f"准备下载 {len(urls)} 个链接...")

        def run():
            def on_progress(idx: int, total: int):
                self.root.after(0, self.status_var.set, f"正在下载 ({idx}/{total})...")

            ok_count, total = self.downloader.download_batch(urls, options, progress_callback=on_progress)
            self.root.after(0, self._on_finished, ok_count, total)

        self.worker_thread = threading.Thread(target=run, daemon=True)
        self.worker_thread.start()

    def _stop_download(self):
        self.downloader.cancel()
        self.status_var.set("正在停止...")

    def _on_finished(self, ok_count: int, total: int):
        self.start_btn.configure(state=tk.NORMAL)
        self.stop_btn.configure(state=tk.DISABLED)
        self.status_var.set(f"已完成：成功 {ok_count}/{total}")


def main():
    root = tk.Tk()
    DownloaderApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
