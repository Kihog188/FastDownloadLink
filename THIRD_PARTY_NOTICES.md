# Third-party notices

FastDownloadLink is licensed under the GNU General Public License v3.0 or later (see `LICENSE`).
The Android APKs bundle the third-party software listed below (the Windows app is covered in
[Windows](#windows) at the end). Full license texts are included in the app
(Settings > Licenses) and in `feature/settings/src/main/assets/licenses/` of this repository.

This list was produced by unpacking the exact artifacts the app is built with
(`io.github.junkfood02.youtubedl-android:{library,ffmpeg,common}:0.18.1` from Maven Central).
Versions are given where they could be read from the binaries; "-" means the binary does not expose it.
The bundled file lists are identical for `arm64-v8a`, `armeabi-v7a` and `x86_64`.

## Corresponding source

- **FastDownloadLink**: this repository. Every release is tagged (`vX.Y.Z`); the tag is the
  Corresponding Source of the APKs attached to that release.
- **youtubedl-android 0.18.1**: https://github.com/yausername/youtubedl-android/tree/0.18.1
  (commit `d725d5c9a18c3a99a13ee0308bf78275dc310760`). Build instructions for the bundled Python and
  FFmpeg archives: `BUILD_PYTHON.md` and `BUILD_FFMPEG.md` in that repository.
- **Native libraries (Python, FFmpeg and their dependencies)** were built by the youtubedl-android
  project from Termux packages: https://github.com/termux/termux-packages. Each package's
  `packages/<name>/build.sh` gives the upstream source URL (`TERMUX_PKG_SRCURL`), checksum and the
  patches applied. The binaries are dated July to September 2025; the exact termux-packages commit
  used upstream is not recorded in the artifacts.
- Upstream source for the main GPL components at the bundled versions:
  - FFmpeg 7.1.1: https://ffmpeg.org/releases/ffmpeg-7.1.1.tar.xz
  - CPython 3.12.11: https://www.python.org/ftp/python/3.12.11/Python-3.12.11.tar.xz
  - GNU Readline 8.3: https://ftp.gnu.org/gnu/readline/readline-8.3.tar.gz
  - GDBM 1.26: https://ftp.gnu.org/gnu/gdbm/gdbm-1.26.tar.gz
  - x265 4.1: https://bitbucket.org/multicoreware/x265_git/downloads/x265_4.1.tar.gz
  - x264 (ABI 164): https://code.videolan.org/videolan/x264
  - mutagen 1.47.0: https://github.com/quodlibet/mutagen/releases/tag/release-1.47.0
  - yt-dlp 2025.11.12: https://github.com/yt-dlp/yt-dlp/releases/tag/2025.11.12
  - QuickJS 2025-04-26: https://bellard.org/quickjs/quickjs-2025-04-26.tar.xz

If any of these links stops working, open an issue in this repository to obtain a copy of the
Corresponding Source for a released APK.

## Components

### Download engine

| Component | Version | License | Source |
|---|---|---|---|
| youtubedl-android (library, ffmpeg, common) | 0.18.1 | GPL-3.0 | https://github.com/yausername/youtubedl-android |
| yt-dlp (bundled; the app can update it from the official yt-dlp releases) | 2025.11.12 | Unlicense | https://github.com/yt-dlp/yt-dlp |
| QuickJS (`libqjs.so`, `usr/lib/quickjs/libquickjs.a`) | 2025-04-26 | MIT | https://bellard.org/quickjs/ |

### Python runtime (`libpython.zip.so`)

| Component | Version | License | Source |
|---|---|---|---|
| CPython | 3.12.11 | PSF-2.0 | https://www.python.org/ |
| OpenSSL (libssl, libcrypto, engines, legacy provider) | 3.5.2 | Apache-2.0 | https://www.openssl.org/ |
| SQLite | 3.50.4 | Public domain | https://sqlite.org/ |
| zlib | 1.3.1 | Zlib | https://zlib.net/ |
| XZ Utils (liblzma) | 5.8.1 | 0BSD | https://tukaani.org/xz/ |
| bzip2 (libbz2) | 1.0.8 | bzip2-1.0.6 | https://sourceware.org/bzip2/ |
| Expat | 2.7.3 | MIT | https://libexpat.github.io/ |
| libffi | - | MIT | https://sourceware.org/libffi/ |
| GDBM | 1.26 | GPL-3.0-or-later | https://www.gnu.org.ua/software/gdbm/ |
| GNU Readline (libreadline, libhistory) | 8.3 | GPL-3.0-or-later | https://tiswww.case.edu/php/chet/readline/rltop.html |
| ncurses (incl. form, menu, panel) | 6.5 | X11-style (MIT) | https://invisible-island.net/ncurses/ |
| Mozilla CA certificate bundle (`cert.pem`) | 2025-09 | MPL-2.0 | https://curl.se/docs/caextract.html |
| mutagen | 1.47.0 | GPL-2.0-or-later | https://github.com/quodlibet/mutagen |
| PyCryptodome (pycryptodomex) | 3.23.0 | BSD-2-Clause / Public domain | https://www.pycryptodome.org/ |
| LLVM libc++ (`libc++_shared.so`, Android NDK) | - | Apache-2.0 WITH LLVM-exception | https://libcxx.llvm.org/ |
| libandroid-support (Termux) | - | Apache-2.0 / MIT | https://github.com/termux/libandroid-support |
| libandroid-posix-semaphore (Termux) | - | MIT | https://github.com/termux/termux-packages |
| libcrypt (Termux) | - | BSD-2-Clause | https://github.com/termux/termux-packages |

### FFmpeg (`libffmpeg.so`, `libffprobe.so`, `libffmpeg.zip.so`)

FFmpeg is configured with `--enable-gpl --enable-version3` (read from the bundled `libavutil`:
"libavutil license: GPL version 3 or later"); the build therefore is GPL-3.0-or-later as a whole.
`--disable-libfdk-aac` is set, so no non-free component is included.

| Component | Version | License | Source |
|---|---|---|---|
| FFmpeg (libavcodec 61.19.101, libavformat 61.7.100, libavutil 59.39.100, libavfilter 10.4.100, libswscale 8.3.100, libswresample 5.3.100, libavdevice 61.3.100, libpostproc 58.3.100) | 7.1.1 | GPL-3.0-or-later | https://ffmpeg.org/ |
| x264 | ABI 164 | GPL-2.0-or-later | https://www.videolan.org/developers/x264.html |
| x265 | 4.1 | GPL-2.0-or-later | https://www.x265.org/ |
| Xvid (xvidcore) | 1.3.x (`.so.4.3`) | GPL-2.0-or-later | https://www.xvid.com/ |
| FFTW (single, double, long double + threads) | - | GPL-2.0-or-later | https://www.fftw.org/ |
| Rubber Band (incl. JNI library) | - | GPL-2.0-or-later | https://breakfastquay.com/rubberband/ |
| vid.stab | - | GPL-2.0-or-later (older releases) / LGPL-2.1-or-later (current source) | https://github.com/georgmartius/vid.stab |
| FreeType | - | FTL or GPL-2.0-or-later (used here under GPL-2.0-or-later) | https://freetype.org/ |
| GnuTLS (incl. gnutlsxx, gnutls-dane) | 3.8.10 | LGPL-2.1-or-later | https://www.gnutls.org/ |
| Nettle / Hogweed | 3.10.x (`.so.8.11`) | LGPL-3.0-or-later or GPL-2.0-or-later | https://www.lysator.liu.se/~nisse/nettle/ |
| GMP (incl. gmpxx) | - | LGPL-3.0-or-later or GPL-2.0-or-later | https://gmplib.org/ |
| libunistring | - | LGPL-3.0-or-later or GPL-2.0-or-later | https://www.gnu.org/software/libunistring/ |
| libidn2 | - | LGPL-3.0-or-later or GPL-2.0-or-later | https://www.gnu.org/software/libidn/#libidn2 |
| GNU libiconv (incl. libcharset) | - | LGPL-2.1-or-later | https://www.gnu.org/software/libiconv/ |
| GLib (glib, gio, gobject, gmodule, gthread, girepository) | 2.86.0 | LGPL-2.1-or-later | https://gitlab.gnome.org/GNOME/glib |
| libssh | - | LGPL-2.1 | https://www.libssh.org/ |
| libbluray | - | LGPL-2.1-or-later | https://code.videolan.org/videolan/libbluray |
| libudfread | - | LGPL-2.1-or-later | https://code.videolan.org/videolan/libudfread |
| Game Music Emu (libgme) | - | LGPL-2.1-or-later | https://github.com/libgme/game-music-emu |
| mpg123 (libmpg123, libout123, libsyn123) | - | LGPL-2.1 | https://mpg123.org/ |
| SoX Resampler (libsoxr, soxr-lsr) | - | LGPL-2.1-or-later | https://sourceforge.net/projects/soxr/ |
| libv4l (v4l-utils) | - | LGPL-2.1-or-later | https://git.linuxtv.org/v4l-utils.git |
| FriBidi | - | LGPL-2.1-or-later | https://github.com/fribidi/fribidi |
| Graphite2 | - | LGPL-2.1-or-later / MPL / GPL | https://github.com/silnrsi/graphite |
| LAME (libmp3lame) | - | LGPL-2.0-or-later | https://lame.sourceforge.io/ |
| SRT | - | MPL-2.0 | https://github.com/Haivision/srt |
| ZeroMQ (libzmq) | - (4.3.5 expected) | MPL-2.0 (4.3.5 and later) | https://zeromq.org/ |
| opencore-amr (amrnb, amrwb) | - | Apache-2.0 | https://sourceforge.net/projects/opencore-amr/ |
| VisualOn AMR-WB encoder (vo-amrwbenc) | 0.1.x | Apache-2.0 | https://sourceforge.net/projects/opencore-amr/ |
| libaom | - | BSD-2-Clause + AOMedia Patent License 1.0 | https://aomedia.org/ |
| dav1d | - | BSD-2-Clause | https://code.videolan.org/videolan/dav1d |
| rav1e | 0.8.1 | BSD-2-Clause + AOMedia Patent License 1.0 | https://github.com/xiph/rav1e |
| SVT-AV1 | - | BSD-3-Clause-Clear + AOMedia Patent License 1.0 | https://gitlab.com/AOMediaCodec/SVT-AV1 |
| libvpx | 1.15.x (`.so.11.0.1`) | BSD-3-Clause + patent grant | https://www.webmproject.org/ |
| libwebp (incl. sharpyuv, demux, mux, decoder) | - | BSD-3-Clause | https://github.com/webmproject/libwebp |
| Opus | - | BSD-3-Clause | https://opus-codec.org/ |
| libvorbis (incl. vorbisenc, vorbisfile) | - | BSD-3-Clause | https://xiph.org/vorbis/ |
| libtheora | - | BSD-3-Clause | https://www.theora.org/ |
| libogg | - | BSD-3-Clause | https://xiph.org/ogg/ |
| libass | - | ISC | https://github.com/libass/libass |
| HarfBuzz (incl. subset, cairo, gobject) | - | MIT ("Old MIT") | https://harfbuzz.github.io/ |
| Fontconfig | - | HPND / MIT-style | https://www.freedesktop.org/wiki/Software/fontconfig/ |
| Little CMS (lcms2) | - | MIT | https://www.littlecms.com/ |
| libxml2 | `.so.16.0.6` | MIT | https://gitlab.gnome.org/GNOME/libxml2 |
| PCRE2 (8, 16, 32, posix) | - | BSD-3-Clause WITH PCRE2-exception | https://pcre2project.github.io/pcre2/ |
| libpng | 1.6.x | libpng-2.0 | http://www.libpng.org/pub/png/libpng.html |
| Brotli | - | MIT | https://github.com/google/brotli |
| libopenmpt | - | BSD-3-Clause | https://lib.openmpt.org/libopenmpt/ |
| libsodium | - | ISC | https://libsodium.org/ |
| libsamplerate | - | BSD-2-Clause | https://libsndfile.github.io/libsamplerate/ |
| ocl-icd (libOpenCL) | - | BSD-2-Clause | https://github.com/OCL-dev/ocl-icd |
| VMAF (libvmaf) | - | BSD-2-Clause-Patent | https://github.com/Netflix/vmaf |
| zimg | - | WTFPL | https://github.com/sekrit-twc/zimg |
| zlib, liblzma, libbz2, libffi | see Python runtime | | |
| libandroid-glob (Termux) | - | BSD-3-Clause | https://github.com/termux/termux-packages |
| libandroid, libmediandk, libOpenSLES stubs (Termux `libandroid-stub`) | - | NCSA | https://github.com/termux/termux-packages |

Notes:
- Licenses of the Termux-built libraries follow `TERMUX_PKG_LICENSE` in termux-packages. Where the
  upstream license file says otherwise, the upstream file was used: liblzma 5.8 (0BSD; Termux lists
  the whole xz-utils package as LGPL-2.1/GPL-2.0/GPL-3.0), libzmq 4.3.5 (MPL-2.0; Termux lists
  LGPL-2.0), LLVM libc++ (Apache-2.0 WITH LLVM-exception; Termux lists NCSA). The "-or-later" terms
  for x264, x265, FFTW, Rubber Band, LAME, FriBidi, Graphite2 and GLib were checked against their
  current upstream sources; Termux only records the base version (for example "GPL-2.0").
- Not verified: the exact version of libzmq and vid.stab (hence the dual entries above), and the
  "-or-later" term of Xvid (taken from the upstream project, not cross-checked against its source).
- All licenses listed are compatible with distributing the combined work under GPL-3.0.

### Java / Kotlin libraries

| Component | License | Source |
|---|---|---|
| AndroidX (Core, Activity, Lifecycle, Navigation, Compose, Room, DataStore, AppCompat, Hilt integration) | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization | Apache-2.0 | https://kotlinlang.org/ |
| Dagger / Hilt | Apache-2.0 | https://dagger.dev/ |
| Coil | Apache-2.0 | https://coil-kt.github.io/coil/ |
| OkHttp, Okio | Apache-2.0 | https://square.github.io/okhttp/ |
| Jackson (databind, core, annotations) | Apache-2.0 | https://github.com/FasterXML/jackson |
| Apache Commons IO, Apache Commons Compress | Apache-2.0 | https://commons.apache.org/ |

## Windows

Each Windows release is built from the tag `desktop-vX.Y.Z` of this repository; the tag is the
Corresponding Source of the installer and the zip attached to that release.

### Included in the installer and the zip

| Component | Version | License | Source |
|---|---|---|---|
| Newtonsoft.Json | 13.0.4 | MIT | https://github.com/JamesNK/Newtonsoft.Json/tree/13.0.4 |

The installer is made with [Inno Setup](https://jrsoftware.org/isinfo.php) 6.7.4 and contains its setup and
uninstall program ([Inno Setup License](https://jrsoftware.org/files/is/license.txt)).

### Downloaded by the app from their publishers, not distributed with it

The app fetches these programs from the official release pages on first launch and checks their SHA-256.
Their license texts are shown in the app (Settings > Licenses).

| Component | Version | License | Downloaded from | Source |
|---|---|---|---|---|
| yt-dlp (`yt-dlp_win.zip`) | newest release, updated by the app | Unlicense; the Windows build as a whole is GPL-3.0-or-later | https://github.com/yt-dlp/yt-dlp/releases | https://github.com/yt-dlp/yt-dlp |
| FFmpeg (essentials build by Gyan) | 9.1 | GPL-3.0-or-later | https://github.com/GyanD/codexffmpeg/releases/tag/9.1 | https://github.com/FFmpeg/FFmpeg/commit/74e4393595 |
| QuickJS-NG (includes mimalloc) | 0.19.0 | MIT | https://github.com/quickjs-ng/quickjs/releases/tag/v0.19.0 | https://github.com/quickjs-ng/quickjs/tree/v0.19.0 |
| 7-Zip (`7zr.exe`) | 26.06 | LGPL-2.1-or-later | https://github.com/ip7z/7zip/releases/tag/26.06 | https://www.7-zip.org/ |

### Newtonsoft.Json license

```
The MIT License (MIT)

Copyright (c) 2007 James Newton-King

Permission is hereby granted, free of charge, to any person obtaining a copy of
this software and associated documentation files (the "Software"), to deal in
the Software without restriction, including without limitation the rights to
use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of
the Software, and to permit persons to whom the Software is furnished to do so,
subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER
IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN
CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```
