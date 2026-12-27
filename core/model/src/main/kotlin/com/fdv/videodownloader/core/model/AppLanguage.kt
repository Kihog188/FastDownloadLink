package com.fdv.videodownloader.core.model

/** Language of the app. [tag] is a BCP 47 tag; null follows the device. */
enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    VIETNAMESE("vi"),
    ENGLISH("en"),
}
