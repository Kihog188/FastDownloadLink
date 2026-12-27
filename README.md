# FastDownloadLink

Simple Android app to download videos and audio from YouTube, TikTok, X, Instagram, Facebook and Pixeldrain. No ads, no tracking.

[English](#english) | [Tiếng Việt](#tiếng-việt)

<p>
  <img src="screenshots/home.png" width="200" alt="Home: link preview">
  <img src="screenshots/quality.png" width="200" alt="Quality picker">
  <img src="screenshots/downloading.png" width="200" alt="Downloads: in progress">
  <img src="screenshots/downloaded-dark.png" width="200" alt="Downloads: completed, dark theme">
</p>

<sub>Sample video: <i>Big Buck Bunny</i> © Blender Foundation, <a href="https://creativecommons.org/licenses/by/3.0/">CC BY 3.0</a>.</sub>

## English

FastDownloadLink is an Android app that saves public videos and audio to your device. Share a link from another app or paste it, pick a quality, download. No ads, no data collection.

**Only download content you have the right to download.**

### Supported platforms
YouTube, TikTok, X (Twitter), Instagram, Facebook, Pixeldrain (single files and lists, including archives such as zip and rar). Videos are saved as MP4 or MKV. Other sites supported by yt-dlp may also work. DRM-protected content, content that requires login, livestreams and playlists (other than Pixeldrain lists) are not supported.

Videos your phone cannot play (for example 4K HEVC 10-bit on older phones) are converted to 720p H.264 automatically after downloading.

### Install
1. Open [Releases](https://github.com/Kihog188/FastDownloadLink/releases) and download an APK:
   - `FastDownloadLink-<version>-arm64-v8a.apk`: for most phones.
   - `FastDownloadLink-<version>-armeabi-v7a.apk`: only for older 32-bit devices.
2. Check the file's SHA-256 against `SHA256SUMS.txt` from the same release:
   - Windows (PowerShell): `Get-FileHash .\FastDownloadLink-<version>-arm64-v8a.apk -Algorithm SHA256`
   - macOS / Linux: `sha256sum FastDownloadLink-<version>-arm64-v8a.apk`
3. Open the APK on your phone. If asked, allow your browser or file manager to "install unknown apps".

Requires Android 8.0 or later. On first launch the app needs about 100–200 MB of extra storage to extract its download components.

Videos are saved to `Movies/FastDL`, audio to `Music/FastDL`.

### Windows
There is also a version for Windows 10 (1903 or later) and Windows 11, 64-bit. On [Releases](https://github.com/Kihog188/FastDownloadLink/releases), open a release named "FastDownloadLink for Windows" and download `FastDownloadLink-<version>-windows-x64-setup.exe` (no administrator rights needed) or the `.zip`, then check its SHA-256 against `SHA256SUMS.txt`. The files are not code-signed, so Windows may warn about them.

The package contains the app and Newtonsoft.Json only. On first launch the app downloads about 60 MB from the official releases of [yt-dlp](https://github.com/yt-dlp/yt-dlp), [FFmpeg (Gyan build)](https://github.com/GyanD/codexffmpeg), [QuickJS-NG](https://github.com/quickjs-ng/quickjs) and [7-Zip](https://github.com/ip7z/7zip).

### License
FastDownloadLink is free software under the [GPL-3.0-or-later](LICENSE). Third-party components and their corresponding source: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

### Credits
- [yt-dlp](https://github.com/yt-dlp/yt-dlp): extraction and download.
- [FFmpeg](https://ffmpeg.org/): merging video and audio, audio conversion, video conversion.
- [youtubedl-android](https://github.com/yausername/youtubedl-android): packages yt-dlp, Python and FFmpeg for Android.

## Tiếng Việt

FastDownloadLink là app Android tải video và âm thanh công khai về máy. Chia sẻ link từ app khác hoặc dán link, chọn chất lượng, tải. Không quảng cáo, không thu thập dữ liệu.

**Chỉ tải nội dung bạn có quyền tải.**

### Nền tảng hỗ trợ
YouTube, TikTok, X (Twitter), Instagram, Facebook, Pixeldrain (một file và danh sách, gồm cả file nén như zip, rar). Video lưu dạng MP4 hoặc MKV. Các trang khác mà yt-dlp hỗ trợ cũng có thể dùng được. Không hỗ trợ nội dung có DRM, nội dung cần đăng nhập, livestream và playlist (trừ danh sách Pixeldrain).

Video mà máy không phát được (ví dụ 4K HEVC 10-bit trên máy đời cũ) được tự chuyển sang 720p H.264 sau khi tải.

### Cài đặt
1. Vào trang [Releases](https://github.com/Kihog188/FastDownloadLink/releases) và tải APK:
   - `FastDownloadLink-<phiên bản>-arm64-v8a.apk`: dùng cho hầu hết điện thoại.
   - `FastDownloadLink-<phiên bản>-armeabi-v7a.apk`: chỉ dành cho máy 32-bit cũ.
2. Kiểm tra SHA-256 của file với `SHA256SUMS.txt` trong cùng bản phát hành:
   - Windows (PowerShell): `Get-FileHash .\FastDownloadLink-<phiên bản>-arm64-v8a.apk -Algorithm SHA256`
   - macOS / Linux: `sha256sum FastDownloadLink-<phiên bản>-arm64-v8a.apk`
3. Mở file APK trên điện thoại. Nếu được hỏi, cho phép trình duyệt hoặc trình quản lý file "cài ứng dụng không rõ nguồn gốc".

Yêu cầu Android 8.0 trở lên. Lần mở đầu tiên app cần thêm khoảng 100–200 MB bộ nhớ để giải nén thành phần tải.

Video được lưu vào `Movies/FastDL`, âm thanh vào `Music/FastDL`.

### Windows
Có thêm bản cho Windows 10 (1903 trở lên) và Windows 11, 64-bit. Ở trang [Releases](https://github.com/Kihog188/FastDownloadLink/releases), mở bản phát hành tên "FastDownloadLink for Windows" rồi tải `FastDownloadLink-<phiên bản>-windows-x64-setup.exe` (không cần quyền quản trị) hoặc file `.zip`, sau đó đối chiếu SHA-256 với `SHA256SUMS.txt`. File chưa được ký số nên Windows có thể cảnh báo.

Gói cài chỉ chứa app và Newtonsoft.Json. Ở lần mở đầu tiên, app tải khoảng 60 MB từ bản phát hành chính thức của [yt-dlp](https://github.com/yt-dlp/yt-dlp), [FFmpeg (bản build của Gyan)](https://github.com/GyanD/codexffmpeg), [QuickJS-NG](https://github.com/quickjs-ng/quickjs) và [7-Zip](https://github.com/ip7z/7zip).

### Giấy phép
FastDownloadLink là phần mềm tự do theo giấy phép [GPL-3.0-or-later](LICENSE). Danh sách thành phần bên thứ ba và mã nguồn tương ứng: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

### Ghi công
- [yt-dlp](https://github.com/yt-dlp/yt-dlp): trích xuất và tải.
- [FFmpeg](https://ffmpeg.org/): ghép hình và tiếng, chuyển đổi âm thanh, chuyển đổi video.
- [youtubedl-android](https://github.com/yausername/youtubedl-android): đóng gói yt-dlp, Python và FFmpeg cho Android.

## Building from source

Requirements: JDK 17 or later (21 recommended), Android SDK with platform 36 and build-tools, `ANDROID_HOME` set (or `sdk.dir` in `local.properties`). Android Studio is optional; VS Code with the Kotlin and Gradle extensions works.

```sh
./gradlew assembleDebug          # debug APKs in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest      # unit tests
./gradlew installDebug           # install on a connected device
```

On Windows use `gradlew.bat`. The debug build uses the application ID `com.fdv.videodownloader.debug` and can be installed next to the release build.

Release builds (`./gradlew :app:assembleRelease`) are signed when `keystore.properties` exists at the repository root:

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

or when the environment variables `FDV_KEYSTORE_FILE`, `FDV_KEYSTORE_PASSWORD`, `FDV_KEY_ALIAS` and `FDV_KEY_PASSWORD` are set. Without them the release APKs are built unsigned. Never commit the keystore or `keystore.properties`.
