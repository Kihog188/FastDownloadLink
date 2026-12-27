# Changelog (Windows)

Changes to FastDownloadLink for Windows. Versions follow [Semantic Versioning](https://semver.org/). The Android app has its own [changelog](../CHANGELOG.md).

## [0.1.0] - 2026-12-27

### Tiếng Việt

Bản đầu tiên cho Windows.

- Dán link (`Ctrl+V`), xem trước, chọn chất lượng và tải video hoặc âm thanh công khai từ YouTube, TikTok, X, Instagram, Facebook và Pixeldrain.
- Chất lượng tối đa 1080p; "Gốc" giữ nguyên file của nguồn. Video dạng MP4 hoặc MKV, âm thanh M4A hoặc MP3.
- Pixeldrain: một file hoặc danh sách, gồm cả file nén, giữ nguyên tên để giải nén được bộ nhiều phần.
- Hàng đợi: hủy, thử lại, tải tiếp phần còn lại sau khi mất mạng hoặc đóng app.
- Tiếng Việt và English, giao diện sáng hoặc tối theo Windows, đổi được thư mục tải. Mặc định lưu vào `Downloads\FastDL`.

Tải file nào:
- `FastDownloadLink-0.1.0-windows-x64-setup.exe`: bộ cài, không cần quyền quản trị.
- `FastDownloadLink-0.1.0-windows-x64.zip`: không cần cài, giải nén rồi chạy `FastDownloadLink.exe`. Cài đặt và danh sách tải vẫn nằm trong `%LOCALAPPDATA%\FastDownloadLink`.
- File `.apk` là của app Android, không dùng cho máy tính.

Yêu cầu: Windows 10 1903 trở lên hoặc Windows 11, 64-bit (x64). Ở lần mở đầu tiên, app tải thêm khoảng 60 MB (yt-dlp, ffmpeg, QuickJS, 7-Zip) từ nơi phát hành chính thức và kiểm tra SHA-256.

Bộ cài và app chưa được ký số, nên Windows SmartScreen có thể cảnh báo; Smart App Control trên Windows 11 có thể chặn hẳn. Trước khi chạy, đối chiếu SHA-256 của file đã tải với `SHA256SUMS.txt` trong cùng bản phát hành (PowerShell):

```
Get-FileHash .\FastDownloadLink-0.1.0-windows-x64-setup.exe -Algorithm SHA256
```

Nếu không khớp, xóa file và không chạy.

Gỡ cài đặt xóa app, công cụ đã tải, cài đặt, danh sách tải và phần tải dở. File đã tải xong được giữ nguyên.

Giấy phép GPL-3.0-or-later. Chỉ tải nội dung bạn có quyền tải.

### English

First release for Windows.

- Paste a link (`Ctrl+V`), preview it, pick a quality and download public videos and audio from YouTube, TikTok, X, Instagram, Facebook and Pixeldrain.
- Up to 1080p; "Original" keeps the source file as it is. Video as MP4 or MKV, audio as M4A or MP3.
- Pixeldrain: single files and lists, including archives, saved under their original names so multi-part sets can be extracted.
- Queue: cancel, retry, and continue where a download stopped after a lost connection or closing the app.
- Tiếng Việt and English, light or dark following Windows, selectable download folder. Files go to `Downloads\FastDL` by default.

Which file to download:
- `FastDownloadLink-0.1.0-windows-x64-setup.exe`: installer, no administrator rights needed.
- `FastDownloadLink-0.1.0-windows-x64.zip`: no installation, unzip and run `FastDownloadLink.exe`. Settings and the download list are still kept in `%LOCALAPPDATA%\FastDownloadLink`.
- The `.apk` files are the Android app, not for computers.

Requirements: Windows 10 1903 or later, or Windows 11, 64-bit (x64). On first launch the app downloads about 60 MB more (yt-dlp, ffmpeg, QuickJS, 7-Zip) from their official releases and checks their SHA-256.

Neither the installer nor the app is code-signed, so Windows SmartScreen may warn about it, and Smart App Control on Windows 11 may block it. Before running a file, compare its SHA-256 with `SHA256SUMS.txt` from the same release (PowerShell):

```
Get-FileHash .\FastDownloadLink-0.1.0-windows-x64-setup.exe -Algorithm SHA256
```

If they differ, delete the file and do not run it.

Uninstalling removes the app, the downloaded tools, settings, the download list and unfinished downloads. Finished downloads are kept.

License: GPL-3.0-or-later. Only download content you have the right to download.
