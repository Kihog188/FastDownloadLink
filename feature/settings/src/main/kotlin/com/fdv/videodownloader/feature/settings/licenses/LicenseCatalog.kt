package com.fdv.videodownloader.feature.settings.licenses

import android.content.Context
import com.fdv.videodownloader.feature.settings.ui.LicenseEntry
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/**
 * Components shipped in the APK and their licenses. The list was checked against the actual
 * youtubedl-android 0.18.1 AARs (library, ffmpeg, common): jni/<abi>/libpython.zip.so, libffmpeg.zip.so,
 * libqjs.so and res/raw/ytdlp. The file lists are identical for every ABI.
 *
 * Verified from the binaries: CPython 3.12.11, OpenSSL 3.5.2, SQLite 3.50.4, zlib 1.3.1, Expat 2.7.3,
 * GDBM 1.26, FFmpeg 7.1.1 (configure: --enable-gpl --enable-version3, "libavutil license: GPL version 3
 * or later"), QuickJS 2025-04-26, yt-dlp 2025.11.12 (replaced at runtime by the in-app updater),
 * mutagen 1.47.0, pycryptodomex 3.23.0, x265 4.1, GnuTLS 3.8.10.
 * Licenses of the Termux-built libraries come from TERMUX_PKG_LICENSE in termux-packages, cross-checked
 * with upstream license files where the two differ (liblzma 5.8: 0BSD, libzmq 4.3.5: MPL-2.0).
 * Texts in src/main/assets/licenses/ were downloaded from the official sources on 2026-12-23
 * (gnu.org, mozilla.org, apache.org, and each project's repository for native-permissive-notices.txt).
 * Full component list with source links: THIRD_PARTY_NOTICES.md at the repository root.
 */
object LicenseCatalog {

    private const val GPL3 = "licenses/gpl-3.0.txt"
    private const val GPL2 = "licenses/gpl-2.0.txt"
    private const val LGPL2 = "licenses/lgpl-2.0.txt"
    private const val LGPL21 = "licenses/lgpl-2.1.txt"
    private const val LGPL3 = "licenses/lgpl-3.0.txt"
    private const val MPL2 = "licenses/mpl-2.0.txt"
    private const val APACHE2 = "licenses/apache-2.0.txt"
    private const val PERMISSIVE = "licenses/native-permissive-notices.txt"

    val entries: List<LicenseEntry> = listOf(
        LicenseEntry("fdv", "FastDownloadLink", "GPL-3.0-or-later", GPL3),
        LicenseEntry("yt-dlp", "yt-dlp", "Unlicense", "licenses/unlicense.txt"),
        LicenseEntry("youtubedl-android", "youtubedl-android", "GPL-3.0", GPL3),
        LicenseEntry("python", "Python", "PSF-2.0", "licenses/python-psf-2.0.txt"),
        LicenseEntry("ffmpeg", "FFmpeg", "GPL-3.0-or-later", GPL3),
        LicenseEntry("quickjs", "QuickJS", "MIT", "licenses/quickjs-mit.txt"),
        LicenseEntry("gnu-gpl3", "GNU Readline, GDBM", "GPL-3.0-or-later", GPL3),
        LicenseEntry(
            "gpl2",
            "x264, x265, Xvid, FFTW, Rubber Band, vid.stab, FreeType, mutagen",
            "GPL-2.0-or-later",
            GPL2,
        ),
        LicenseEntry(
            "lgpl21",
            "GLib, GnuTLS, libssh, libbluray, libudfread, Game Music Emu, mpg123, SoX Resampler, " +
                "libv4l, libiconv, FriBidi, Graphite2",
            "LGPL-2.1",
            LGPL21,
        ),
        LicenseEntry("lgpl3", "GMP, Nettle, libunistring, libidn2", "LGPL-3.0-or-later", LGPL3),
        LicenseEntry("lame", "LAME", "LGPL-2.0-or-later", LGPL2),
        LicenseEntry("mpl2", "SRT, ZeroMQ, Mozilla CA certificates", "MPL-2.0", MPL2),
        LicenseEntry("native-apache", "OpenSSL, opencore-amr, VisualOn AMR-WB", "Apache-2.0", APACHE2),
        LicenseEntry(
            "native-permissive",
            "libaom, dav1d, rav1e, SVT-AV1, libvpx, libwebp, Opus, Vorbis, Theora, Ogg, libass, HarfBuzz, " +
                "Fontconfig, libxml2, zlib, Expat, libffi, SQLite, ncurses, PyCryptodome…",
            "MIT, BSD, ISC, Zlib",
            PERMISSIVE,
        ),
        LicenseEntry("androidx", "AndroidX", "Apache-2.0", APACHE2),
        LicenseEntry("kotlin", "Kotlin, kotlinx.coroutines, kotlinx.serialization", "Apache-2.0", APACHE2),
        LicenseEntry("dagger", "Dagger / Hilt", "Apache-2.0", APACHE2),
        LicenseEntry("coil", "Coil", "Apache-2.0", APACHE2),
        LicenseEntry("okhttp", "OkHttp, Okio", "Apache-2.0", APACHE2),
        LicenseEntry("jackson", "Jackson", "Apache-2.0", APACHE2),
        LicenseEntry("commons", "Apache Commons IO, Commons Compress", "Apache-2.0", APACHE2),
    )

    fun find(id: String): LicenseEntry? = entries.firstOrNull { it.id == id }
}

/** Reads license texts from assets; interface so LicenseDetailViewModel has no Context. */
interface LicenseTextSource {
    /** Blocking read; call off the main thread. Returns null when the asset is missing. */
    fun read(assetPath: String): String?
}

class AssetLicenseTextSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : LicenseTextSource {
    override fun read(assetPath: String): String? = runCatching {
        context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrNull()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LicenseModule {
    @Binds
    abstract fun bindLicenseTextSource(impl: AssetLicenseTextSource): LicenseTextSource
}
