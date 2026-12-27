# Changelog

All notable changes to this project are documented here. Versions follow [Semantic Versioning](https://semver.org/).

## [1.2.0] - 2026-12-27

### Tiếng Việt

- Sửa lỗi: link YouTube báo "Hết thời gian chờ" ở bước xem trước. Link YouTube tải được trở lại và nhanh hơn.
- Chọn ngôn ngữ của app trong Cài đặt: theo hệ thống, Tiếng Việt hoặc English.
- Chọn định dạng video khi tải: MP4 hoặc MKV.
- Tải file nén từ Pixeldrain (zip, rar, 7z…), cả file riêng lẻ lẫn trong danh sách. File được lưu trong `Download/FastDL`, giữ nguyên tên để giải nén được bộ nhiều phần.
- Bấm tải sau khi xem trước bắt đầu nhanh hơn.
- Thêm công tắc trong Cài đặt để bật hoặc tắt việc tự chuyển đổi video máy không phát được.
- Một file Pixeldrain bị chặn không còn làm dừng các file Pixeldrain khác trong hàng đợi.
- Kiểm tra dung lượng trống trước khi tải.

Ghi chú:
- Cài đè lên 1.1.1 giữ nguyên lịch sử, hàng đợi và lựa chọn gần nhất. Không thêm quyền mới.

### English

- Fixed: previews of YouTube links ended in "Timed out". YouTube links load again, and faster.
- Choose the app language in Settings: system default, Tiếng Việt or English.
- Choose the video format for downloads: MP4 or MKV.
- Download archives from Pixeldrain (zip, rar, 7z…), as single files or from a list. They are saved in `Download/FastDL` under their original names, so multi-part sets can be extracted.
- Downloads start faster after the preview.
- New switch in Settings to turn the automatic conversion of videos your phone can't play on or off.
- One blocked Pixeldrain file no longer stops the other Pixeldrain files in the queue.
- Free space is checked before downloading.

Notes:
- Installing over 1.1.1 keeps the history, the queue and the last format choice. No new permissions.

## [1.1.1] - 2026-12-24

### Tiếng Việt

- yt-dlp được tự cập nhật ngầm khi mở app (khi chưa từng cập nhật hoặc lần cập nhật gần nhất đã quá 7 ngày). Không cần bấm "Cập nhật" trong Cài đặt trước khi tải YouTube. Nếu đang tải hoặc không có mạng, app thử lại ở lần mở sau.

Ghi chú:
- Cài đè lên 1.1.0 giữ nguyên lịch sử, hàng đợi và lựa chọn gần nhất. Không thêm quyền mới.

### English

- yt-dlp is updated automatically in the background on launch (when never updated or older than 7 days), so YouTube downloads work without tapping "Update" in Settings first. If a download is running or there is no network, the app tries again on the next launch.

Notes:
- Installing over 1.1.0 keeps the history, the queue and the last format choice. No new permissions.

## [1.1.0] - 2026-12-24

### Tiếng Việt

- Sửa lỗi: link trỏ thẳng tới một file video chỉ tải được âm thanh. Bảng chọn có thêm lựa chọn "Gốc" để tải nguyên file như lúc được tải lên (không chuyển mã, không giới hạn 1080p). File âm thanh trực tiếp cũng tải được bản gốc.
- Hỗ trợ Pixeldrain:
  - Một file (`pixeldrain.com/u/…`): hiện tên file thật, ảnh thu nhỏ và dung lượng; tải "Gốc" hoặc tách âm thanh M4A / MP3.
  - Danh sách (`pixeldrain.com/l/…`): chọn nhiều file hoặc chọn tất cả rồi đưa vào hàng đợi; file đã tải được đánh dấu "Đã tải".
  - Khi Pixeldrain giới hạn lượt tải: các file Pixeldrain còn chờ tạm dừng, bấm "Thử lại" ở mục bị lỗi để tải tiếp. App không lách giới hạn của Pixeldrain.
- Video máy không phát được (ví dụ 4K HEVC 10-bit) được tự chuyển sang 720p để xem được bằng trình phát mặc định. Video máy đã phát được giữ nguyên.
- Thông báo "Đã tải xong" của nhiều file được gộp thành một nhóm.

Ghi chú:
- Cài đè lên 1.0.0 giữ nguyên lịch sử, hàng đợi và lựa chọn gần nhất. Không thêm quyền mới.

### English

- Fixed: links pointing straight at a video file could only be downloaded as audio. The format sheet now offers "Original", which saves the file exactly as uploaded (no re-encoding, no 1080p cap). Direct audio files can be saved as is too.
- Pixeldrain support:
  - Single files (`pixeldrain.com/u/…`): real file name, thumbnail and size; download the original or extract M4A / MP3.
  - Lists (`pixeldrain.com/l/…`): pick several files or select all and add them to the queue; files already downloaded are marked "Downloaded".
  - When Pixeldrain limits downloads, the remaining Pixeldrain items wait; tap "Retry" on the failed item to continue. The app does not work around Pixeldrain's limits.
- Videos your phone can't play are converted to 720p automatically (for example 4K HEVC 10-bit), so they open in the default player. Videos it already plays are left untouched.
- "Download complete" notifications of several files are grouped.

Notes:
- Installing over 1.0.0 keeps the history, the queue and the last format choice. No new permissions.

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
