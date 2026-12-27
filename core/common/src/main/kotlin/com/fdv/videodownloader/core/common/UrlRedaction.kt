package com.fdv.videodownloader.core.common

private val URL = Regex("""(https?:\\?/\\?/)(?:[^\s"'<>/?#\\@]*@)?([^\s"'<>/?#\\]*)[^\s"'<>]*""", RegexOption.IGNORE_CASE)

/** Some network errors name the host and the rest of the address separately. */
private val BARE_PATH = Regex("""(with url: )[^\s"'<>]+""", RegexOption.IGNORE_CASE)

/**
 * Reduces every URL in [text] to its scheme and host: the path or the query of a media URL may contain a
 * signature that gives access to the file. Apply it before shortening; half a URL is no longer recognized.
 */
fun redactUrls(text: String): String = text.replace(URL, "$1$2").replace(BARE_PATH, "$1…")
