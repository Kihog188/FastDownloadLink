# Changelog

All notable changes to this project are documented here. Versions follow [Semantic Versioning](https://semver.org/).

## [1.0.0] - 2026-12-23

### Tiếng Việt

Bản phát hành đầu tiên.

- Tải video và âm thanh công khai từ YouTube, TikTok, X (Twitter), Instagram, Facebook và nhiều trang khác mà yt-dlp hỗ trợ.
- Nhận link bằng nút Chia sẻ từ app khác hoặc dán thủ công; tự nhận diện nền tảng, kể cả link rút gọn và link có tham số theo dõi.
- Xem trước: ảnh thu nhỏ, tiêu đề, kênh, thời lượng.
- Chọn chất lượng video MP4 (tối đa 1080p) hoặc chỉ âm thanh M4A / MP3.
- Hàng đợi tải chạy nền, tối đa 2 lượt cùng lúc, có thông báo tiến độ; hủy và thử lại.
- Lưu vào Thư viện: video trong `Movies/FastDL`, âm thanh trong `Music/FastDL`.
- Lịch sử tải: mở, chia sẻ, sao chép link, xóa.
- Cập nhật yt-dlp ngay trong app.
- Tiếng Việt và tiếng Anh, giao diện sáng / tối.
- Không quảng cáo, không thu thập dữ liệu.

Ghi chú:
- Yêu cầu Android 8.0 trở lên. Chọn bản `arm64-v8a` cho hầu hết điện thoại; `armeabi-v7a` cho máy 32-bit cũ.
- Lần mở đầu tiên app giải nén Python và FFmpeg, cần thêm khoảng 100–200 MB bộ nhớ.
- Dùng youtubedl-android 0.18.1 (yt-dlp 2025.11.12, FFmpeg 7.1.1, Python 3.12.11). Mã nguồn tương ứng: xem `THIRD_PARTY_NOTICES.md`.

### English

First release.

- Download public videos and audio from YouTube, TikTok, X (Twitter), Instagram, Facebook and other sites supported by yt-dlp.
- Receive links from the Share button of other apps or paste them; the platform is detected, including short links and links with tracking parameters.
- Preview: thumbnail, title, channel, duration.
- Pick MP4 video quality (up to 1080p) or audio only as M4A / MP3.
- Background download queue, up to 2 at a time, with progress notifications; cancel and retry.
- Saved to the gallery: videos in `Movies/FastDL`, audio in `Music/FastDL`.
- Download history: open, share, copy link, delete.
- In-app yt-dlp update.
- Vietnamese and English, light and dark theme.
- No ads, no data collection.

Notes:
- Requires Android 8.0 or later. Pick `arm64-v8a` for most phones; `armeabi-v7a` for older 32-bit devices.
- On first launch the app extracts Python and FFmpeg, which needs about 100–200 MB of extra storage.
- Built on youtubedl-android 0.18.1 (yt-dlp 2025.11.12, FFmpeg 7.1.1, Python 3.12.11). Corresponding source: see `THIRD_PARTY_NOTICES.md`.
