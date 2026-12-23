import argparse
import sys

from downloader import (
    DEFAULT_DOWNLOAD_DIR,
    DownloadOptions,
    MediaDownloader,
    extract_urls,
)


def main():
    parser = argparse.ArgumentParser(
        description="多平台图片/视频下载器 (小红书 / 微博 / B站 / 抖音 / 快手 / X / Instagram)"
    )
    parser.add_argument("inputs", nargs="+", help="一个或多个链接（或包含链接的分享文案）")
    parser.add_argument("-o", "--output", default=str(DEFAULT_DOWNLOAD_DIR), help="保存目录")
    parser.add_argument(
        "-m",
        "--mode",
        choices=["auto", "video", "gallery"],
        default="auto",
        help="下载模式：auto(智能), video(仅yt-dlp), gallery(仅gallery-dl)",
    )
    parser.add_argument(
        "-q",
        "--quality",
        choices=["best", "1080p", "720p", "audio"],
        default="best",
        help="视频画质（yt-dlp 生效）",
    )
    parser.add_argument(
        "--cookies-from-browser",
        choices=["none", "firefox", "edge", "chrome", "brave"],
        default="none",
        help="从本地浏览器读取 Cookies",
    )
    parser.add_argument("--cookies", default="", help="Netscape 格式 cookies.txt 文件路径")
    parser.add_argument("--proxy", default="", help="代理地址，例如 127.0.0.1:7890")
    parser.add_argument("--flat", action="store_true", help="不按平台创建子目录")

    args = parser.parse_args()
    urls = extract_urls(" ".join(args.inputs))
    if not urls:
        print("未识别到有效链接。")
        sys.exit(1)

    cookie_source = "file" if args.cookies else args.cookies_from_browser
    options = DownloadOptions(
        output_dir=args.output,
        mode=args.mode,
        quality=args.quality,
        cookie_source=cookie_source,
        cookie_file=args.cookies,
        proxy=args.proxy,
        organize_by_platform=not args.flat,
    )

    dl = MediaDownloader()
    ok, total = dl.download_batch(urls, options)
    print(f"\n全部结束：成功 {ok}/{total}")
    sys.exit(0 if ok == total else 1)


if __name__ == "__main__":
    main()
